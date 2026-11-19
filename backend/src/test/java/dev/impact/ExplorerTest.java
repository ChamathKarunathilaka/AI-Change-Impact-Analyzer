package dev.impact;

import static org.junit.jupiter.api.Assertions.*;

import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.exception.ApiException;
import dev.impact.service.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

import java.nio.file.*;
import java.util.UUID;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:explorer",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "debug=false"
        })
class ExplorerTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("impact.storage-root", () -> temp.resolve("storage").toString());
        r.add("impact.import-root", () -> temp.toString());
    }

    @Autowired RepositoryService repositories;
    @Autowired ExplorerService explorer;

    @Test
    void navigatesSearchesAndPagesImmutableSource() throws Exception {
        Path root = Files.createDirectories(temp.resolve("code/src"));
        Files.writeString(root.resolve("Sample.java"), "class Sample {\n  void run() {}\n}\n");
        var project =
                repositories.importLocal(new LocalImport("Code", root.getParent().toString()));
        var file = repositories.files(project.id(), "sample", 0, 20).items().getFirst();
        assertEquals(project.id(), file.repositoryId());
        assertEquals("directory", explorer.tree(project.id(), "").getFirst().kind());
        assertEquals(file.id(), explorer.tree(project.id(), "src").getFirst().fileId());
        Files.writeString(root.resolve("Sample.java"), "CHANGED");
        var first = explorer.content(project.id(), file.id(), 1, 2);
        assertEquals("class Sample {", first.lines().getFirst());
        assertTrue(first.hasMore());
        assertEquals(3, first.nextStartLine());
        assertFalse(explorer.content(project.id(), file.id(), 3, 2).hasMore());
        assertThrows(ApiException.class, () -> explorer.content(project.id(), file.id(), 4, 2));
        assertThrows(ApiException.class, () -> explorer.content(project.id(), file.id(), 1, 501));
        assertThrows(
                ApiException.class, () -> explorer.content(UUID.randomUUID(), file.id(), 1, 2));
        assertThrows(ApiException.class, () -> explorer.tree(project.id(), "../"));
        assertEquals(0, repositories.files(project.id(), "%", 0, 20).totalElements());
    }
}
