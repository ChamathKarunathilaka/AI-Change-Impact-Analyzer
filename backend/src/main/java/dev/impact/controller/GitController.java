package dev.impact.controller;

import dev.impact.dto.GitDtos.*;
import dev.impact.service.GitHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/git")
public class GitController {
    private final GitHistoryService history;

    public GitController(GitHistoryService history) { this.history = history; }

    @GetMapping
    public Status status(@PathVariable UUID repositoryId) { return history.status(repositoryId); }

    @GetMapping("/commits")
    public CommitHistory commits(@PathVariable UUID repositoryId,
                                 @RequestParam(required = false) Integer limit) {
        return history.commits(repositoryId, limit);
    }

    @GetMapping("/files/{fileId}/history")
    public FileHistory fileHistory(@PathVariable UUID repositoryId, @PathVariable UUID fileId,
                                   @RequestParam(required = false) Integer limit) {
        return history.fileHistory(repositoryId, fileId, limit);
    }

    @GetMapping("/files/{fileId}/cochanges")
    public CoChanges coChanges(@PathVariable UUID repositoryId, @PathVariable UUID fileId) {
        return history.coChanges(repositoryId, fileId);
    }
}
