package dev.impact;

import dev.impact.dto.AnalysisDtos.RelationshipInfo;
import dev.impact.dto.ChangeDtos.Candidate;
import dev.impact.dto.ChangeDtos.CandidateResult;
import dev.impact.dto.ChangeDtos.EntityRef;
import dev.impact.dto.ChangeDtos.ImpactItem;
import dev.impact.dto.ChangeDtos.ImpactResult;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.exception.ApiException;
import dev.impact.repository.ImpactAnalysisRepository;
import dev.impact.service.AnalysisService;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ChangeStructure;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.ImpactEngine;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:impact-engine-step9",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "debug=false"
})
@AutoConfigureMockMvc
class ImpactEngineTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("impact.import-root", () -> temp.toString());
        registry.add("impact.storage-root", () -> temp.resolve("snapshots").toString());
    }

    @Autowired ImpactEngine engine;
    @Autowired RepositoryService repositories;
    @Autowired AnalysisService analysis;
    @Autowired ChangeRequestService changes;
    @Autowired ImpactAnalysisService impacts;
    @Autowired ImpactAnalysisRepository rows;
    @Autowired JsonSnapshots json;
    @Autowired MockMvc mvc;

    @Test
    void classifiesDirectIndirectRelatedAndTestWithTraceablePaths() {
        Graph graph = graph();
        ImpactResult result = engine.analyze(graph.structure(), candidate(graph.target(), "EXACT"), 3, 50);

        assertEquals("SUCCESS", result.status());
        assertEquals(ImpactEngine.VERSION, result.engineVersion());
        assertFalse(result.truncated());
        assertEquals(7, result.items().size());
        assertItem(result, graph.target(), "DIRECT", 0, List.of("demo.Target"));
        ImpactItem caller = assertItem(result, graph.caller(), "INDIRECT", 1,
                List.of("demo.Caller", "demo.Target"));
        assertTrue(caller.evidence().stream().anyMatch(e ->
                e.kind().equals("STRUCTURE") && e.relationship().equals("CALL")
                        && e.lineNumber() == 11));
        ImpactItem method = assertItem(result, graph.callerMethod(), "INDIRECT", 1,
                List.of("demo.Caller#invoke()", "demo.Target"));
        assertTrue(method.reason().contains("call site"));
        assertItem(result, graph.transit(), "INDIRECT", 2,
                List.of("demo.Transit", "demo.Caller", "demo.Target"));
        assertItem(result, graph.importer(), "RELATED", 1,
                List.of("demo.Importer", "demo.Target"));
        assertItem(result, graph.dependency(), "RELATED", 1,
                List.of("demo.Target", "demo.Dependency"));
        ImpactItem test = assertItem(result, graph.targetTest(), "TEST", 1,
                List.of("demo.TargetTest", "demo.Target"));
        assertEquals("NAMING", test.evidence().getFirst().kind());
        assertTrue(result.items().stream().noneMatch(i -> i.entity().id().equals(graph.unknown().id())));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unresolved/ambiguous")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("partial")));
    }

    @Test
    void weakCandidatesNeverBecomeDirectOrIndirectImpacts() {
        Graph graph = graph();
        for (String tier : List.of("PROBABLE", "KEYWORD")) {
            ImpactResult result = engine.analyze(graph.structure(), candidate(graph.target(), tier), 2, 50);
            assertEquals("RELATED", item(result, graph.target()).level());
            assertEquals("RELATED", item(result, graph.caller()).level());
            assertTrue(result.items().stream().noneMatch(i ->
                    i.level().equals("DIRECT") || i.level().equals("INDIRECT")));
            assertTrue(result.warnings().stream().anyMatch(w -> w.contains("No explicit target")));
        }
        ImpactResult noCandidates = engine.analyze(graph.structure(), new CandidateResult(List.of(), false), 3, 50);
        assertEquals("NO_CANDIDATES", noCandidates.status());
        assertTrue(noCandidates.items().isEmpty());
    }

    @Test
    void boundsDepthAndResultsAndTerminatesOnCycles() {
        Graph graph = graph();
        CandidateResult exact = candidate(graph.target(), "EXACT");
        ImpactResult atZero = engine.analyze(graph.structure(), exact, 0, 50);
        assertEquals(List.of(graph.target().id()), atZero.items().stream().map(i -> i.entity().id()).toList());
        ImpactResult atOne = engine.analyze(graph.structure(), exact, 1, 50);
        assertTrue(atOne.items().stream().noneMatch(i -> i.entity().id().equals(graph.transit().id())));
        assertTrue(atOne.items().stream().allMatch(i -> i.depth() <= 1));

        ImpactResult limited = engine.analyze(graph.structure(), exact, 3, 2);
        assertTrue(limited.truncated());
        assertEquals(2, limited.items().size());
        assertTrue(limited.warnings().stream().anyMatch(w -> w.contains("limit reached")));

        List<RelationshipInfo> cycle = new ArrayList<>(graph.structure().relationships());
        cycle.add(edge(graph.target(), graph.caller(), "FIELD", "INTERNAL", 8));
        ChangeStructure.Structure cyclic = new ChangeStructure.Structure(Instant.EPOCH, "COMPLETE", 0,
                graph.structure().entities(), cycle);
        ImpactResult first = engine.analyze(cyclic, exact, 8, 50);
        ImpactResult second = engine.analyze(cyclic, exact, 8, 50);
        assertEquals(first, second);
        assertEquals(first.items().size(), first.items().stream().map(i -> i.entity().id()).distinct().count());
        assertTrue(first.items().stream().allMatch(i -> i.depth() <= 8));
    }

    @Test
    void reportsTruncationWhenSeedMatchesAloneExceedResultLimit() {
        List<EntityRef> entities = List.of(
                type("Alpha", "src/main/java/demo/Alpha.java"),
                type("Beta", "src/main/java/demo/Beta.java"),
                type("Gamma", "src/main/java/demo/Gamma.java"));
        CandidateResult candidates = new CandidateResult(entities.stream()
                .map(e -> new Candidate(e, "EXACT", List.of(), "Explicit name match."))
                .toList(), false);
        ChangeStructure.Structure structure = new ChangeStructure.Structure(Instant.EPOCH, "COMPLETE", 0,
                entities, List.of());

        ImpactResult result = engine.analyze(structure, candidates, 0, 2);

        assertEquals(2, result.items().size());
        assertTrue(result.truncated());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("limit reached")));
    }

    @Test
    void persistsIndependentImpactSnapshotsAndReturnsLatest() throws Exception {
        Path source = Files.createTempDirectory(temp, "impact-");
        write(source, "src/main/java/demo/Target.java", "package demo; public class Target {}\n");
        write(source, "src/main/java/demo/Caller.java",
                "package demo; public class Caller { Target target; }\n");
        UUID repositoryId = repositories.importLocal(new LocalImport("Impact fixture", source.toString())).id();
        assertEquals("COMPLETE", analysis.analyze(repositoryId, false).status());
        var change = changes.create(repositoryId, "Modify Target");
        assertEquals(404, assertThrows(ApiException.class,
                () -> impacts.get(repositoryId, change.id())).status().value());
        assertEquals(400, assertThrows(ApiException.class,
                () -> impacts.run(repositoryId, change.id(), -1)).status().value());
        mvc.perform(post("/api/repositories/{repo}/changes/{change}/impact", repositoryId, change.id())
                        .contentType("application/json")
                        .content("{\"maxDepth\":9}"))
                .andExpect(status().isBadRequest());

        var first = impacts.run(repositoryId, change.id(), 1);
        assertEquals("SUCCESS", first.result().status());
        assertEquals(1, first.result().maxDepth());
        assertEquals("DIRECT", first.result().items().stream()
                .filter(i -> i.entity().name().equals("demo.Target")).findFirst().orElseThrow().level());
        assertEquals("INDIRECT", first.result().items().stream()
                .filter(i -> i.entity().name().equals("demo.Caller")).findFirst().orElseThrow().level());
        String originalJson = rows.findById(first.id()).orElseThrow().resultJson;
        var second = impacts.run(repositoryId, change.id(), 0);
        assertNotEquals(first.id(), second.id());
        assertEquals(second.id(), impacts.get(repositoryId, change.id()).id());
        assertEquals(0, second.result().maxDepth());
        assertEquals(originalJson, rows.findById(first.id()).orElseThrow().resultJson);
        assertEquals(first.result(), json.read(originalJson, ImpactResult.class));
        assertEquals("IMPACT_ANALYZED", changes.get(repositoryId, change.id()).status());
        assertEquals(404, assertThrows(ApiException.class,
                () -> impacts.get(UUID.randomUUID(), change.id())).status().value());
    }

    private static Graph graph() {
        EntityRef target = type("Target", "src/main/java/demo/Target.java");
        EntityRef caller = type("Caller", "src/main/java/demo/Caller.java");
        EntityRef transit = type("Transit", "src/main/java/demo/Transit.java");
        EntityRef importer = type("Importer", "src/main/java/demo/Importer.java");
        EntityRef dependency = type("Dependency", "src/main/java/demo/Dependency.java");
        EntityRef targetTest = type("TargetTest", "src/test/java/demo/TargetTest.java");
        EntityRef unknown = type("Unknown", "src/main/java/demo/Unknown.java");
        EntityRef callerMethod = new EntityRef(UUID.randomUUID(), "METHOD", "demo.Caller#invoke()",
                caller.fileId(), caller.filePath(), caller.id(), 5, 15);
        List<RelationshipInfo> edges = List.of(
                edge(caller, target, "CALL", "INTERNAL", 11),
                edge(transit, caller, "FIELD", "INTERNAL", 7),
                edge(importer, target, "IMPORT", "INTERNAL", 5),
                edge(target, dependency, "FIELD", "INTERNAL", 4),
                edge(unknown, target, "CALL", "AMBIGUOUS", 3));
        ChangeStructure.Structure structure = new ChangeStructure.Structure(Instant.EPOCH, "PARTIAL", 1,
                List.of(target, caller, transit, importer, dependency, targetTest, unknown, callerMethod), edges);
        return new Graph(structure, target, caller, callerMethod, transit, importer, dependency, targetTest, unknown);
    }

    private static EntityRef type(String simpleName, String path) {
        return new EntityRef(UUID.randomUUID(), "CLASS", "demo." + simpleName,
                UUID.randomUUID(), path, null, 1, 30);
    }

    private static RelationshipInfo edge(EntityRef source, EntityRef target, String kind,
                                         String resolution, int line) {
        return new RelationshipInfo(UUID.randomUUID(), source.id(), target.id(), source.fileId(), target.fileId(),
                source.name(), target.name(), kind, resolution, line, "Saved " + kind + " edge");
    }

    private static CandidateResult candidate(EntityRef entity, String tier) {
        return new CandidateResult(List.of(new Candidate(entity, tier, List.of("target"),
                "Identifier match for fixture.")), false);
    }

    private static ImpactItem assertItem(ImpactResult result, EntityRef entity, String level,
                                         int depth, List<String> path) {
        ImpactItem found = item(result, entity);
        assertEquals(level, found.level(), entity.name());
        assertEquals(depth, found.depth(), entity.name());
        assertEquals(path, found.path(), entity.name());
        assertFalse(found.evidence().isEmpty(), entity.name());
        return found;
    }

    private static ImpactItem item(ImpactResult result, EntityRef entity) {
        return result.items().stream().filter(i -> i.entity().id().equals(entity.id()))
                .findFirst().orElseThrow();
    }

    private static void write(Path root, String relative, String contents) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, contents);
    }

    private record Graph(ChangeStructure.Structure structure, EntityRef target, EntityRef caller,
                         EntityRef callerMethod, EntityRef transit, EntityRef importer,
                         EntityRef dependency, EntityRef targetTest, EntityRef unknown) {}
}
