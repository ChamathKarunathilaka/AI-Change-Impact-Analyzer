package dev.impact;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import dev.impact.configuration.AIProperties;
import dev.impact.dto.AIDtos.AIResult;
import dev.impact.dto.ChangeDtos.Change;
import dev.impact.dto.ChangeDtos.Impact;
import dev.impact.dto.ChangeDtos.ImpactItem;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.model.AIReasoning;
import dev.impact.repository.AIReasoningRepository;
import dev.impact.service.AnalysisService;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.JsonSnapshots;
import dev.impact.service.RepositoryService;
import dev.impact.service.ai.AIContextBuilder;
import dev.impact.service.ai.AIPromptBuilder;
import dev.impact.service.ai.AIProvider;
import dev.impact.service.ai.AIProviderException;
import dev.impact.service.ai.AIReasoningPersistence;
import dev.impact.service.ai.AIReasoningService;
import dev.impact.service.ai.AIResponseValidator;
import dev.impact.service.ai.DefaultAIReasoningService;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-reasoning",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "impact.ai.enabled=true",
        "impact.ai.api-key=test-only-placeholder",
        "ANTHROPIC_MODEL=custom-test-model"
})
@AutoConfigureMockMvc
class AIReasoningTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("impact.import-root", () -> temp.toString());
        registry.add("impact.storage-root", () -> temp.resolve("snapshots").toString());
    }

    @Autowired RepositoryService repositories;
    @Autowired AnalysisService analysis;
    @Autowired ChangeRequestService changes;
    @Autowired ImpactAnalysisService impacts;
    @Autowired AIReasoningService reasoning;
    @Autowired AIReasoningPersistence persistence;
    @Autowired AIReasoningRepository reasoningRows;
    @Autowired AIContextBuilder contextBuilder;
    @Autowired AIPromptBuilder prompts;
    @Autowired AIResponseValidator validator;
    @Autowired JsonSnapshots json;
    @Autowired AIProperties config;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    @MockitoBean AIProvider provider;

    private static Path sourceRoot;
    private static UUID repositoryId;

    @BeforeAll
    static void prepareRepositoryFiles() throws Exception {
        sourceRoot = Files.createDirectory(temp.resolve("sample"));
        try (Git git = Git.init().setDirectory(sourceRoot.toFile()).call()) {
            write(sourceRoot, "demo/OrderService.java", "package demo; public class OrderService {}\n");
            write(sourceRoot, "demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; }\n");
            commit(git, "Add service and controller");
            write(sourceRoot, "demo/OrderService.java",
                    "package demo; public class OrderService { void update() {} }\n");
            write(sourceRoot, "demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; void call() {} }\n");
            commit(git, "Update service and controller");
            write(sourceRoot, "demo/Unrelated.java",
                    "package demo; public class Unrelated { String value = \"UNRELATED_SOURCE_SENTINEL\"; }\n");
        }
    }

    @BeforeEach
    void providerName() {
        if (repositoryId == null) {
            repositoryId = repositories.importLocal(new LocalImport("AI fixture", sourceRoot.toString())).id();
            analysis.analyze(repositoryId, false);
        }
        when(provider.provider()).thenReturn("ANTHROPIC");
    }

    @Test
    void buildsBoundedDeterministicEvidenceAndGroundedPrompt() throws Exception {
        assertEquals("custom-test-model", config.model());
        Fixture fixture = newImpact();
        var first = contextBuilder.build(fixture.change(), fixture.impact());
        var second = contextBuilder.build(fixture.change(), fixture.impact());
        assertEquals(first.payload(), second.payload());
        assertEquals(first.evidenceIds(), second.evidenceIds());
        assertTrue(first.metadata().inputChars() <= config.maxInputChars() - 4_000);
        assertTrue(first.metadata().selectedImpacts() > 0);
        assertTrue(first.metadata().selectedCandidates() > 0);
        assertTrue(first.metadata().gitAvailable());
        assertTrue(first.evidenceIds().contains("E1"));
        assertTrue(first.payload().contains("HISTORICAL"));
        assertTrue(first.payload().contains("STRUCTURAL"));
        assertTrue(first.payload().contains("sharedCommitCount"));
        assertTrue(first.payload().contains("Update service and controller"));
        assertTrue(first.payload().contains("OrderService"));
        assertFalse(first.payload().contains("package demo;"));
        JsonNode supplied = mapper.readTree(first.payload());
        assertEquals("Modify OrderService", supplied.path("changeRequest").path("description").asText());
        assertTrue(supplied.path("changeRequest").path("candidates").isArray());
        assertFalse(first.payload().contains("UNRELATED_SOURCE_SENTINEL"));
        assertFalse(first.payload().contains("demo.Unrelated"));
        Set<String> ids = new HashSet<>();
        for (JsonNode evidence : supplied.path("evidence"))
            assertTrue(ids.add(evidence.path("id").asText()), "Evidence IDs must not repeat");
        assertEquals(first.evidenceIds(), ids);
        assertTrue(prompts.systemPrompt().contains("Co-change is historical correlation"));
        assertTrue(prompts.systemPrompt().contains("Do not invent"));
        assertTrue(prompts.userPrompt(first).contains(first.payload()));
        for (ImpactItem item : fixture.impact().result().items()) {
            String target = AIContextBuilder.targetKey(item.entity().name(), item.level());
            if (first.evidenceByTarget().containsKey(target)) {
                assertTrue(first.evidenceIds().containsAll(first.evidenceByTarget().get(target)));
                JsonNode suppliedImpact = null;
                for (JsonNode node : supplied.path("impacts"))
                    if (node.path("component").asText().equals(item.entity().name())
                            && node.path("category").asText().equals(item.level())) suppliedImpact = node;
                assertNotNull(suppliedImpact);
                assertEquals(item.entity().startLine(), suppliedImpact.path("startLine").asInt());
                List<String> suppliedPath = new ArrayList<>();
                suppliedImpact.path("dependencyPath").forEach(part -> suppliedPath.add(part.asText()));
                assertEquals(item.path(), suppliedPath);
            }
        }
    }

    @Test
    void enforcesTightImpactAndCommitLimits() {
        Fixture fixture = newImpact();
        AIProperties limited = new AIProperties(true, "test-only-placeholder", config.model(),
                config.timeoutMillis(), 10_000, 1, 0, config.maxOutputTokens(), config.maxResponseChars());
        var context = new AIContextBuilder(limited, mapper).build(fixture.change(), fixture.impact());
        assertEquals(1, context.metadata().selectedImpacts());
        assertTrue(context.metadata().availableImpacts() > 1);
        assertTrue(context.metadata().truncated());
        assertTrue(context.payload().length() <= 6_000);
        assertFalse(context.payload().contains("SHARED_COMMIT"));
        assertFalse(context.payload().contains("FILE_COMMIT"));
    }

    @Test
    void postAndGetPersistValidatedReportWithoutChangingDeterministicImpact() throws Exception {
        Fixture fixture = newImpact();
        var context = contextBuilder.build(fixture.change(), fixture.impact());
        ImpactItem item = fixture.impact().result().items().getFirst();
        String ref = context.evidenceByTarget()
                .get(AIContextBuilder.targetKey(item.entity().name(), item.level())).iterator().next();
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse(report(item, ref), "req-test-success"));

        mvc.perform(post(path(), repositoryId, fixture.change().id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.report.impacts[0].evidenceReferences[0]").value(ref));
        mvc.perform(get(path(), repositoryId, fixture.change().id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.contextMetadata.gitAvailable").value(true));

        AIReasoning row = persisted(fixture);
        assertEquals("ANTHROPIC", row.provider);
        assertEquals(config.model(), row.model);
        assertEquals("req-test-success", row.requestId);
        assertNotNull(row.completedAt);
        assertTrue(row.resultJson.contains(ref));
        assertFalse(row.contextJson.contains("OrderService"));
        assertFalse(row.resultJson.contains("test-only-placeholder"));
        assertEquals(fixture.impact().result(), impacts.get(repositoryId, fixture.change().id()).result());
    }

    @Test
    void malformedModelJsonIsFailedAndDeterministicResultSurvives() throws Exception {
        Fixture fixture = newImpact();
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse("{broken", "req-invalid"));
        AIResult result = reasoning.run(repositoryId, fixture.change().id());
        assertEquals("FAILED", result.status());
        assertEquals("INVALID_RESPONSE", result.failureCode());
        assertNull(result.report());
        assertEquals("FAILED", persisted(fixture).status);
        assertEquals("SUCCESS", impacts.get(repositoryId, fixture.change().id()).result().status());
    }

    @Test
    void rejectsInventedEvidenceReference() throws Exception {
        Fixture fixture = newImpact();
        ImpactItem item = fixture.impact().result().items().getFirst();
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse(report(item, "E999999"), "req-ungrounded"));
        AIResult result = reasoning.run(repositoryId, fixture.change().id());
        assertEquals("FAILED", result.status());
        assertEquals("UNSUPPORTED_EVIDENCE", result.failureCode());
        assertNull(persisted(fixture).resultJson);
    }

    @Test
    void rejectsRealEvidenceWhenItBelongsToAnotherImpact() throws Exception {
        Fixture fixture = newImpact();
        var context = contextBuilder.build(fixture.change(), fixture.impact());
        ImpactItem first = fixture.impact().result().items().getFirst();
        String target = AIContextBuilder.targetKey(first.entity().name(), first.level());
        String unrelated = context.evidenceIds().stream()
                .filter(id -> !context.evidenceByTarget().get(target).contains(id))
                .findFirst().orElseThrow();
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse(report(first, unrelated), "req-wrong-target"));
        assertEquals("UNSUPPORTED_EVIDENCE", reasoning.run(repositoryId, fixture.change().id()).failureCode());
    }

    @Test
    void rejectsOtherImpactsEvidenceMentionedInsideReason() throws Exception {
        Fixture fixture = newImpact();
        var context = contextBuilder.build(fixture.change(), fixture.impact());
        ImpactItem first = fixture.impact().result().items().getFirst();
        String target = AIContextBuilder.targetKey(first.entity().name(), first.level());
        String own = context.evidenceByTarget().get(target).iterator().next();
        String unrelated = context.evidenceIds().stream()
                .filter(id -> !context.evidenceByTarget().get(target).contains(id))
                .findFirst().orElseThrow();
        String response = report(first, own).replace("Review this affected component.",
                "Review this affected component using " + unrelated + ".");
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse(response, "req-reason-wrong-target"));
        assertEquals("UNSUPPORTED_EVIDENCE", reasoning.run(repositoryId, fixture.change().id()).failureCode());
    }

    @Test
    void rejectsMissingFieldsAndMalformedArrays() {
        Fixture fixture = newImpact();
        when(provider.generate(anyString(), anyString(), anyInt())).thenReturn(
                new AIProvider.ProviderResponse("{\"summary\":\"Review\",\"impacts\":[]}", "req-fields"));
        assertEquals("INVALID_RESPONSE", reasoning.run(repositoryId, fixture.change().id()).failureCode());
        when(provider.generate(anyString(), anyString(), anyInt())).thenReturn(
                new AIProvider.ProviderResponse("{\"summary\":\"Review\",\"impacts\":{},\"risks\":[],"
                        + "\"recommendedTests\":[],\"manualReviewAreas\":[],\"uncertainties\":[]}", "req-array"));
        assertEquals("INVALID_RESPONSE", reasoning.run(repositoryId, fixture.change().id()).failureCode());
        assertEquals("SUCCESS", impacts.get(repositoryId, fixture.change().id()).result().status());
    }

    @Test
    void providerFailureIsIsolatedFromSavedImpact() throws Exception {
        Fixture fixture = newImpact();
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenThrow(new AIProviderException("AI_RATE_LIMITED", "Rate limit", "req-rate"));
        AIResult result = reasoning.run(repositoryId, fixture.change().id());
        assertEquals("FAILED", result.status());
        assertEquals("AI_RATE_LIMITED", result.failureCode());
        assertEquals("req-rate", persisted(fixture).requestId);
        assertEquals("SUCCESS", impacts.get(repositoryId, fixture.change().id()).result().status());
        assertEquals(result.id(), reasoning.get(repositoryId, fixture.change().id()).id());
    }

    @Test
    void requiresSavedDeterministicImpactAndCorrectRepositoryScope() throws Exception {
        Change change = changes.create(repositoryId, "Modify OrderService");
        mvc.perform(post(path(), repositoryId, change.id()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No deterministic impact analysis yet."));
        mvc.perform(post(path(), UUID.randomUUID(), change.id()))
                .andExpect(status().isNotFound());
        verify(provider, never()).generate(anyString(), anyString(), anyInt());
    }

    @Test
    void disabledModePreservesImpactAndSkipsProvider() {
        Fixture fixture = newImpact();
        AIResult result = configuredReasoning(false, "test-only-placeholder")
                .run(repositoryId, fixture.change().id());
        assertEquals("DISABLED", result.status());
        assertEquals("AI_DISABLED", result.failureCode());
        assertEquals("DISABLED", persisted(fixture).status);
        assertEquals("SUCCESS", impacts.get(repositoryId, fixture.change().id()).result().status());
        verify(provider, never()).generate(anyString(), anyString(), anyInt());
    }

    @Test
    void missingKeyIsNotConfiguredAndSkipsProvider() {
        Fixture fixture = newImpact();
        AIResult result = configuredReasoning(true, "")
                .run(repositoryId, fixture.change().id());
        assertEquals("NOT_CONFIGURED", result.status());
        assertEquals("AI_NOT_CONFIGURED", result.failureCode());
        assertEquals("NOT_CONFIGURED", persisted(fixture).status);
        assertEquals("SUCCESS", impacts.get(repositoryId, fixture.change().id()).result().status());
        verify(provider, never()).generate(anyString(), anyString(), anyInt());
    }

    private AIReasoningService configuredReasoning(boolean enabled, String apiKey) {
        AIProperties options = new AIProperties(enabled, apiKey, config.model(), config.timeoutMillis(),
                config.maxInputChars(), config.maxImpacts(), config.maxCommitsPerImpact(),
                config.maxOutputTokens(), config.maxResponseChars());
        return new DefaultAIReasoningService(impacts, changes, persistence, provider,
                options, contextBuilder, prompts, validator, json);
    }

    private Fixture newImpact() {
        Change change = changes.create(repositoryId, "Modify OrderService");
        Impact impact = impacts.run(repositoryId, change.id(), null);
        assertEquals("SUCCESS", impact.result().status());
        assertEquals("AVAILABLE", impact.result().gitStatus().state());
        return new Fixture(changes.get(repositoryId, change.id()), impact);
    }

    private AIReasoning persisted(Fixture fixture) {
        return reasoningRows.findFirstByImpactAnalysisIdOrderByCreatedAtDesc(fixture.impact().id()).orElseThrow();
    }

    private String report(ImpactItem item, String ref) throws Exception {
        return mapper.writeValueAsString(Map.of(
                "summary", "Review OrderService and related components.",
                "impacts", List.of(Map.of(
                        "component", item.entity().name(), "category", item.level(),
                        "assessment", "REVIEW_RECOMMENDED", "reason", "Review this affected component.",
                        "evidenceReferences", List.of(ref), "certainty", "SUPPORTED_BY_EVIDENCE")),
                "risks", List.of("Behavior may need review."),
                "recommendedTests", List.of("Test OrderService behavior."),
                "manualReviewAreas", List.of(), "uncertainties", List.of()));
    }

    private static String path() {
        return "/api/repositories/{repositoryId}/changes/{changeId}/impact/ai";
    }

    private static void write(Path root, String relative, String contents) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, contents);
    }

    private static void commit(Git git, String message) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setMessage(message).setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com").call();
    }

    private record Fixture(Change change, Impact impact) {}
}
