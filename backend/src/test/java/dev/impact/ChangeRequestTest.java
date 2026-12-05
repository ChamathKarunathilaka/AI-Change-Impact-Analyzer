package dev.impact;

import dev.impact.dto.ChangeDtos.Candidate;
import dev.impact.dto.ChangeDtos.Change;
import dev.impact.dto.ChangeDtos.EntityRef;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.exception.ApiException;
import dev.impact.model.ChangeRequest;
import dev.impact.repository.ChangeRequestRepository;
import dev.impact.service.AnalysisService;
import dev.impact.service.CandidateMatcher;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.JsonSnapshots;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:change-request-step9",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "debug=false"
})
@AutoConfigureMockMvc
class ChangeRequestTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("impact.import-root", () -> temp.toString());
        registry.add("impact.storage-root", () -> temp.resolve("snapshots").toString());
    }

    @Autowired RepositoryService repositories;
    @Autowired AnalysisService analysis;
    @Autowired ChangeRequestService changes;
    @Autowired ChangeRequestRepository rows;
    @Autowired CandidateMatcher matcher;
    @Autowired JsonSnapshots json;
    @Autowired MockMvc mvc;

    @Test
    void persistsTrimmedRequestAndCandidateSnapshotWithinRepository() throws Exception {
        UUID repositoryId = analyzedRepository();
        Change created = changes.create(repositoryId, "  Modify InvoicePaymentCoordinator  ");
        Change loaded = changes.get(repositoryId, created.id());
        ChangeRequest row = rows.findById(created.id()).orElseThrow();

        assertEquals("Modify InvoicePaymentCoordinator", created.description());
        assertEquals(created, loaded);
        assertEquals("CANDIDATES_IDENTIFIED", created.status());
        assertEquals(CandidateMatcher.VERSION, created.matcherVersion());
        assertNotNull(created.structureAnalyzedAt());
        assertFalse(created.stale());
        assertTrue(created.candidates().stream().anyMatch(c ->
                c.entity().name().equals("demo.InvoicePaymentCoordinator")
                        && c.matchKind().equals("EXACT")));
        assertEquals(created.candidates(), json.read(row.candidatesJson,
                dev.impact.dto.ChangeDtos.CandidateResult.class).candidates());
        assertEquals(created.id(), changes.list(repositoryId, 0, 20).items().getFirst().id());
        assertEquals(404, assertThrows(ApiException.class,
                () -> changes.get(UUID.randomUUID(), created.id())).status().value());

        mvc.perform(get("/api/repositories/{repo}/changes/{change}", repositoryId, created.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Modify InvoicePaymentCoordinator"))
                .andExpect(jsonPath("$.candidates.length()").isNumber());
    }

    @Test
    void exactProbableKeywordAndNoMatchHaveDistinctOutcomes() {
        EntityRef entity = new EntityRef(UUID.randomUUID(), "CLASS", "demo.InvoicePaymentCoordinator",
                UUID.randomUUID(), "src/main/java/demo/InvoicePaymentCoordinator.java", null, 1, 20);
        assertEquals("EXACT", singleMatch("Review InvoicePaymentCoordinator", entity).matchKind());
        assertEquals("EXACT", singleMatch("Review demo.InvoicePaymentCoordinator", entity).matchKind());
        assertEquals("PROBABLE", singleMatch("Review invoice payment flow", entity).matchKind());
        assertEquals("KEYWORD", singleMatch("Review invoice routing", entity).matchKind());
        assertTrue(matcher.match("Review billing ledger", List.of(entity)).candidates().isEmpty());
        assertNotEquals("EXACT", singleMatch("Review InvoicePaymentCoordinatorExtra", entity).matchKind());
    }

    @Test
    void noMatchIsSavedAndValidationRejectsInvalidRequests() throws Exception {
        UUID repositoryId = analyzedRepository();
        Change noMatch = changes.create(repositoryId, "Review unrelated ledger behavior");
        assertEquals("NO_CANDIDATES", noMatch.status());
        assertTrue(noMatch.candidates().isEmpty());
        assertEquals(noMatch, changes.get(repositoryId, noMatch.id()));

        assertEquals(400, assertThrows(ApiException.class,
                () -> changes.create(repositoryId, " \t ")).status().value());
        assertEquals(400, assertThrows(ApiException.class,
                () -> changes.create(repositoryId, "x".repeat(4001))).status().value());
        assertEquals(404, assertThrows(ApiException.class,
                () -> changes.create(UUID.randomUUID(), "Review InvoicePaymentCoordinator")).status().value());

        mvc.perform(post("/api/repositories/{repo}/changes", repositoryId)
                        .contentType("application/json")
                        .content("{\"description\":\"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/repositories/{repo}/changes", repositoryId)
                        .contentType("application/json")
                        .content("{\"description\":\"Review InvoicePaymentCoordinator\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CANDIDATES_IDENTIFIED"));
    }

    @Test
    void requiresCompletedStructureAnalysisBeforeCreatingRequest() throws Exception {
        Path source = Files.createTempDirectory(temp, "unanalysed-");
        Files.writeString(source.resolve("Only.java"), "class Only {}\n");
        UUID repositoryId = repositories.importLocal(new LocalImport("Unanalysed", source.toString())).id();
        assertEquals(409, assertThrows(ApiException.class,
                () -> changes.create(repositoryId, "Review Only")).status().value());
        assertTrue(changes.list(repositoryId, 0, 20).items().isEmpty());
    }

    private Candidate singleMatch(String description, EntityRef entity) {
        return matcher.match(description, List.of(entity)).candidates().getFirst();
    }

    private UUID analyzedRepository() throws Exception {
        Path source = Files.createTempDirectory(temp, "change-");
        Path file = source.resolve("src/main/java/demo/InvoicePaymentCoordinator.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "package demo; public class InvoicePaymentCoordinator { void route() {} }\n"
                + "// Fixture " + UUID.randomUUID() + "\n");
        UUID repositoryId = repositories.importLocal(new LocalImport("Change fixture", source.toString())).id();
        assertEquals("COMPLETE", analysis.analyze(repositoryId, false).status());
        return repositoryId;
    }
}
