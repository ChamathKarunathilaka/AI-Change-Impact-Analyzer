package dev.impact.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public, bounded contract for evidence-grounded AI explanations. */
public final class AIDtos {
    private AIDtos() {}

    /** Certainty describes support for a review recommendation, never probability of breakage. */
    public record AIImpact(String component, String category, String assessment,
                           String reason, List<String> evidenceReferences, String certainty) {}

    public record AIImpactReport(String summary, List<AIImpact> impacts, List<String> risks,
                                 List<String> recommendedTests, List<String> manualReviewAreas,
                                 List<String> uncertainties) {}

    /** Safe to persist and return; the evidence payload itself is intentionally omitted. */
    public record ContextMetadata(int inputChars, int selectedImpacts, int availableImpacts,
                                  int selectedCandidates, int availableCandidates, int evidenceCount,
                                  boolean truncated, boolean gitAvailable) {}

    public record AIResult(UUID id, UUID impactAnalysisId, Instant createdAt, Instant completedAt,
                           String status, String provider, String model, String failureCode,
                           String message, AIImpactReport report, ContextMetadata contextMetadata) {}
}
