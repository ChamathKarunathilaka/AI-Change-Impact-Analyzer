package dev.impact.service.ai;

import dev.impact.dto.AIDtos.AIResult;
import java.util.UUID;

public interface AIReasoningService {
    AIResult run(UUID repositoryId, UUID changeId);
    AIResult get(UUID repositoryId, UUID changeId);
}
