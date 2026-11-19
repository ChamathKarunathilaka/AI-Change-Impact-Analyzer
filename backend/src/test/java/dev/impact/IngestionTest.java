package dev.impact;

import static org.junit.jupiter.api.Assertions.*;

import dev.impact.configuration.IngestionProperties;
import dev.impact.dto.RepositoryDtos.LocalImport;
import dev.impact.exception.ApiException;
import dev.impact.model.RepositoryProject;
import dev.impact.service.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;

import java.io.*;
import java.nio.file.*;
import java.util.Set;
import java.util.zip.*;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:ingestion",
            "spring.jpa.hibernate.ddl-auto=create-drop",
            "debug=false"
        })
class IngestionTest {
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("impact.storage-root", () -> temp.resolve("storage").toString());
        r.add("impact.import-root", () -> temp.toString());
    }

    @Autowired RepositoryService repositories;

    @Test
    void importsMetadataIgnoresGeneratedCodeAndRejectsDuplicates() throws Exception {
        Path root = Files.createDirectory(temp.resolve("sample"));
        Files.writeString(root.resolve("App.java"), "class App {\n}\n");
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/Generated.java"), "class Generated {}");
        Files.writeString(root.resolve("image.bin"), "not source");
        var project = repositories.importLocal(new LocalImport("Sample", root.toString()));
        assertEquals("READY", project.status());
        assertEquals(1, project.fileCount());
        var file = repositories.files(project.id(), "App", 0, 20).items().getFirst();
        assertEquals(project.id(), file.repositoryId());
        assertEquals("Java", file.language());
        assertEquals(2, file.lineCount());
        assertEquals("App.java", file.relativePath());
        assertEquals(
                409,
                assertThrows(
                                ApiException.class,
                                () ->
                                        repositories.importLocal(
                                                new LocalImport("Duplicate", root.toString())))
                        .status()
                        .value());
    }

    @Test
    void rejectsTraversalAndRetainsFailedRecord() throws Exception {
        long before = repositories.list(0, 20).totalElements();
        var archive =
                new MockMultipartFile(
                        "archive",
                        "bad.zip",
                        "application/zip",
                        zip("../escape.java", "class Escape {}"));
        assertThrows(ApiException.class, () -> repositories.importZip("Bad", archive));
        assertEquals(before + 1, repositories.list(0, 20).totalElements());
        assertFalse(Files.exists(temp.resolve("escape.java")));
    }

    @Test
    void supportsZipAndRejectsEmptyOrInvalidSources() throws Exception {
        var archive =
                new MockMultipartFile(
                        "archive",
                        "source.zip",
                        "application/zip",
                        zip("src/Zip.java", "class Zip {}"));
        assertEquals(1, repositories.importZip("ZIP", archive).fileCount());
        assertThrows(
                ApiException.class,
                () ->
                        repositories.importLocal(
                                new LocalImport("Missing", temp.resolve("missing").toString())));
        Path empty = Files.createDirectory(temp.resolve("empty"));
        assertThrows(
                ApiException.class,
                () -> repositories.importLocal(new LocalImport("Empty", empty.toString())));
        assertThrows(
                ApiException.class,
                () ->
                        repositories.importLocal(
                                new LocalImport("Outside", temp.getParent().toString())));
    }

    @Test
    void boundsArchiveExpansionEvenInIgnoredDirectories() throws Exception {
        var config =
                new IngestionProperties(
                        temp.resolve("limited"), temp, Set.of("target"), 10, 32, 64);
        var storage = new SnapshotStorage(config, new SourcePolicy(config));
        assertThrows(
                ApiException.class,
                () ->
                        storage.extractZip(
                                new RepositoryProject(),
                                new ByteArrayInputStream(
                                        zip("target/huge.bin", "x".repeat(1000)))));
    }

    static byte[] zip(String path, String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(path));
            zip.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
}
