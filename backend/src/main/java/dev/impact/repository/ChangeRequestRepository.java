package dev.impact.repository;
import dev.impact.model.ChangeRequest;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface ChangeRequestRepository extends JpaRepository<ChangeRequest,UUID> {
    Optional<ChangeRequest> findByIdAndRepositoryId(UUID id,UUID repositoryId);
    Page<ChangeRequest> findByRepositoryId(UUID repositoryId,Pageable pageable);
}
