package dev.impact.service;

import dev.impact.dto.RepositoryDtos.*;
import dev.impact.exception.ApiException;
import dev.impact.model.RepositoryProject;
import dev.impact.repository.*;

import org.slf4j.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.file.Path;
import java.util.UUID;

@Service
public class RepositoryService {
    private static final Logger log = LoggerFactory.getLogger(RepositoryService.class);
    private final ProjectRepository projects;
    private final CodeFileRepository files;
    private final SnapshotStorage storage;
    private final ImportPersistence persistence;
    private final GitHistoryService gitHistory;

    public RepositoryService(
            ProjectRepository projects,
            CodeFileRepository files,
            SnapshotStorage storage,
            ImportPersistence persistence,
            GitHistoryService gitHistory) {
        this.projects = projects;
        this.files = files;
        this.storage = storage;
        this.persistence = persistence;
        this.gitHistory = gitHistory;
    }

    public RepositoryProject require(UUID id) {
        return projects.findById(id)
                .orElseThrow(() -> ApiException.notFound("Repository not found."));
    }

    public PageResult<Project> list(int page, int size) {
        return PageResult.from(
                projects.findAll(
                                page(page, size, "importedAt")
                                        .withSort(Sort.by("importedAt").descending()))
                        .map(Project::from));
    }

    public PageResult<FileInfo> files(UUID id, String query, int page, int size) {
        require(id);
        if (query.length() > 200) throw ApiException.badRequest("Search query is too long.");
        String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return PageResult.from(
                files.search(id, escaped, page(page, size, "relativePath")).map(FileInfo::from));
    }

    public static PageRequest page(int page, int size, String sort) {
        if (page < 0 || size < 1 || size > 200)
            throw ApiException.badRequest("Page must be nonnegative and size between 1 and 200.");
        return PageRequest.of(page, size, Sort.by(sort));
    }

    public Project importLocal(LocalImport request) {
        Path source;
        try {
            source = storage.localSource(request.path());
        } catch (IOException e) {
            throw ApiException.badRequest("Local directory does not exist or cannot be read.");
        }
        return ingest(request.name(), source.toString(), gitHistory.captureHead(source),
                p -> storage.copyLocal(p, source));
    }

    public Project importZip(String name, MultipartFile archive) {
        if (archive.isEmpty()
                || archive.getOriginalFilename() == null
                || !archive.getOriginalFilename().toLowerCase().endsWith(".zip"))
            throw ApiException.badRequest("Upload a nonempty .zip archive.");
        String filename = archive.getOriginalFilename().replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1);
        if (filename.length() > 255) throw ApiException.badRequest("Archive filename is too long.");
        return ingest(
                name, "zip:" + filename, null,
                p -> storage.extractZip(p, archive.getInputStream()));
    }

    @FunctionalInterface
    private interface Importer {
        SnapshotStorage.Snapshot run(RepositoryProject p) throws IOException;
    }

    private Project ingest(String name, String source, String gitHead, Importer importer) {
        if (name == null || name.isBlank() || name.length() > 120)
            throw ApiException.badRequest("Repository name must contain 1 to 120 characters.");
        RepositoryProject p = new RepositoryProject();
        p.name = name.trim();
        p.source = source;
        p.gitHead = gitHead;
        projects.saveAndFlush(p);
        try {
            var snapshot = importer.run(p);
            if (projects.existsByFingerprint(snapshot.fingerprint()))
                throw new ApiException(
                        HttpStatus.CONFLICT, "This source snapshot has already been imported.");
            Project result = Project.from(persistence.complete(p, snapshot));
            log.info("Imported repository {} with {} source files", p.id, p.fileCount);
            return result;
        } catch (Exception e) {
            storage.discard(p.id);
            p.status = "FAILED";
            p.fingerprint = null;
            p.fileCount = 0;
            p.message =
                    e instanceof ApiException
                            ? e.getMessage()
                            : "Import failed. Check the archive or filesystem permissions.";
            projects.save(p);
            if (e instanceof ApiException api) throw api;
            if (e instanceof DataIntegrityViolationException)
                throw new ApiException(
                        HttpStatus.CONFLICT, "A matching snapshot was imported concurrently.");
            log.warn("Import failed for repository {}", p.id, e);
            throw ApiException.badRequest(p.message);
        }
    }
}
