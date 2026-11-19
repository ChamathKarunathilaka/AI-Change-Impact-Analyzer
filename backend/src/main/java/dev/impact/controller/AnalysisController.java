package dev.impact.controller;

import dev.impact.dto.AnalysisDtos.*;
import dev.impact.service.AnalysisService;

import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/repositories/{repositoryId}")
public class AnalysisController {
    private final AnalysisService service;

    public AnalysisController(AnalysisService service) {
        this.service = service;
    }

    @PostMapping("/analysis")
    public Summary analyze(
            @PathVariable UUID repositoryId, @RequestParam(defaultValue = "false") boolean force) {
        return service.analyze(repositoryId, force);
    }

    @GetMapping("/analysis")
    public Summary summary(@PathVariable UUID repositoryId) {
        return service.summary(repositoryId);
    }

    @GetMapping("/classes")
    public List<TypeInfo> classes(
            @PathVariable UUID repositoryId, @RequestParam(required = false) UUID fileId) {
        return service.classes(repositoryId, fileId);
    }

    @GetMapping("/classes/{classId}/methods")
    public List<MethodInfo> methods(@PathVariable UUID repositoryId, @PathVariable UUID classId) {
        return service.methods(repositoryId, classId);
    }

    @GetMapping("/classes/{classId}/dependencies")
    public List<RelationshipInfo> dependencies(
            @PathVariable UUID repositoryId, @PathVariable UUID classId) {
        return service.relationships(repositoryId, classId, null, "outgoing");
    }

    @GetMapping("/classes/{classId}/dependents")
    public List<RelationshipInfo> dependents(
            @PathVariable UUID repositoryId, @PathVariable UUID classId) {
        return service.relationships(repositoryId, classId, null, "incoming");
    }

    @GetMapping("/relationships")
    public List<RelationshipInfo> relationships(
            @PathVariable UUID repositoryId,
            @RequestParam(required = false) UUID classId,
            @RequestParam(required = false) UUID fileId,
            @RequestParam(defaultValue = "both") String direction) {
        return service.relationships(repositoryId, classId, fileId, direction);
    }

    @GetMapping("/imports")
    public List<ImportInfo> imports(
            @PathVariable UUID repositoryId, @RequestParam(required = false) UUID fileId) {
        return service.imports(repositoryId, fileId);
    }

    @GetMapping("/graph")
    public Graph graph(
            @PathVariable UUID repositoryId, @RequestParam(defaultValue = "class") String level) {
        return service.graph(repositoryId, level);
    }
}
