package dev.impact.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;

public final class ChangeDtos {
    private ChangeDtos() {}
    public record CreateChange(@NotBlank @Size(max=4000) String description) {}
    public record RunImpact(@Min(0) @Max(8) Integer maxDepth) {}
    public record EntityRef(UUID id, String kind, String name, UUID fileId, String filePath,
                            UUID classId, int startLine, int endLine) {}
    public record Candidate(EntityRef entity, String matchKind, List<String> matchedTokens, String reason) {}
    public record CandidateResult(List<Candidate> candidates, boolean truncated) {}
    public record Change(UUID id, UUID repositoryId, String description, Instant createdAt, String status,
                         Instant structureAnalyzedAt, boolean stale, List<Candidate> candidates,
                         boolean candidatesTruncated, String matcherVersion) {}
    public record Evidence(String kind, UUID relationshipId, String source, String target,
                           String relationship, UUID fileId, int lineNumber, String detail) {}
    public record ImpactItem(String evidenceId, EntityRef entity, String level, int depth,
                             String reason, List<String> path, List<Evidence> evidence,
                             GitDtos.GitEvidence gitEvidence) {}
    public record ImpactResult(String status, int maxDepth, List<ImpactItem> items, List<String> warnings,
                               boolean truncated, String engineVersion, GitDtos.Status gitStatus) {}
    public record Impact(UUID id, UUID changeRequestId, Instant createdAt, Instant structureAnalyzedAt,
                         boolean stale, ImpactResult result) {}
}
