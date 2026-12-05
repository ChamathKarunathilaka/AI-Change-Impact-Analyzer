package dev.impact.configuration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Limits for the optional, evidence-only AI explanation layer. */
@Validated
@ConfigurationProperties(prefix = "impact.ai")
public record AIProperties(
        boolean enabled,
        String apiKey,
        @NotBlank @Size(max = 128) String model,
        @Min(1000) @Max(120000) long timeoutMillis,
        @Min(1000) @Max(200000) int maxInputChars,
        @Min(1) @Max(100) int maxImpacts,
        @Min(0) @Max(20) int maxCommitsPerImpact,
        @Min(128) @Max(16384) int maxOutputTokens,
        @Min(1000) @Max(100000) int maxResponseChars) {

    // Record-generated toString would expose the configured secret in logs.
    @Override
    public String toString() {
        return "AIProperties[enabled=" + enabled + ", apiKey=<redacted>, model=" + model
                + ", timeoutMillis=" + timeoutMillis + ", maxInputChars=" + maxInputChars
                + ", maxImpacts=" + maxImpacts + ", maxCommitsPerImpact=" + maxCommitsPerImpact
                + ", maxOutputTokens=" + maxOutputTokens + ", maxResponseChars=" + maxResponseChars + "]";
    }
}
