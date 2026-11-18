package dev.impact.repository;

import dev.impact.model.RepositoryProject;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ProjectRepository extends JpaRepository<RepositoryProject, UUID> {
    boolean existsByFingerprint(String fingerprint);

    @org.springframework.data.jpa.repository.Lock(
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query(
            "select p from RepositoryProject p where p.id = :id")
    java.util.Optional<RepositoryProject> lockById(
            @org.springframework.data.repository.query.Param("id") UUID id);
}
