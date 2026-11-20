package dev.impact.controller;

import dev.impact.dto.AIDtos.AIResult;
import dev.impact.service.ai.AIReasoningService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/changes/{changeId}/impact/ai")
public class AIReasoningController {
    private final AIReasoningService service;

    public AIReasoningController(AIReasoningService service) { this.service = service; }

    @PostMapping
    public AIResult run(@PathVariable UUID repositoryId, @PathVariable UUID changeId) {
        return service.run(repositoryId, changeId);
    }

    @GetMapping
    public AIResult get(@PathVariable UUID repositoryId, @PathVariable UUID changeId) {
        return service.get(repositoryId, changeId);
    }
}
