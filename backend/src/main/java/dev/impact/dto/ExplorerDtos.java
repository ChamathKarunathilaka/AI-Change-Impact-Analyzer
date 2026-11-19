package dev.impact.dto;

import java.util.*;

public final class ExplorerDtos {
    private ExplorerDtos() {}

    public record TreeNode(
            String name, String path, String kind, UUID fileId, List<TreeNode> children) {}

    public record SourceChunk(
            UUID fileId,
            int startLine,
            int totalLines,
            List<String> lines,
            boolean hasMore,
            int nextStartLine) {}
}
