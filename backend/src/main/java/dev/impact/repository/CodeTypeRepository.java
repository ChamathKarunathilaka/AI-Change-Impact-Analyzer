package dev.impact.repository;

import dev.impact.model.CodeType;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CodeTypeRepository extends JpaRepository<CodeType, UUID> {
    List<CodeType> findByRepositoryIdOrderByQualifiedName(UUID repositoryId);

    Optional<CodeType> findByIdAndRepositoryId(UUID id, UUID repositoryId);

    void deleteByRepositoryId(UUID repositoryId);
}
