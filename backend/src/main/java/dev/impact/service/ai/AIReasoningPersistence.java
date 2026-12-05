package dev.impact.service.ai;

import dev.impact.exception.ApiException;
import dev.impact.model.AIReasoning;
import dev.impact.repository.AIReasoningRepository;
import dev.impact.repository.ImpactAnalysisRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/** Short transactions keep the external model request outside a database transaction. */
@Service
public class AIReasoningPersistence {
    private final AIReasoningRepository reasoning;
    private final ImpactAnalysisRepository impacts;

    public AIReasoningPersistence(AIReasoningRepository reasoning, ImpactAnalysisRepository impacts) {
        this.reasoning = reasoning;
        this.impacts = impacts;
    }

    @Transactional
    public UUID start(UUID impactId, String provider, String model) {
        AIReasoning row = new AIReasoning();
        row.impactAnalysis = impacts.findById(impactId)
                .orElseThrow(() -> ApiException.notFound("Deterministic impact analysis not found."));
        row.createdAt = now();
        row.provider = provider;
        row.model = model;
        row.status = "RUNNING";
        return reasoning.saveAndFlush(row).id;
    }

    @Transactional
    public void setContextMetadata(UUID id, String metadataJson) {
        AIReasoning row = require(id);
        row.contextJson = metadataJson;
    }

    @Transactional
    public AIReasoning finish(UUID id, String status, String failureCode, String message,
                              String resultJson, String requestId) {
        AIReasoning row = require(id);
        row.status = status;
        row.failureCode = failureCode;
        row.message = message == null ? null : message.substring(0, Math.min(500, message.length()));
        row.resultJson = resultJson;
        row.requestId = requestId == null ? null : requestId.substring(0, Math.min(120, requestId.length()));
        row.completedAt = now();
        return reasoning.saveAndFlush(row);
    }

    @Transactional(readOnly = true)
    public Optional<AIReasoning> latest(UUID impactId) {
        return reasoning.findFirstByImpactAnalysisIdOrderByCreatedAtDesc(impactId);
    }

    private AIReasoning require(UUID id) {
        return reasoning.findById(id).orElseThrow(() -> ApiException.notFound("AI reasoning not found."));
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
