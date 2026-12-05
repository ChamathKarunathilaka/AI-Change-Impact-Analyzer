package dev.impact.repository;
import dev.impact.model.AIReasoning;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface AIReasoningRepository extends JpaRepository<AIReasoning,UUID> {
    Optional<AIReasoning> findFirstByImpactAnalysisIdOrderByCreatedAtDesc(UUID impactAnalysisId);
}
