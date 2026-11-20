package dev.impact.service.ai;

import dev.impact.configuration.AIProperties;
import dev.impact.dto.AIDtos.AIImpactReport;
import dev.impact.dto.AIDtos.AIResult;
import dev.impact.dto.AIDtos.ContextMetadata;
import dev.impact.dto.ChangeDtos.Change;
import dev.impact.dto.ChangeDtos.Impact;
import dev.impact.exception.ApiException;
import dev.impact.model.AIReasoning;
import dev.impact.service.ChangeRequestService;
import dev.impact.service.ImpactAnalysisService;
import dev.impact.service.JsonSnapshots;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Explains a saved impact snapshot; never changes deterministic candidates or categories. */
@Service
public class DefaultAIReasoningService implements AIReasoningService {
    private static final Logger log = LoggerFactory.getLogger(DefaultAIReasoningService.class);
    private final ImpactAnalysisService impacts;
    private final ChangeRequestService changes;
    private final AIReasoningPersistence persistence;
    private final AIProvider provider;
    private final AIProperties config;
    private final AIContextBuilder contextBuilder;
    private final AIPromptBuilder prompts;
    private final AIResponseValidator validator;
    private final JsonSnapshots json;

    public DefaultAIReasoningService(ImpactAnalysisService impacts, ChangeRequestService changes,
                                     AIReasoningPersistence persistence, AIProvider provider,
                                     AIProperties config, AIContextBuilder contextBuilder,
                                     AIPromptBuilder prompts, AIResponseValidator validator,
                                     JsonSnapshots json) {
        this.impacts = impacts;
        this.changes = changes;
        this.persistence = persistence;
        this.provider = provider;
        this.config = config;
        this.contextBuilder = contextBuilder;
        this.prompts = prompts;
        this.validator = validator;
        this.json = json;
    }

    @Override
    public AIResult run(UUID repositoryId, UUID changeId) {
        // Repository scope and the required deterministic snapshot are checked before any AI row is created.
        Impact impact = impacts.get(repositoryId, changeId);
        Change change = changes.get(repositoryId, changeId);
        UUID rowId = persistence.start(impact.id(), provider.provider(), config.model());
        if (!config.enabled())
            return finish(rowId, impact.id(), "DISABLED", "AI_DISABLED",
                    "AI reasoning is disabled.", null, null);
        if (config.apiKey() == null || config.apiKey().isBlank())
            return finish(rowId, impact.id(), "NOT_CONFIGURED", "AI_NOT_CONFIGURED",
                    "ANTHROPIC_API_KEY is not configured.", null, null);

        String requestId = null;
        try {
            AIContextBuilder.Context context = contextBuilder.build(change, impact);
            persistence.setContextMetadata(rowId, json.write(context.metadata()));
            String systemPrompt = prompts.systemPrompt();
            String userPrompt = prompts.userPrompt(context);
            if ((long) systemPrompt.length() + userPrompt.length() > config.maxInputChars())
                throw new AIValidationException("INPUT_TOO_LARGE", "Bounded AI context exceeds the configured input limit.");
            AIProvider.ProviderResponse response = provider.generate(
                    systemPrompt, userPrompt, config.maxOutputTokens());
            requestId = response.requestId();
            AIImpactReport report = validator.validate(response.text(), context);
            return finish(rowId, impact.id(), "COMPLETED", null,
                    "Grounded AI reasoning completed.", json.write(report), requestId);
        } catch (AIProviderException e) {
            return finish(rowId, impact.id(), "FAILED", e.failureCode(),
                    safeProviderMessage(e.failureCode()), null, e.requestId());
        } catch (AIValidationException e) {
            return finish(rowId, impact.id(), "FAILED", e.code(),
                    "AI evidence or response failed validation.", null, requestId);
        } catch (RuntimeException e) {
            log.warn("AI reasoning failed for impact {} ({})", impact.id(), e.getClass().getSimpleName());
            return finish(rowId, impact.id(), "FAILED", "AI_INTERNAL_ERROR",
                    "AI reasoning could not be completed.", null, requestId);
        }
    }

    @Override
    public AIResult get(UUID repositoryId, UUID changeId) {
        Impact impact = impacts.get(repositoryId, changeId);
        return view(persistence.latest(impact.id())
                .orElseThrow(() -> ApiException.notFound("No AI reasoning for the latest impact analysis.")),
                impact.id());
    }

    private AIResult finish(UUID rowId, UUID impactId, String status, String failureCode,
                            String message, String reportJson, String requestId) {
        return view(persistence.finish(rowId, status, failureCode, message, reportJson, requestId), impactId);
    }

    private AIResult view(AIReasoning row, UUID impactId) {
        AIImpactReport report = row.resultJson == null ? null : json.read(row.resultJson, AIImpactReport.class);
        ContextMetadata metadata = row.contextJson == null ? null : json.read(row.contextJson, ContextMetadata.class);
        return new AIResult(row.id, impactId, row.createdAt, row.completedAt, row.status,
                row.provider, row.model, row.failureCode, row.message, report, metadata);
    }

    private static String safeProviderMessage(String code) {
        return switch (code) {
            case "AI_TIMEOUT" -> "Anthropic request timed out.";
            case "AI_RATE_LIMITED" -> "Anthropic rate limit was reached.";
            case "AI_AUTH_FAILED", "AI_PERMISSION_DENIED" -> "Anthropic credentials or permissions were rejected.";
            case "AI_RESPONSE_TOO_LARGE", "AI_INCOMPLETE_RESPONSE", "AI_INVALID_RESPONSE", "AI_REFUSED" ->
                    "Anthropic did not return a complete valid response.";
            case "AI_INPUT_TOO_LARGE" -> "AI evidence exceeds the configured input limit.";
            default -> "Anthropic request could not be completed.";
        };
    }
}
