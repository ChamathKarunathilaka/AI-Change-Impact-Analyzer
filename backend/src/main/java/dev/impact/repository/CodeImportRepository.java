package dev.impact.repository;

import dev.impact.model.CodeImport;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CodeImportRepository extends JpaRepository<CodeImport, UUID> {
    List<CodeImport> findByRepositoryIdOrderByLineNumber(UUID repositoryId);

    void deleteByRepositoryId(UUID repositoryId);
}
