package dev.impact.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import dev.impact.configuration.AIProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnthropicAIProviderTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void sendsVersionedAuthenticatedMessageAndReturnsTextAndRequestId() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> version = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        AnthropicAIProvider provider = provider(exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            version.set(exchange.getRequestHeaders().getFirst("anthropic-version"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, """
                    {"type":"message","role":"assistant","stop_reason":"end_turn",
                     "content":[{"type":"text","text":"{\\"summary\\":\\"Review service\\"}"}]}
                    """, "req_test_123");
        });

        AIProvider.ProviderResponse result = provider.generate("Ground the answer.", "Review OrderService.", 5000);

        assertEquals("ANTHROPIC", provider.provider());
        assertEquals("Bearer test-key", authorization.get());
        assertEquals("2023-06-01", version.get());
        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("claude-sonnet-4-6", body.path("model").asText());
        assertEquals(1024, body.path("max_tokens").asInt());
        assertEquals("Ground the answer.", body.path("system").asText());
        assertEquals("Review OrderService.", body.path("messages").get(0).path("content").asText());
        assertEquals("{\"summary\":\"Review service\"}", result.text());
        assertEquals("req_test_123", result.requestId());
    }

    @Test
    void mapsRateLimitWithoutExposingProviderBody() throws Exception {
        AnthropicAIProvider provider = provider(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 429,
                    "{\"error\":{\"type\":\"rate_limit_error\",\"message\":\"sensitive detail\"}}",
                    "req_rate_1");
        });

        AIProviderException error = assertThrows(AIProviderException.class,
                () -> provider.generate("system", "user", 100));
        assertEquals("AI_RATE_LIMITED", error.failureCode());
        assertEquals("req_rate_1", error.requestId());
        assertTrue(!error.getMessage().contains("sensitive detail"));
    }

    @Test
    void mapsRejectedAuthenticationAndServerErrorsWithoutReturningTheirBodies() throws Exception {
        int[] statuses = {400, 401, 500};
        String[] expectedCodes = {"AI_REQUEST_REJECTED", "AI_AUTH_FAILED", "AI_PROVIDER_UNAVAILABLE"};
        for (int i = 0; i < statuses.length; i++) {
            int status = statuses[i];
            AnthropicAIProvider provider = provider(exchange -> {
                exchange.getRequestBody().readAllBytes();
                respond(exchange, status, "{\"error\":\"private provider detail\"}", "req_" + status);
            });
            AIProviderException error = assertThrows(AIProviderException.class,
                    () -> provider.generate("system", "user", 100));
            assertEquals(expectedCodes[i], error.failureCode());
            assertEquals("req_" + status, error.requestId());
            assertTrue(!error.getMessage().contains("private provider detail"));
            stopServer();
            server = null;
        }
    }

    @Test
    void rejectsMalformedSuccessfulMessage() throws Exception {
        AnthropicAIProvider provider = provider(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, "{broken", "req_malformed");
        });

        AIProviderException error = assertThrows(AIProviderException.class,
                () -> provider.generate("system", "user", 100));
        assertEquals("AI_INVALID_RESPONSE", error.failureCode());
        assertEquals("req_malformed", error.requestId());
    }

    @Test
    void timesOutAStalledProviderRequest() throws Exception {
        AnthropicAIProvider provider = provider(exchange -> {
            exchange.getRequestBody().readAllBytes();
            try {
                Thread.sleep(1500);
                respond(exchange, 200, "{\"type\":\"message\"}", "req_late");
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                exchange.close();
            } catch (IOException ignored) {
                exchange.close();
            }
        }, "test-model", 1000);

        AIProviderException error = assertThrows(AIProviderException.class,
                () -> provider.generate("system", "user", 100));
        assertEquals("AI_TIMEOUT", error.failureCode());
    }

    @Test
    void sendsCustomConfiguredModelAndRedactsKeyFromConfigurationText() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        AnthropicAIProvider provider = provider(exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, """
                    {"type":"message","role":"assistant","stop_reason":"end_turn",
                     "content":[{"type":"text","text":"{}"}]}
                    """, "req_custom");
        }, "custom-model-id", 5000);

        provider.generate("system", "user", 100);

        assertEquals("custom-model-id", mapper.readTree(requestBody.get()).path("model").asText());
        assertTrue(!new AIProperties(true, "test-key", "custom-model-id",
                5000, 4000, 10, 3, 1024, 1000).toString().contains("test-key"));
    }

    @Test
    void rejectsIncompleteResponse() throws Exception {
        AnthropicAIProvider provider = provider(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200,
                    "{\"type\":\"message\",\"role\":\"assistant\",\"stop_reason\":\"max_tokens\","
                            + "\"content\":[{\"type\":\"text\",\"text\":\"partial\"}]}",
                    "req_partial_1");
        });

        AIProviderException error = assertThrows(AIProviderException.class,
                () -> provider.generate("system", "user", 100));
        assertEquals("AI_INCOMPLETE_RESPONSE", error.failureCode());
        assertEquals("req_partial_1", error.requestId());
    }

    @Test
    void refusesOversizedText() throws Exception {
        AnthropicAIProvider provider = provider(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200,
                    "{\"type\":\"message\",\"role\":\"assistant\",\"stop_reason\":\"end_turn\","
                            + "\"content\":[{\"type\":\"text\",\"text\":\"" + "x".repeat(1001) + "\"}]}",
                    "req_large_1");
        });

        AIProviderException error = assertThrows(AIProviderException.class,
                () -> provider.generate("system", "user", 100));
        assertEquals("AI_RESPONSE_TOO_LARGE", error.failureCode());
    }

    private AnthropicAIProvider provider(HttpHandler handler) throws IOException {
        return provider(handler, "claude-sonnet-4-6", 5000);
    }

    private AnthropicAIProvider provider(HttpHandler handler, String model, long timeoutMillis) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", handler);
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/messages");
        AIProperties config = new AIProperties(true, "test-key", model,
                timeoutMillis, 4000, 10, 3, 1024, 1000);
        return new AnthropicAIProvider(config, mapper, HttpClient.newHttpClient(), uri);
    }

    private static void respond(HttpExchange exchange, int status, String json, String requestId) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("content-type", "application/json");
        exchange.getResponseHeaders().set("request-id", requestId);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
