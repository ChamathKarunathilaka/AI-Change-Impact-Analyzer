package dev.impact.repository;

import dev.impact.model.CodeRelationship;

import org.springframework.data.jpa.repository.*;

import java.util.*;

public interface RelationshipRepository extends JpaRepository<CodeRelationship, UUID> {
    @EntityGraph(attributePaths = {"source", "source.file", "target", "target.file"})
    List<CodeRelationship> findByRepositoryIdOrderByLineNumber(UUID repositoryId);

    void deleteByRepositoryId(UUID repositoryId);
}
