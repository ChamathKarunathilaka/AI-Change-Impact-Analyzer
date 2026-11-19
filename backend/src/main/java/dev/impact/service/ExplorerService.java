package dev.impact.service;

import dev.impact.dto.ExplorerDtos.*;
import dev.impact.exception.ApiException;
import dev.impact.model.CodeFile;
import dev.impact.repository.CodeFileRepository;

import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

@Service
public class ExplorerService {
    private final CodeFileRepository files;
    private final RepositoryService projects;
    private final SnapshotStorage storage;

    public ExplorerService(
            CodeFileRepository files, RepositoryService projects, SnapshotStorage storage) {
        this.files = files;
        this.projects = projects;
        this.storage = storage;
    }

    public CodeFile require(UUID repo, UUID file) {
        return files.findByIdAndRepositoryId(file, repo)
                .orElseThrow(() -> ApiException.notFound("File not found in this repository."));
    }

    public List<TreeNode> tree(UUID repo, String directory) {
        projects.require(repo);
        String path = directory.replace('\\', '/');
        if (path.startsWith("/")
                || path.contains(":")
                || Arrays.asList(path.split("/")).contains(".."))
            throw ApiException.badRequest("Invalid directory path.");
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        MutableNode root = new MutableNode("", "", null);
        for (CodeFile f : files.findByRepositoryIdOrderByRelativePath(repo)) {
            MutableNode current = root;
            StringBuilder full = new StringBuilder();
            String[] parts = f.relativePath.split("/");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) full.append('/');
                full.append(parts[i]);
                String prefix = full.toString();
                UUID fileId = i == parts.length - 1 ? f.id : null;
                current =
                        current.children.computeIfAbsent(
                                parts[i], name -> new MutableNode(name, prefix, fileId));
            }
        }
        MutableNode selected = root;
        if (!path.isEmpty())
            for (String part : path.split("/")) {
                selected = selected.children.get(part);
                if (selected == null || selected.fileId != null)
                    throw ApiException.notFound("Directory not found.");
            }
        return selected.sortedChildren();
    }

    private static final class MutableNode {
        final String name, path;
        final UUID fileId;
        final Map<String, MutableNode> children = new TreeMap<>();

        MutableNode(String name, String path, UUID fileId) {
            this.name = name;
            this.path = path;
            this.fileId = fileId;
        }

        List<TreeNode> sortedChildren() {
            return children.values().stream()
                    .sorted(
                            Comparator.comparing((MutableNode n) -> n.fileId != null)
                                    .thenComparing(n -> n.name))
                    .map(
                            n ->
                                    new TreeNode(
                                            n.name,
                                            n.path,
                                            n.fileId == null ? "directory" : "file",
                                            n.fileId,
                                            n.sortedChildren()))
                    .toList();
        }
    }

    public SourceChunk content(UUID repo, UUID file, int startLine, int limit) {
        if (startLine < 1 || limit < 1 || limit > 500)
            throw ApiException.badRequest(
                    "startLine must be positive; limit must be between 1 and 500.");
        CodeFile metadata = require(repo, file);
        if (startLine > Math.max(1, metadata.lineCount))
            throw ApiException.badRequest("startLine exceeds the file length.");
        List<String> lines = new ArrayList<>();
        // The import cap also bounds a single unusually long source line.
        try (var reader =
                Files.newBufferedReader(
                        storage.file(repo, metadata.relativePath), StandardCharsets.UTF_8)) {
            for (int i = 1; i < startLine; i++) if (reader.readLine() == null) break;
            String line;
            int characters = 0;
            while (lines.size() < limit && (line = reader.readLine()) != null) {
                if (!lines.isEmpty() && characters + line.length() > 262144) break;
                lines.add(line);
                characters += line.length();
            }
        } catch (IOException e) {
            throw new ApiException(
                    org.springframework.http.HttpStatus.GONE,
                    "Source snapshot is unavailable. Import the repository again.");
        }
        int next = startLine + lines.size();
        return new SourceChunk(
                file, startLine, metadata.lineCount, lines, next <= metadata.lineCount, next);
    }
}
