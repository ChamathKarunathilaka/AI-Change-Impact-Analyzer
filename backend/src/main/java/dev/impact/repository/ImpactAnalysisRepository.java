package dev.impact.repository;
import dev.impact.model.ImpactAnalysis;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ImpactAnalysisRepository extends JpaRepository<ImpactAnalysis,UUID> {
    Optional<ImpactAnalysis> findFirstByChangeRequestIdOrderByCreatedAtDesc(UUID changeRequestId);
}
