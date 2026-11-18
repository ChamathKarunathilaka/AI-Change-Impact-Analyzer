package dev.impact.configuration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "impact.git")
public record GitHistoryProperties(
        @Min(1) @Max(1000) int maxCommits,
        @Min(1) @Max(1000) int maxFilesPerCommit,
        @Min(1) @Max(200) int maxCochangeFiles,
        @Min(1) @Max(20) int maxRecentCommits,
        @Min(100) @Max(60000) long timeoutMillis) {}
