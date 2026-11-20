package dev.impact.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.impact.configuration.AIProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Direct Anthropic Messages API adapter with bounded input, output, and request time. */
@Component
public final class AnthropicAIProvider implements AIProvider {
    private static final URI MESSAGES_URI = URI.create("https://api.anthropic.com/v1/messages");
    private static final String API_VERSION = "2023-06-01";

    private final AIProperties properties;
    private final ObjectMapper mapper;
    private final HttpClient client;
    private final URI messagesUri;

    @Autowired
    public AnthropicAIProvider(AIProperties properties, ObjectMapper mapper) {
        this(properties, mapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(properties.timeoutMillis(), 10000)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build(), MESSAGES_URI);
    }

    // Package-private seam permits an isolated local HTTP server in provider tests.
    AnthropicAIProvider(AIProperties properties, ObjectMapper mapper, HttpClient client, URI messagesUri) {
        this.properties = properties;
        this.mapper = mapper;
        this.client = client;
        this.messagesUri = messagesUri;
    }

    @Override
    public String provider() {
        return "ANTHROPIC";
    }

    @Override
    public ProviderResponse generate(String systemPrompt, String userPrompt, int maxOutputTokens) {
        if (!properties.enabled()) {
            throw new AIProviderException("AI_DISABLED", "AI reasoning is disabled.");
        }
        String apiKey = properties.apiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new AIProviderException("AI_NOT_CONFIGURED", "Anthropic API key is not configured.");
        }
        if (systemPrompt == null || systemPrompt.isBlank() || userPrompt == null || userPrompt.isBlank()
                || maxOutputTokens < 1) {
            throw new AIProviderException("AI_REQUEST_REJECTED", "AI prompt or token limit is invalid.");
        }
        if ((long) systemPrompt.length() + userPrompt.length() > properties.maxInputChars()) {
            throw new AIProviderException("AI_INPUT_TOO_LARGE", "AI input exceeds the configured limit.");
        }

        int outputTokens = Math.min(maxOutputTokens, properties.maxOutputTokens());
        HttpRequest request;
        try {
            ObjectNode body = mapper.createObjectNode();
            body.put("model", properties.model());
            body.put("max_tokens", outputTokens);
            body.put("system", systemPrompt);
            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "user").put("content", userPrompt);

            request = HttpRequest.newBuilder(messagesUri)
                    .timeout(Duration.ofMillis(properties.timeoutMillis()))
                    .header("Authorization", "Bearer " + apiKey.strip())
                    .header("anthropic-version", API_VERSION)
                    .header("content-type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
        } catch (IOException | IllegalArgumentException e) {
            // Do not attach exceptions that may include secret header or prompt material.
            throw new AIProviderException("AI_REQUEST_REJECTED", "AI request could not be constructed.");
        }

        int maxResponseBytes = properties.maxResponseChars() * 4 + 8192;
        CompletableFuture<HttpResponse<byte[]>> pending;
        try {
            pending = client.sendAsync(request, info -> new BoundedBodySubscriber(maxResponseBytes));
        } catch (IllegalArgumentException | SecurityException e) {
            throw new AIProviderException("AI_NETWORK_ERROR", "Could not reach Anthropic.");
        }
        HttpResponse<byte[]> response;
        try {
            response = pending.get(properties.timeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new AIProviderException("AI_TIMEOUT", "Anthropic request timed out.");
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new AIProviderException("AI_TIMEOUT", "Anthropic request was interrupted.");
        } catch (ExecutionException e) {
            throw transportFailure(e.getCause());
        }

        String requestId = response.headers().firstValue("request-id")
                .filter(value -> value.length() <= 128).orElse(null);
        if (response.statusCode() != 200) {
            throw statusFailure(response.statusCode(), requestId);
        }

        try {
            JsonNode message = mapper.readTree(response.body());
            if (message == null || !"message".equals(message.path("type").asText())
                    || !"assistant".equals(message.path("role").asText())) {
                throw new AIProviderException("AI_INVALID_RESPONSE", "Anthropic returned an invalid message.", requestId);
            }
            String stopReason = message.path("stop_reason").asText();
            if ("refusal".equals(stopReason)) {
                throw new AIProviderException("AI_REFUSED", "Anthropic declined the request.", requestId);
            }
            if (!"end_turn".equals(stopReason)) {
                throw new AIProviderException("AI_INCOMPLETE_RESPONSE", "Anthropic did not finish the response.", requestId);
            }
            JsonNode content = message.path("content");
            if (!content.isArray()) {
                throw new AIProviderException("AI_INVALID_RESPONSE", "Anthropic returned invalid content.", requestId);
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode block : content) {
                if (!"text".equals(block.path("type").asText())) continue;
                JsonNode value = block.get("text");
                if (value == null || !value.isTextual()) {
                    throw new AIProviderException("AI_INVALID_RESPONSE", "Anthropic returned invalid text.", requestId);
                }
                if ((long) text.length() + value.textValue().length() > properties.maxResponseChars()) {
                    throw new AIProviderException("AI_RESPONSE_TOO_LARGE", "Anthropic response exceeds the configured limit.", requestId);
                }
                text.append(value.textValue());
            }
            if (text.toString().isBlank()) {
                throw new AIProviderException("AI_INVALID_RESPONSE", "Anthropic returned no text.", requestId);
            }
            return new ProviderResponse(text.toString(), requestId);
        } catch (IOException e) {
            throw new AIProviderException("AI_INVALID_RESPONSE", "Anthropic returned invalid JSON.", requestId);
        }
    }

    private static AIProviderException transportFailure(Throwable cause) {
        while (cause instanceof CompletionException || cause instanceof ExecutionException) {
            cause = cause.getCause();
        }
        if (cause instanceof ResponseTooLargeException) {
            return new AIProviderException("AI_RESPONSE_TOO_LARGE", "Anthropic response exceeds the configured limit.");
        }
        if (cause instanceof HttpTimeoutException) {
            return new AIProviderException("AI_TIMEOUT", "Anthropic request timed out.");
        }
        return new AIProviderException("AI_NETWORK_ERROR", "Could not reach Anthropic.");
    }

    private static AIProviderException statusFailure(int status, String requestId) {
        return switch (status) {
            case 401 -> new AIProviderException("AI_AUTH_FAILED", "Anthropic authentication failed.", requestId);
            case 403 -> new AIProviderException("AI_PERMISSION_DENIED", "Anthropic denied access.", requestId);
            case 408, 504 -> new AIProviderException("AI_TIMEOUT", "Anthropic request timed out.", requestId);
            case 429 -> new AIProviderException("AI_RATE_LIMITED", "Anthropic rate limit reached.", requestId);
            case 529 -> new AIProviderException("AI_PROVIDER_UNAVAILABLE", "Anthropic is overloaded.", requestId);
            default -> status >= 500
                    ? new AIProviderException("AI_PROVIDER_UNAVAILABLE", "Anthropic is unavailable.", requestId)
                    : new AIProviderException("AI_REQUEST_REJECTED", "Anthropic rejected the request.", requestId);
        };
    }

    private static final class ResponseTooLargeException extends RuntimeException {}

    /** Cancels the response as soon as its byte limit is reached. */
    private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final int maxBytes;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private Flow.Subscription subscription;

        BoundedBodySubscriber(int maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer item : buffers) {
                int count = item.remaining();
                if ((long) buffer.size() + count > maxBytes) {
                    subscription.cancel();
                    body.completeExceptionally(new ResponseTooLargeException());
                    return;
                }
                byte[] bytes = new byte[count];
                item.get(bytes);
                buffer.write(bytes, 0, count);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            body.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            body.complete(buffer.toByteArray());
        }
    }
}
