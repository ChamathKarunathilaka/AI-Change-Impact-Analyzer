package dev.impact.controller;

import dev.impact.dto.RepositoryDtos.*;
import dev.impact.service.RepositoryService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/repositories")
public class RepositoryController {
    private final RepositoryService service;

    public RepositoryController(RepositoryService service) {
        this.service = service;
    }

    @PostMapping("/local")
    @ResponseStatus(HttpStatus.CREATED)
    public Project local(@Valid @RequestBody LocalImport request) {
        return service.importLocal(request);
    }

    @PostMapping(value = "/upload", consumes = "multipart/form-data")
    @ResponseStatus(HttpStatus.CREATED)
    public Project upload(@RequestParam String name, @RequestParam MultipartFile archive) {
        return service.importZip(name, archive);
    }

    @GetMapping
    public PageResult<Project> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.list(page, size);
    }

    @GetMapping("/{id}")
    public Project details(@PathVariable UUID id) {
        return Project.from(service.require(id));
    }

    @GetMapping("/{id}/files")
    public PageResult<FileInfo> files(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return service.files(id, query, page, size);
    }
}
