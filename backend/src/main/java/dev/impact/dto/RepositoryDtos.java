package dev.impact.dto;

import dev.impact.model.*;

import jakarta.validation.constraints.*;

import org.springframework.data.domain.Page;

import java.time.Instant;
import java.util.*;

public final class RepositoryDtos {
    private RepositoryDtos() {}

    public record LocalImport(
            @NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 2048) String path) {}

    public record Project(
            UUID id,
            String name,
            String source,
            Instant importedAt,
            String status,
            int fileCount,
            int skippedFiles,
            String message) {
        public static Project from(RepositoryProject p) {
            return new Project(
                    p.id,
                    p.name,
                    p.source,
                    p.importedAt,
                    p.status,
                    p.fileCount,
                    p.skippedFiles,
                    p.message);
        }
    }

    public record FileInfo(
            UUID id,
            UUID repositoryId,
            String relativePath,
            String fileName,
            String extension,
            String language,
            String parentDirectory,
            long sizeBytes,
            int lineCount) {
        public static FileInfo from(CodeFile f) {
            return new FileInfo(
                    f.id,
                    f.repository.getId(),
                    f.relativePath,
                    f.fileName,
                    f.extension,
                    f.language,
                    f.parentDirectory,
                    f.sizeBytes,
                    f.lineCount);
        }
    }

    public record PageResult<T>(
            List<T> items, int page, int size, long totalElements, int totalPages) {
        public static <T> PageResult<T> from(Page<T> p) {
            return new PageResult<>(
                    p.getContent(),
                    p.getNumber(),
                    p.getSize(),
                    p.getTotalElements(),
                    p.getTotalPages());
        }
    }
}
