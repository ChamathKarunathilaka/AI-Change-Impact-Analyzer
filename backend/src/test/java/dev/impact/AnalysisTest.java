package dev.impact;

import static org.junit.jupiter.api.Assertions.*;

import dev.impact.dto.AnalysisDtos.*;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.exception.ApiException;
import dev.impact.service.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

import java.nio.file.*;
import java.util.*;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:analysis",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "debug=false"
        })
class AnalysisTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("impact.storage-root", () -> temp.resolve("storage").toString());
        r.add("impact.import-root", () -> temp.toString());
    }

    @Autowired RepositoryService repositories;
    @Autowired AnalysisService analysis;

    static void source(Path root, String name, String text) throws Exception {
        Path path = root.resolve(name);
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    @Test
    void resolvesStructureCallsAndReverseDependenciesAndCachesResults() throws Exception {
        Path root = temp.resolve("app");
        source(
                root,
                "demo/Store.java",
                "package demo; public interface Store { String find(int id); }");
        source(root, "demo/Base.java", "package demo; public class Base {}");
        source(
                root,
                "demo/StoreImpl.java",
                "package demo; public class StoreImpl extends Base implements Store { public String"
                    + " find(int id) { return \"ok\"; } public String find(String key) { return"
                    + " key; } }");
        source(
                root,
                "demo/Service.java",
                "package demo; import demo.Store; public class Service { private final Store store;"
                    + " public Service(Store store) { this.store=store; } public String run() {"
                    + " return store.find(1); } public static class Nested { public void nested()"
                    + " {} } }");
        source(root, "demo/Broken.java", "package demo; class Broken { void ( }");
        source(
                root,
                "demo/Unknown.java",
                "package demo; class Unknown { void run() { missing.call(); } }");
        UUID repo = repositories.importLocal(new LocalImport("App", root.toString())).id();
        var summary = analysis.analyze(repo, false);
        assertEquals("PARTIAL", summary.status());
        assertEquals(6, summary.javaFiles());
        assertEquals(5, summary.parsedFiles());
        assertEquals(6, summary.typeCount());
        assertTrue(summary.unresolvedCount() > 0);
        assertFalse(summary.warnings().isEmpty());
        var types = analysis.classes(repo, null);
        TypeInfo impl = find(types, "demo.StoreImpl"),
                store = find(types, "demo.Store"),
                service = find(types, "demo.Service");
        var outgoing = analysis.relationships(repo, impl.id(), null, "outgoing");
        assertTrue(
                outgoing.stream()
                        .anyMatch(
                                r ->
                                        r.kind().equals("IMPLEMENTS")
                                                && store.id().equals(r.targetId())));
        assertTrue(
                outgoing.stream()
                        .anyMatch(
                                r ->
                                        r.kind().equals("EXTENDS")
                                                && r.targetName().equals("demo.Base")
                                                && r.resolution().equals("INTERNAL")));
        assertEquals(2, analysis.methods(repo, impl.id()).size());
        assertEquals(
                2,
                analysis.methods(repo, service.id())
                        .size()); // Nested method belongs only to Nested.
        var incoming = analysis.relationships(repo, store.id(), null, "incoming");
        assertTrue(
                incoming.stream()
                        .anyMatch(
                                r ->
                                        r.kind().equals("CALL")
                                                && r.sourceId().equals(service.id())
                                                && r.evidence().contains("find(int)")));
        assertTrue(incoming.stream().allMatch(r -> r.targetId().equals(store.id())));
        assertFalse(analysis.imports(repo, service.fileId()).isEmpty());
        assertTrue(
                analysis.graph(repo, "class").edges().stream()
                        .anyMatch(
                                e ->
                                        e.source().equals(service.id())
                                                && e.target().equals(store.id())));
        assertTrue(
                analysis.graph(repo, "file").edges().stream()
                        .anyMatch(
                                e ->
                                        e.source().equals(service.fileId())
                                                && e.target().equals(store.fileId())));
        assertEquals(summary.analyzedAt(), analysis.analyze(repo, false).analyzedAt());
        assertEquals(service.id(), find(analysis.classes(repo, null), "demo.Service").id());
        assertThrows(ApiException.class, () -> analysis.methods(UUID.randomUUID(), service.id()));
        var refreshed = analysis.analyze(repo, true);
        assertEquals(summary.relationshipCount(), refreshed.relationshipCount());
        assertEquals(summary.typeCount(), analysis.classes(repo, null).size());
        assertEquals(refreshed.analyzedAt(), analysis.summary(repo).analyzedAt());
    }

    @Test
    void duplicateQualifiedNamesAndWildcardImportsDoNotCreateFalseGraphEdges() throws Exception {
        Path root = temp.resolve("ambiguous");
        source(root, "module1/p/Duplicate.java", "package p; public class Duplicate {}");
        source(root, "module2/p/Duplicate.java", "package p; public class Duplicate {}");
        source(
                root,
                "module1/q/Consumer.java",
                "package q; import p.*; class Consumer { p.Duplicate value; }");
        UUID repo = repositories.importLocal(new LocalImport("Ambiguous", root.toString())).id();
        assertEquals("PARTIAL", analysis.analyze(repo, false).status());
        assertTrue(analysis.graph(repo, "class").edges().isEmpty());
        assertTrue(
                analysis.relationships(repo, null, null, "both").stream()
                        .anyMatch(r -> r.resolution().equals("AMBIGUOUS")));
    }

    private static TypeInfo find(List<TypeInfo> types, String name) {
        return types.stream().filter(t -> t.qualifiedName().equals(name)).findFirst().orElseThrow();
    }
}
