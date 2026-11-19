package dev.impact.dto;

import dev.impact.model.*;

import java.time.Instant;
import java.util.*;

public final class AnalysisDtos {
    private AnalysisDtos() {}

    public record Summary(
            UUID repositoryId,
            String status,
            Instant analyzedAt,
            String analyzerVersion,
            int javaFiles,
            int parsedFiles,
            int typeCount,
            int methodCount,
            int relationshipCount,
            int unresolvedCount,
            List<String> warnings) {}

    public record TypeInfo(
            UUID id,
            UUID fileId,
            String qualifiedName,
            String name,
            String kind,
            int startLine,
            int endLine) {
        public static TypeInfo from(CodeType t) {
            return new TypeInfo(
                    t.id, t.file.getId(), t.qualifiedName, t.name, t.kind, t.startLine, t.endLine);
        }
    }

    public record MethodInfo(
            UUID id,
            UUID classId,
            String name,
            String signature,
            String returnType,
            boolean constructor,
            int startLine,
            int endLine) {
        public static MethodInfo from(CodeMethod m) {
            return new MethodInfo(
                    m.id,
                    m.owner.getId(),
                    m.name,
                    m.signature,
                    m.returnType,
                    m.constructor,
                    m.startLine,
                    m.endLine);
        }
    }

    public record RelationshipInfo(
            UUID id,
            UUID sourceId,
            UUID targetId,
            UUID sourceFileId,
            UUID targetFileId,
            String sourceName,
            String targetName,
            String kind,
            String resolution,
            int lineNumber,
            String evidence) {
        public static RelationshipInfo from(CodeRelationship r) {
            return new RelationshipInfo(
                    r.id,
                    r.source.getId(),
                    r.target == null ? null : r.target.getId(),
                    r.source.getFile().getId(),
                    r.target == null ? null : r.target.getFile().getId(),
                    r.source.getQualifiedName(),
                    r.targetName,
                    r.kind,
                    r.resolution,
                    r.lineNumber,
                    r.evidence);
        }
    }

    public record ImportInfo(
            UUID fileId, String name, boolean staticImport, boolean wildcard, int lineNumber) {
        public static ImportInfo from(CodeImport i) {
            return new ImportInfo(i.file.getId(), i.name, i.staticImport, i.wildcard, i.lineNumber);
        }
    }

    public record GraphNode(UUID id, String label, String kind, UUID fileId) {}

    public record GraphEdge(UUID source, UUID target, List<String> kinds, int occurrences) {}

    public record Graph(String level, List<GraphNode> nodes, List<GraphEdge> edges) {}
}
