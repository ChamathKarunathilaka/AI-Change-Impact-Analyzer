package dev.impact.controller;

import dev.impact.dto.ExplorerDtos.*;
import dev.impact.dto.RepositoryDtos.FileInfo;
import dev.impact.service.ExplorerService;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/repositories/{repositoryId}")
public class ExplorerController {
    private final ExplorerService service;

    public ExplorerController(ExplorerService service) {
        this.service = service;
    }

    @GetMapping("/tree")
    public List<TreeNode> tree(
            @PathVariable UUID repositoryId, @RequestParam(defaultValue = "") String path) {
        return service.tree(repositoryId, path);
    }

    @GetMapping("/files/{fileId}")
    public FileInfo metadata(@PathVariable UUID repositoryId, @PathVariable UUID fileId) {
        return FileInfo.from(service.require(repositoryId, fileId));
    }

    @GetMapping("/files/{fileId}/content")
    public SourceChunk content(
            @PathVariable UUID repositoryId,
            @PathVariable UUID fileId,
            @RequestParam(defaultValue = "1") int startLine,
            @RequestParam(defaultValue = "200") int limit) {
        return service.content(repositoryId, fileId, startLine, limit);
    }
}
