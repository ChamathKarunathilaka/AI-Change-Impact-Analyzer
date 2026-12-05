package dev.impact.service.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.impact.configuration.AIProperties;
import dev.impact.dto.AIDtos.ContextMetadata;
import dev.impact.dto.ChangeDtos;
import dev.impact.dto.GitDtos;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Builds a deterministic, bounded description of the saved analysis, without source code. */
@Component
public class AIContextBuilder {
    private static final int PROMPT_HEADROOM = 4_000;
    private static final int MAX_RELATIONSHIPS_PER_IMPACT = 8;
    private static final int MAX_COCHANGES_PER_IMPACT = 4;
    private final AIProperties config;
    private final ObjectMapper mapper;

    public AIContextBuilder(AIProperties config, ObjectMapper mapper) {
        this.config = config;
        this.mapper = mapper;
    }

    public record Context(String payload, Set<String> evidenceIds,
                          Map<String, Set<String>> evidenceByTarget, ContextMetadata metadata) {
        public Context {
            evidenceIds = Collections.unmodifiableSet(new LinkedHashSet<>(evidenceIds));
            Map<String, Set<String>> copy = new LinkedHashMap<>();
            evidenceByTarget.forEach((key, value) -> copy.put(key,
                    Collections.unmodifiableSet(new LinkedHashSet<>(value))));
            evidenceByTarget = Collections.unmodifiableMap(copy);
        }
    }

    public static String targetKey(String component, String category) {
        return component + "\u0000" + category;
    }

    public Context build(ChangeDtos.Change change, ChangeDtos.Impact impact) {
        if (change == null || impact == null || impact.result() == null)
            throw new AIValidationException("INVALID_CONTEXT", "A saved change request and impact analysis are required.");
        int budget = config.maxInputChars() - PROMPT_HEADROOM;
        if (budget < 500)
            throw new AIValidationException("INPUT_TOO_LARGE", "AI input limit is too small for the grounding instructions.");

        ObjectNode root = mapper.createObjectNode();
        ObjectNode request = root.putObject("changeRequest");
        request.put("description", clip(change.description(), Math.min(1_000, Math.max(120, budget / 5))));
        ArrayNode candidatesNode = request.putArray("candidates");
        ChangeDtos.ImpactResult result = impact.result();
        root.put("impactStatus", clip(result.status(), 40));
        root.put("impactEngineVersion", clip(result.engineVersion(), 80));
        root.put("structureStale", impact.stale());
        root.put("impactTruncated", result.truncated());
        ObjectNode gitStatus = root.putObject("gitStatus");
        GitDtos.Status git = result.gitStatus();
        gitStatus.put("state", git == null ? "UNAVAILABLE" : clip(git.state(), 30));
        gitStatus.put("truncated", git != null && git.truncated());
        ArrayNode warnings = root.putArray("warnings");
        if (result.warnings() != null) result.warnings().stream().limit(3)
                .forEach(w -> warnings.add(clip(w, 180)));
        ArrayNode impactNodes = root.putArray("impacts");
        ArrayNode evidenceNodes = root.putArray("evidence");
        if (size(root) > budget)
            throw new AIValidationException("INPUT_TOO_LARGE", "The change request exceeds the configured AI input limit.");

        List<ChangeDtos.Candidate> allCandidates = change.candidates() == null ? List.of() : change.candidates();
        int selectedCandidates = 0;
        boolean truncated = result.truncated() || change.candidatesTruncated() || git != null && git.truncated();
        List<ChangeDtos.ImpactItem> allImpacts = result.items() == null ? List.of() : result.items();
        Map<UUID, String> paths = new LinkedHashMap<>();
        allImpacts.stream().filter(i -> i != null && i.entity() != null)
                .forEach(i -> paths.putIfAbsent(i.entity().fileId(), i.entity().filePath()));
        Map<String, String> idByKey = new LinkedHashMap<>();
        Map<String, Set<String>> evidenceByTarget = new LinkedHashMap<>();
        Set<UUID> seenImpacts = new LinkedHashSet<>();
        int selectedImpacts = 0;
        for (ChangeDtos.ImpactItem item : allImpacts) {
            if (selectedImpacts >= config.maxImpacts()) { truncated = true; break; }
            if (item == null || item.entity() == null || !seenImpacts.add(item.entity().id())) continue;
            int oldEvidenceCount = evidenceNodes.size();
            List<String> addedKeys = new ArrayList<>();
            LinkedHashSet<String> itemReferences = new LinkedHashSet<>();
            List<EvidenceSpec> specs = evidenceFor(item, paths);
            for (EvidenceSpec spec : specs) {
                String id = idByKey.get(spec.key());
                if (id == null) {
                    id = "E" + (idByKey.size() + 1);
                    idByKey.put(spec.key(), id);
                    addedKeys.add(spec.key());
                    spec.value().put("id", id);
                    evidenceNodes.add(spec.value());
                }
                itemReferences.add(id);
            }
            ObjectNode node = impactNodes.addObject();
            String component = clip(item.entity().name(), 240);
            String category = clip(item.level(), 30);
            node.put("component", component);
            node.put("category", category);
            node.put("entityKind", clip(item.entity().kind(), 40));
            node.put("filePath", clip(item.entity().filePath(), 300));
            node.put("startLine", item.entity().startLine());
            node.put("depth", item.depth());
            node.put("reason", clip(item.reason(), 360));
            ArrayNode path = node.putArray("dependencyPath");
            if (item.path() != null) item.path().stream().limit(10)
                    .forEach(part -> path.add(clip(part, 160)));
            ArrayNode refs = node.putArray("evidenceReferences");
            itemReferences.forEach(refs::add);
            if (size(root) > budget) {
                impactNodes.remove(impactNodes.size() - 1);
                while (evidenceNodes.size() > oldEvidenceCount) evidenceNodes.remove(evidenceNodes.size() - 1);
                addedKeys.forEach(idByKey::remove);
                truncated = true;
                break;
            }
            evidenceByTarget.computeIfAbsent(targetKey(component, category), ignored -> new LinkedHashSet<>())
                    .addAll(itemReferences);
            selectedImpacts++;
        }
        if (!allImpacts.isEmpty() && selectedImpacts == 0)
            throw new AIValidationException("INPUT_TOO_LARGE", "AI input limit cannot fit even one impact and its evidence.");

        // Candidate summaries are useful context, but saved impact evidence gets the input budget first.
        Set<UUID> candidateIds = new LinkedHashSet<>();
        for (ChangeDtos.Candidate candidate : allCandidates) {
            if (selectedCandidates >= config.maxImpacts()) { truncated = true; break; }
            if (candidate == null || candidate.entity() == null || !candidateIds.add(candidate.entity().id())) continue;
            ObjectNode node = candidatesNode.addObject();
            node.put("component", clip(candidate.entity().name(), 240));
            node.put("kind", clip(candidate.entity().kind(), 40));
            node.put("matchKind", clip(candidate.matchKind(), 30));
            node.put("reason", clip(candidate.reason(), 240));
            ArrayNode tokens = node.putArray("matchedTokens");
            if (candidate.matchedTokens() != null) candidate.matchedTokens().stream().limit(6)
                    .forEach(token -> tokens.add(clip(token, 60)));
            if (size(root) > budget) { candidatesNode.remove(candidatesNode.size() - 1); truncated = true; break; }
            selectedCandidates++;
        }
        if (selectedCandidates < allCandidates.size() || selectedImpacts < allImpacts.size()) truncated = true;
        String payload = json(root);
        ContextMetadata metadata = new ContextMetadata(payload.length(), selectedImpacts, allImpacts.size(),
                selectedCandidates, allCandidates.size(), idByKey.size(), truncated,
                git != null && "AVAILABLE".equals(git.state()));
        return new Context(payload, new LinkedHashSet<>(idByKey.values()), evidenceByTarget, metadata);
    }

    private List<EvidenceSpec> evidenceFor(ChangeDtos.ImpactItem item, Map<UUID, String> paths) {
        List<EvidenceSpec> result = new ArrayList<>();
        ObjectNode classification = evidence("STRUCTURAL", "IMPACT_CLASSIFICATION");
        classification.put("component", clip(item.entity().name(), 240));
        classification.put("category", clip(item.level(), 30));
        classification.put("reason", clip(item.reason(), 360));
        classification.put("filePath", clip(item.entity().filePath(), 300));
        classification.put("startLine", item.entity().startLine());
        result.add(new EvidenceSpec("impact:" + item.entity().id() + ":" + item.level(), classification));

        if (item.evidence() != null) item.evidence().stream().filter(Objects::nonNull)
                .limit(MAX_RELATIONSHIPS_PER_IMPACT).forEach(edge -> {
                    ObjectNode node = evidence("STRUCTURAL", clip(edge.kind(), 40));
                    node.put("source", clip(edge.source(), 240));
                    node.put("target", clip(edge.target(), 240));
                    node.put("relationship", clip(edge.relationship(), 60));
                    String path = paths.get(edge.fileId());
                    if (path != null) node.put("filePath", clip(path, 300));
                    if (edge.fileId() != null) node.put("fileId", edge.fileId().toString());
                    if (edge.lineNumber() > 0) node.put("lineNumber", edge.lineNumber());
                    node.put("detail", clip(edge.detail(), 260));
                    String key = "edge:" + edge.kind() + ":" + edge.relationshipId() + ":" + edge.source()
                            + ":" + edge.target() + ":" + edge.relationship() + ":" + edge.fileId()
                            + ":" + edge.lineNumber() + ":" + edge.detail();
                    result.add(new EvidenceSpec(key, node));
                });

        GitDtos.GitEvidence git = item.gitEvidence();
        if (git == null) return result;
        ObjectNode summary = evidence("HISTORICAL", "GIT_ACTIVITY");
        summary.put("filePath", clip(item.entity().filePath(), 300));
        summary.put("historicalChanges", git.historicalChanges());
        summary.put("sharedCommitCount", git.sharedCommitCount());
        result.add(new EvidenceSpec("git-summary:" + item.entity().fileId() + ":" + git.historicalChanges()
                + ":" + git.sharedCommitCount(), summary));

        int remaining = config.maxCommitsPerImpact();
        Set<String> hashes = new LinkedHashSet<>();
        if (git.recentSharedCommits() != null) for (GitDtos.CommitRef commit : git.recentSharedCommits()) {
            if (remaining == 0) break;
            if (commit == null || commit.hash() == null || !hashes.add(commit.hash())) continue;
            result.add(commitEvidence(commit, "SHARED_COMMIT"));
            remaining--;
        }
        if (git.recentCommits() != null) for (GitDtos.CommitRef commit : git.recentCommits()) {
            if (remaining == 0) break;
            if (commit == null || commit.hash() == null || !hashes.add(commit.hash())) continue;
            result.add(commitEvidence(commit, "FILE_COMMIT"));
            remaining--;
        }
        if (git.coChangedFiles() != null) git.coChangedFiles().stream().filter(Objects::nonNull)
                .limit(MAX_COCHANGES_PER_IMPACT).forEach(co -> {
                    ObjectNode node = evidence("HISTORICAL", "CO_CHANGE");
                    node.put("filePath", clip(item.entity().filePath(), 300));
                    node.put("coChangedFile", clip(co.filePath(), 300));
                    node.put("sharedCommitCount", co.sharedCommitCount());
                    node.put("strength", co.strength());
                    String key = "cochange:" + item.entity().fileId() + ":" + co.filePath()
                            + ":" + co.sharedCommitCount();
                    result.add(new EvidenceSpec(key, node));
                });
        return result;
    }

    private EvidenceSpec commitEvidence(GitDtos.CommitRef commit, String kind) {
        ObjectNode node = evidence("HISTORICAL", kind);
        node.put("hash", clip(commit.hash(), 64));
        if (commit.timestamp() != null) node.put("timestamp", commit.timestamp().toString());
        node.put("message", clip(commit.message(), 220));
        return new EvidenceSpec("commit:" + kind + ":" + commit.hash(), node);
    }

    private ObjectNode evidence(String origin, String kind) {
        ObjectNode node = mapper.createObjectNode();
        node.put("origin", origin);
        node.put("kind", kind);
        return node;
    }

    private int size(ObjectNode node) { return json(node).length(); }

    private String json(ObjectNode node) {
        try { return mapper.writeValueAsString(node); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Unable to serialize AI context.", e); }
    }

    private static String clip(String value, int maxChars) {
        if (value == null) return "";
        String clean = value.replaceAll("[\\p{Cntrl}]", " ");
        if (clean.length() <= maxChars) return clean;
        int end = maxChars - 1;
        if (end > 0 && Character.isHighSurrogate(clean.charAt(end - 1))) end--;
        return clean.substring(0, end) + "\u2026";
    }

    private record EvidenceSpec(String key, ObjectNode value) {}
}
