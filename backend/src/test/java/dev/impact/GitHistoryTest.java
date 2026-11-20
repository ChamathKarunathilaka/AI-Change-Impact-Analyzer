package dev.impact;

import dev.impact.dto.GitDtos.*;
import dev.impact.dto.ChangeDtos.ImpactResult;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.service.AnalysisService;
import dev.impact.service.CandidateMatcher;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ChangeStructure;
import dev.impact.service.GitHistoryService;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.ImpactEngine;
import dev.impact.service.JsonSnapshots;
import dev.impact.service.RepositoryService;
import org.eclipse.jgit.api.Git;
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
import java.nio.file.StandardCopyOption;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:git-history",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "impact.git.max-commits=20",
        "impact.git.max-files-per-commit=20",
        "impact.git.max-cochange-files=10",
        "impact.git.max-recent-commits=3",
        "impact.git.timeout-millis=10000"
})
@AutoConfigureMockMvc
class GitHistoryTest {
    @TempDir static Path temp;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("impact.import-root", () -> temp.toString());
        registry.add("impact.storage-root", () -> temp.resolve("snapshots").toString());
    }

    @Autowired RepositoryService repositories;
    @Autowired GitHistoryService gitHistory;
    @Autowired AnalysisService analysis;
    @Autowired ChangeRequestService changes;
    @Autowired ImpactAnalysisService impacts;
    @Autowired ChangeStructure structure;
    @Autowired CandidateMatcher matcher;
    @Autowired ImpactEngine engine;
    @Autowired MockMvc mvc;
    @Autowired JsonSnapshots json;

    @Test
    void readsImpactSnapshotsCreatedBeforeGitEvidenceWasAdded() {
        ImpactResult legacy = json.read("{\"status\":\"SUCCESS\",\"maxDepth\":3,\"items\":[],"
                + "\"warnings\":[],\"truncated\":false,\"engineVersion\":\"graph-impact-v1\"}",
                ImpactResult.class);
        assertEquals("SUCCESS", legacy.status());
        assertNull(legacy.gitStatus());
    }

    @Test
    void readsCommitsFileHistoryAndCoChangesFromIsolatedGitRepository() throws Exception {
        Path root = Files.createDirectory(temp.resolve("git-sample"));
        try (Git git = Git.init().setDirectory(root.toFile()).call()) {
            write(root, "demo/A.java", "package demo; class A {}\n");
            write(root, "demo/B.java", "package demo; class B {}\n");
            commit(git, "Add A and B");
            write(root, "demo/A.java", "package demo; class A { int value; }\n");
            write(root, "demo/B.java", "package demo; class B { int value; }\n");
            write(root, "demo/C.java", "package demo; class C {}\n");
            commit(git, "Change A and B with C");
            write(root, "demo/A.java", "package demo; class A { int value; void run() {} }\n");
            commit(git, "Change A alone");

            UUID repo = repositories.importLocal(new LocalImport("Git sample", root.toString())).id();
            UUID a = fileId(repo, "demo/A.java");
            assertEquals("AVAILABLE", gitHistory.status(repo).state());
            CommitHistory commits = gitHistory.commits(repo, 1);
            assertEquals(1, commits.commits().size());
            assertEquals("Change A alone", commits.commits().getFirst().message().trim());
            assertFalse(commits.commits().getFirst().author().isBlank());
            assertNotNull(commits.commits().getFirst().timestamp());
            assertEquals(40, commits.commits().getFirst().hash().length());
            assertEquals("MODIFY", commits.commits().getFirst().changedFiles().getFirst().changeType());

            FileHistory history = gitHistory.fileHistory(repo, a, null);
            assertEquals(3, history.commits().size());
            assertEquals(2, gitHistory.fileHistory(repo, fileId(repo, "demo/B.java"), null).commits().size());
            CoChanges co = gitHistory.coChanges(repo, a);
            assertEquals(3, co.targetCommitCount());
            assertEquals(2, shared(co, "demo/B.java"));
            assertEquals(1, shared(co, "demo/C.java"));
            assertEquals(0.667, co.files().stream().filter(f -> f.filePath().equals("demo/B.java"))
                    .findFirst().orElseThrow().strength());
            assertEquals(2, co.files().stream().filter(f -> f.filePath().equals("demo/B.java"))
                    .findFirst().orElseThrow().recentSharedCommits().size());
            assertThrows(dev.impact.exception.ApiException.class,
                    () -> gitHistory.fileHistory(repo, UUID.randomUUID(), null));
            mvc.perform(get("/api/repositories/{repo}/git/files/{file}/cochanges", repo, a))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.targetCommitCount").value(3));
            mvc.perform(get("/api/repositories/{repo}/git", repo))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("AVAILABLE"));
            mvc.perform(get("/api/repositories/{repo}/git/files/{file}/history", repo, a))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.commits.length()").value(3));
            mvc.perform(get("/api/repositories/{repo}/git/commits?limit=21", repo))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void attachesHistoryWithoutChangingDeterministicImpactCategories() throws Exception {
        Path root = Files.createDirectory(temp.resolve("git-impact"));
        try (Git git = Git.init().setDirectory(root.toFile()).call()) {
            write(root, "demo/OrderService.java", "package demo; public class OrderService {}\n");
            write(root, "demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; }\n");
            commit(git, "Add service and controller");
            write(root, "demo/OrderService.java", "package demo; public class OrderService { void run() {} }\n");
            write(root, "demo/OrderController.java",
                    "package demo; public class OrderController { OrderService service; void run() {} }\n");
            commit(git, "Update service and controller");
            UUID repo = repositories.importLocal(new LocalImport("Impact history", root.toString())).id();
            analysis.analyze(repo, false);
            var change = changes.create(repo, "Modify OrderService");
            var candidates = matcher.match(change.description(), structure.load(repo).entities());
            var deterministic = engine.analyze(structure.load(repo), candidates, 3, 500);
            var actual = impacts.run(repo, change.id(), null);
            assertEquals(deterministic.items().stream().map(i -> i.level() + ":" + i.entity().name()).toList(),
                    actual.result().items().stream().map(i -> i.level() + ":" + i.entity().name()).toList());
            assertEquals("AVAILABLE", actual.result().gitStatus().state());
            var controller = actual.result().items().stream()
                    .filter(i -> i.entity().name().equals("demo.OrderController")).findFirst().orElseThrow();
            assertEquals("INDIRECT", controller.level());
            assertEquals(2, controller.gitEvidence().sharedCommitCount());
            assertFalse(controller.evidence().isEmpty());
            assertEquals(2, impacts.gitEvidence(repo, change.id()).items().stream()
                    .filter(i -> i.filePath().equals("demo/OrderController.java") && i.level().equals("INDIRECT"))
                    .findFirst().orElseThrow().gitEvidence().sharedCommitCount());
            mvc.perform(get("/api/repositories/{repo}/changes/{change}/impact/git", repo, change.id()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status.state").value("AVAILABLE"));
        }
    }

    @Test
    void missingAndEmptyGitNeverBlockExistingImpactWorkflow() throws Exception {
        Path plain = Files.createDirectory(temp.resolve("plain"));
        write(plain, "demo/OrderService.java", "package demo; public class OrderService {}\n");
        UUID repo = repositories.importLocal(new LocalImport("Plain", plain.toString())).id();
        assertEquals("UNAVAILABLE", gitHistory.status(repo).state());
        analysis.analyze(repo, false);
        var change = changes.create(repo, "Modify OrderService");
        var result = impacts.run(repo, change.id(), null);
        assertEquals("SUCCESS", result.result().status());
        assertEquals("UNAVAILABLE", result.result().gitStatus().state());
        assertTrue(result.result().items().stream().allMatch(i -> i.gitEvidence() == null));

        Path empty = Files.createDirectory(temp.resolve("empty-git"));
        try (Git ignored = Git.init().setDirectory(empty.toFile()).call()) {
            write(empty, "demo/Empty.java", "package demo; class Empty {}\n");
            UUID emptyRepo = repositories.importLocal(new LocalImport("Empty Git", empty.toString())).id();
            assertEquals("EMPTY", gitHistory.status(emptyRepo).state());
            assertTrue(gitHistory.commits(emptyRepo, null).commits().isEmpty());
        }
    }

    @Test
    void followsRenamesReportsDeletesAndAnchorsHistoryToImportedHead() throws Exception {
        Path root = Files.createDirectory(temp.resolve("renamed-git"));
        try (Git git = Git.init().setDirectory(root.toFile()).call()) {
            write(root, "demo/Old.java", "package demo; class Old {}\n");
            write(root, "demo/Deleted.java", "package demo; class Deleted {}\n");
            commit(git, "Original names");
            Files.move(root.resolve("demo/Old.java"), root.resolve("demo/New.java"),
                    StandardCopyOption.REPLACE_EXISTING);
            git.rm().addFilepattern("demo/Old.java").call();
            Files.delete(root.resolve("demo/Deleted.java"));
            git.rm().addFilepattern("demo/Deleted.java").call();
            commit(git, "Rename and delete");

            UUID repo = repositories.importLocal(new LocalImport("Renamed", root.toString())).id();
            UUID file = fileId(repo, "demo/New.java");
            assertEquals(2, gitHistory.fileHistory(repo, file, null).commits().size());
            assertTrue(gitHistory.commits(repo, null).commits().stream()
                    .flatMap(c -> c.changedFiles().stream())
                    .anyMatch(f -> f.changeType().equals("RENAME")
                            && f.oldPath().equals("demo/Old.java")
                            && f.newPath().equals("demo/New.java")));
            assertTrue(gitHistory.commits(repo, null).commits().stream()
                    .flatMap(c -> c.changedFiles().stream())
                    .anyMatch(f -> f.changeType().equals("DELETE")
                            && f.oldPath().equals("demo/Deleted.java") && f.newPath() == null));
            assertTrue(gitHistory.coChanges(repo, file).files().stream()
                    .noneMatch(f -> f.filePath().equals("demo/Old.java")));

            write(root, "demo/New.java", "package demo; class New { int later; }\n");
            commit(git, "Later source change");
            assertEquals(2, gitHistory.commits(repo, null).commits().size());
            assertTrue(gitHistory.status(repo).message().contains("moved"));
        }
    }

    @Test
    void invalidGitMetadataIsOptional() throws Exception {
        Path root = Files.createDirectory(temp.resolve("invalid-git"));
        Files.createDirectory(root.resolve(".git"));
        write(root, "demo/OrderService.java", "package demo; public class OrderService { int invalidGitFixture; }\n");
        UUID repo = repositories.importLocal(new LocalImport("Invalid Git", root.toString())).id();
        assertEquals("ERROR", gitHistory.status(repo).state());
        analysis.analyze(repo, false);
        var change = changes.create(repo, "Modify OrderService");
        var result = impacts.run(repo, change.id(), null);
        assertEquals("SUCCESS", result.result().status());
        assertEquals("ERROR", result.result().gitStatus().state());
    }

    @Test
    void capsLargeCommitsBeforeBuildingTheirDiffList() throws Exception {
        Path root = Files.createDirectory(temp.resolve("large-commit"));
        try (Git git = Git.init().setDirectory(root.toFile()).call()) {
            for (int i = 0; i < 21; i++)
                write(root, "demo/Bounded" + i + ".java", "package demo; class Bounded" + i + " {}\n");
            commit(git, "A commit above the configured file cap");
            UUID repo = repositories.importLocal(new LocalImport("Large commit", root.toString())).id();
            var commits = gitHistory.commits(repo, null);
            assertTrue(commits.status().truncated());
            assertTrue(commits.commits().getFirst().filesTruncated());
            assertTrue(commits.commits().getFirst().changedFiles().isEmpty());
        }
    }

    @Test
    void capsHistoryAtConfiguredCommitCountAndValidatesRequestedLimits() throws Exception {
        Path root = Files.createDirectory(temp.resolve("commit-cap"));
        try (Git git = Git.init().setDirectory(root.toFile()).call()) {
            write(root, "demo/Bounded.java", "package demo; class Bounded { int value = 0; }\n");
            commit(git, "Initial");
            for (int i = 1; i <= 20; i++) {
                write(root, "demo/Bounded.java",
                        "package demo; class Bounded { int value = " + i + "; }\n");
                commit(git, "Change " + i);
            }
            UUID repo = repositories.importLocal(new LocalImport("Commit cap", root.toString())).id();
            UUID file = fileId(repo, "demo/Bounded.java");

            CommitHistory commits = gitHistory.commits(repo, null);
            assertTrue(commits.status().truncated());
            assertEquals(20, commits.commits().size());
            assertEquals("Change 20", commits.commits().getFirst().message().trim());
            assertEquals("Change 1", commits.commits().getLast().message().trim());
            assertEquals(20, gitHistory.fileHistory(repo, file, null).commits().size());
            assertEquals(1, gitHistory.commits(repo, 1).commits().size());
            assertThrows(dev.impact.exception.ApiException.class,
                    () -> gitHistory.fileHistory(repo, file, 0));
        }
    }

    private UUID fileId(UUID repo, String path) {
        return repositories.files(repo, "", 0, 100).items().stream()
                .filter(f -> f.relativePath().equals(path)).findFirst().orElseThrow().id();
    }
    private static int shared(CoChanges co, String path) {
        return co.files().stream().filter(f -> f.filePath().equals(path))
                .findFirst().orElseThrow().sharedCommitCount();
    }
    private static void write(Path root, String relative, String text) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
    private static void commit(Git git, String message) throws Exception {
        git.add().addFilepattern(".").call();
        git.commit().setMessage(message).setAuthor("Test", "test@example.com")
                .setCommitter("Test", "test@example.com").call();
    }
}
