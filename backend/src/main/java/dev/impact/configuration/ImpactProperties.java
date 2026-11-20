package dev.impact.configuration;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
@Validated
@ConfigurationProperties(prefix="impact.traversal")
public record ImpactProperties(@Min(0) @Max(8) int maxDepth, @Min(10) @Max(2000) int maxResults) {}
