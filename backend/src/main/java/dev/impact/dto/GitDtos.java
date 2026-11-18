package dev.impact.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class GitDtos {
    private GitDtos() {}

    public record Status(String state, String message, String head, boolean truncated) {}
    public record ChangedFile(String oldPath, String newPath, String changeType,
                              Integer additions, Integer deletions) {}
    public record Commit(String hash, String author, Instant timestamp, String message,
                         List<ChangedFile> changedFiles, boolean filesTruncated) {}
    public record CommitRef(String hash, Instant timestamp, String message) {}
    public record CommitHistory(Status status, List<Commit> commits) {}
    public record FileHistory(Status status, UUID fileId, String filePath,
                              List<Commit> commits) {}
    public record CoChange(String filePath, int sharedCommitCount, double strength,
                           List<CommitRef> recentSharedCommits) {}
    public record CoChanges(Status status, UUID fileId, String filePath,
                            int targetCommitCount, List<CoChange> files) {}
    public record GitEvidence(int historicalChanges, int sharedCommitCount,
                              List<CoChange> coChangedFiles, List<CommitRef> recentCommits,
                              List<CommitRef> recentSharedCommits) {}
    public record ImpactEvidence(UUID impactAnalysisId, Status status,
                                 List<ItemEvidence> items) {}
    public record ItemEvidence(String evidenceId, String level, String filePath,
                               GitEvidence gitEvidence) {}
}
