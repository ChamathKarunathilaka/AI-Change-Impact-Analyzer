package dev.impact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.impact.dto.ChangeDtos.Change;
import dev.impact.dto.ChangeDtos.Impact;
import dev.impact.dto.ChangeDtos.ImpactItem;
import dev.impact.repository.AIReasoningRepository;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.ai.AIContextBuilder;
import dev.impact.service.ai.AIProvider;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Exercises the public API chain and reloads the records it produced. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:workflow-api",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "impact.ai.enabled=true",
        "impact.ai.api-key=present-for-mock-provider"
})
@AutoConfigureMockMvc
class WorkflowApiTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("impact.import-root", () -> temp.toString());
        registry.add("impact.storage-root", () -> temp.resolve("snapshots").toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired ChangeRequestService changes;
    @Autowired ImpactAnalysisService impacts;
    @Autowired AIContextBuilder contextBuilder;
    @Autowired AIReasoningRepository aiRows;
    @MockitoBean AIProvider provider;

    @Test
    void importsAnalyzesExplainsAndReloadsOneRealisticChange() throws Exception {
        Path source = Files.createDirectory(temp.resolve("orders"));
        try (Git git = Git.init().setDirectory(source.toFile()).call()) {
            write(source, "src/main/java/demo/OrderRepository.java",
                    "package demo; public interface OrderRepository { void save(); }\n");
            write(source, "src/main/java/demo/OrderService.java",
                    "package demo; public class OrderService { OrderRepository repository; "
                            + "public void update() { repository.save(); } }\n");
            write(source, "src/main/java/demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; "
                            + "public void change() { service.update(); } }\n");
            write(source, "src/test/java/demo/OrderServiceTest.java",
                    "package demo; public class OrderServiceTest { OrderService service; }\n");
            commit(git, "Add order flow and test");
            write(source, "src/main/java/demo/OrderService.java",
                    "package demo; public class OrderService { OrderRepository repository; "
                            + "public void update() { repository.save(); } public void audit() {} }\n");
            write(source, "src/main/java/demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; "
                            + "public void change() { service.update(); } public void audit() {} }\n");
            commit(git, "Update service and controller together");
        }

        when(provider.provider()).thenReturn("ANTHROPIC");
        JsonNode repository = json(mvc.perform(post("/api/repositories/local")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("name", "Order workflow", "path", source.toString()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileCount").value(4)));
        UUID repoId = uuid(repository, "id");
        json(mvc.perform(get("/api/repositories/{repo}", repoId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("READY")));
        JsonNode files = json(mvc.perform(get("/api/repositories/{repo}/files", repoId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4)));
        UUID serviceFileId = findFileId(files.path("items"), "src/main/java/demo/OrderService.java");

        JsonNode analysis = json(mvc.perform(post("/api/repositories/{repo}/analysis", repoId))
                .andExpect(status().isOk()));
        assertEquals(4, analysis.path("javaFiles").asInt());
        assertEquals(4, analysis.path("parsedFiles").asInt());
        assertTrue(analysis.path("typeCount").asInt() >= 4);
        assertTrue(analysis.path("methodCount").asInt() >= 4);
        assertTrue(analysis.path("relationshipCount").asInt() > 0);
        JsonNode classes = json(mvc.perform(get("/api/repositories/{repo}/classes", repoId))
                .andExpect(status().isOk()));
        UUID serviceTypeId = findTypeId(classes, "demo.OrderService");
        json(mvc.perform(get("/api/repositories/{repo}/classes/{type}/methods", repoId, serviceTypeId))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").exists()));
        JsonNode relationships = json(mvc.perform(get("/api/repositories/{repo}/relationships", repoId))
                .andExpect(status().isOk()));
        assertTrue(relationships.size() > 0);

        JsonNode changeCreated = json(mvc.perform(post("/api/repositories/{repo}/changes", repoId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Modify OrderService\"}"))
                .andExpect(status().isCreated()));
        UUID changeId = uuid(changeCreated, "id");
        assertEquals(repoId.toString(), changeCreated.path("repositoryId").asText());
        assertTrue(hasExactCandidate(changeCreated.path("candidates"), "demo.OrderService"));
        JsonNode changeReloaded = json(mvc.perform(get("/api/repositories/{repo}/changes/{change}", repoId, changeId))
                .andExpect(status().isOk()));
        assertEquals(changeCreated.path("candidates"), changeReloaded.path("candidates"));

        mvc.perform(post("/api/repositories/{repo}/changes/{change}/impact/ai", repoId, changeId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No deterministic impact analysis yet."));
        JsonNode impactCreated = json(mvc.perform(post("/api/repositories/{repo}/changes/{change}/impact", repoId, changeId)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()));
        assertEquals("SUCCESS", impactCreated.path("result").path("status").asText());
        assertEquals("AVAILABLE", impactCreated.path("result").path("gitStatus").path("state").asText());
        assertTrue(hasImpact(impactCreated.path("result").path("items"), "demo.OrderService", "DIRECT"));
        assertTrue(hasImpact(impactCreated.path("result").path("items"), "demo.OrderController", "INDIRECT"));
        assertTrue(hasImpact(impactCreated.path("result").path("items"), "demo.OrderServiceTest", "TEST"));
        JsonNode impactReloaded = json(mvc.perform(get("/api/repositories/{repo}/changes/{change}/impact", repoId, changeId))
                .andExpect(status().isOk()));
        assertEquals(impactCreated.path("result"), impactReloaded.path("result"));
        UUID impactId = uuid(impactCreated, "id");

        mvc.perform(get("/api/repositories/{repo}/git", repoId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("AVAILABLE"));
        mvc.perform(get("/api/repositories/{repo}/git/commits", repoId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.commits.length()").value(2));
        mvc.perform(get("/api/repositories/{repo}/git/files/{file}/history", repoId, serviceFileId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.commits.length()").value(2));
        JsonNode cochanges = json(mvc.perform(get("/api/repositories/{repo}/git/files/{file}/cochanges", repoId, serviceFileId))
                .andExpect(status().isOk()));
        assertEquals(2, sharedCommits(cochanges.path("files"), "src/main/java/demo/OrderController.java"));
        mvc.perform(get("/api/repositories/{repo}/changes/{change}/impact/git", repoId, changeId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status.state").value("AVAILABLE"));

        Change savedChange = changes.get(repoId, changeId);
        Impact savedImpact = impacts.get(repoId, changeId);
        var context = contextBuilder.build(savedChange, savedImpact);
        assertTrue(context.payload().contains("HISTORICAL"));
        assertTrue(context.payload().contains("STRUCTURAL"));
        assertFalse(context.payload().contains("package demo;"));
        ImpactItem serviceItem = savedImpact.result().items().stream()
                .filter(item -> item.entity().name().equals("demo.OrderService") && item.level().equals("DIRECT"))
                .findFirst().orElseThrow();
        String reference = context.evidenceByTarget()
                .get(AIContextBuilder.targetKey(serviceItem.entity().name(), serviceItem.level()))
                .iterator().next();
        String report = mapper.writeValueAsString(Map.of(
                "summary", "Review the saved order service impact.",
                "impacts", List.of(Map.of("component", serviceItem.entity().name(),
                        "category", serviceItem.level(), "assessment", "REVIEW_RECOMMENDED",
                        "reason", "The saved impact identifies the service for review.",
                        "evidenceReferences", List.of(reference), "certainty", "SUPPORTED_BY_EVIDENCE")),
                "risks", List.of(), "recommendedTests", List.of("Test the order update flow."),
                "manualReviewAreas", List.of(), "uncertainties", List.of()));
        when(provider.generate(anyString(), anyString(), anyInt()))
                .thenReturn(new AIProvider.ProviderResponse(report, "req-workflow-local"));
        JsonNode aiCreated = json(mvc.perform(post("/api/repositories/{repo}/changes/{change}/impact/ai", repoId, changeId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED")));
        assertEquals(impactId.toString(), aiCreated.path("impactAnalysisId").asText());
        assertEquals(reference, aiCreated.path("report").path("impacts").get(0)
                .path("evidenceReferences").get(0).asText());
        JsonNode aiReloaded = json(mvc.perform(get("/api/repositories/{repo}/changes/{change}/impact/ai", repoId, changeId))
                .andExpect(status().isOk()));
        assertEquals(aiCreated, aiReloaded);
        assertEquals(impactCreated.path("result"), json(mvc.perform(
                        get("/api/repositories/{repo}/changes/{change}/impact", repoId, changeId))
                .andExpect(status().isOk())).path("result"));
        var persistedAI = aiRows.findFirstByImpactAnalysisIdOrderByCreatedAtDesc(impactId).orElseThrow();
        assertEquals("COMPLETED", persistedAI.status);
        assertNotNull(persistedAI.resultJson);
        assertNotNull(persistedAI.contextJson);
        assertEquals("req-workflow-local", persistedAI.requestId);

        for (String table : List.of("repository_project", "code_file", "code_type", "code_method",
                "code_relationship", "change_request", "impact_analysis", "ai_reasoning")) {
            Integer count = jdbc.queryForObject("select count(*) from " + table, Integer.class);
            assertNotNull(count);
            assertTrue(count > 0, table + " should contain persisted data");
        }

        mvc.perform(post("/api/repositories/{repo}/changes", repoId)
                        .contentType(MediaType.APPLICATION_JSON).content("{invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/repositories/{repo}/changes/{change}", UUID.randomUUID(), changeId))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/repositories/{repo}/changes/{change}/impact", repoId, UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    private JsonNode json(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private static UUID uuid(JsonNode node, String field) {
        return UUID.fromString(node.path(field).asText());
    }

    private static UUID findFileId(JsonNode files, String path) {
        for (JsonNode file : files) if (path.equals(file.path("relativePath").asText())) return uuid(file, "id");
        throw new AssertionError("File absent: " + path);
    }

    private static UUID findTypeId(JsonNode classes, String name) {
        for (JsonNode type : classes) if (name.equals(type.path("qualifiedName").asText())) return uuid(type, "id");
        throw new AssertionError("Type absent: " + name);
    }

    private static boolean hasExactCandidate(JsonNode candidates, String name) {
        for (JsonNode candidate : candidates)
            if (name.equals(candidate.path("entity").path("name").asText())
                    && "EXACT".equals(candidate.path("matchKind").asText())) return true;
        return false;
    }

    private static boolean hasImpact(JsonNode items, String name, String category) {
        for (JsonNode item : items)
            if (name.equals(item.path("entity").path("name").asText())
                    && category.equals(item.path("level").asText())) return true;
        return false;
    }

    private static int sharedCommits(JsonNode files, String path) {
        for (JsonNode file : files)
            if (path.equals(file.path("filePath").asText())) return file.path("sharedCommitCount").asInt();
        throw new AssertionError("Co-change absent: " + path);
    }

    private static void write(Path root, String relative, String contents) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, contents);
    }

    private static void commit(Git git, String message) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setMessage(message).setAuthor("Workflow", "test@example.com")
                .setCommitter("Workflow", "test@example.com").call();
    }
}
