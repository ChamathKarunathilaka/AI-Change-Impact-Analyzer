package dev.impact.configuration;

import jakarta.validation.constraints.*;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.util.Set;

@Validated
@ConfigurationProperties(prefix = "impact")
public record IngestionProperties(
        @NotNull Path storageRoot,
        @NotNull Path importRoot,
        @NotEmpty Set<String> ignoredDirectories,
        @Min(1) int maxFiles,
        @Min(1) long maxFileBytes,
        @Min(1) long maxTotalBytes) {}
