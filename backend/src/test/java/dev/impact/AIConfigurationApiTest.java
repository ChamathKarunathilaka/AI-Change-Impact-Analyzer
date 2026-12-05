package dev.impact;

import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.service.AnalysisService;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.RepositoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies that a configured-on API with no key remains a usable deterministic application. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-no-key-api",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "impact.ai.enabled=true",
        "impact.ai.api-key="
})
@AutoConfigureMockMvc
class AIConfigurationApiTest {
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
    @Autowired MockMvc mvc;

    @Test
    void missingKeyPersistsNotConfiguredThroughPostAndGet() throws Exception {
        Path source = Files.createDirectory(temp.resolve("source"));
        Files.writeString(source.resolve("OrderService.java"), "class OrderService { void update() {} }\n");
        var repository = repositories.importLocal(new LocalImport("No-key fixture", source.toString()));
        analysis.analyze(repository.id(), false);
        var change = changes.create(repository.id(), "Modify OrderService");
        var deterministic = impacts.run(repository.id(), change.id(), null);
        assertEquals("SUCCESS", deterministic.result().status());

        String path = "/api/repositories/{repo}/changes/{change}/impact/ai";
        mvc.perform(post(path, repository.id(), change.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.failureCode").value("AI_NOT_CONFIGURED"))
                .andExpect(jsonPath("$.report").doesNotExist());
        mvc.perform(get(path, repository.id(), change.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.impactAnalysisId").value(deterministic.id().toString()));
        assertEquals("SUCCESS", impacts.get(repository.id(), change.id()).result().status());
    }
}
