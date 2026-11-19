package dev.impact.repository;

import dev.impact.model.CodeMethod;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CodeMethodRepository extends JpaRepository<CodeMethod, UUID> {
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"owner","owner.file"})
    List<CodeMethod> findByRepositoryIdOrderByStartLine(UUID repositoryId);
    List<CodeMethod> findByOwnerIdOrderByStartLine(UUID ownerId);

    void deleteByRepositoryId(UUID repositoryId);
}
