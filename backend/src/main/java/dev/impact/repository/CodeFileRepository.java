package dev.impact.repository;

import dev.impact.model.CodeFile;

import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.*;

public interface CodeFileRepository extends JpaRepository<CodeFile, UUID> {
    List<CodeFile> findByRepositoryIdOrderByRelativePath(UUID repositoryId);

    Optional<CodeFile> findByIdAndRepositoryId(UUID id, UUID repositoryId);

    @Query(
            "select f from CodeFile f where f.repository.id = :id and lower(f.relativePath) like"
                + " lower(concat('%', :query, '%')) escape '\\'")
    Page<CodeFile> search(@Param("id") UUID id, @Param("query") String query, Pageable pageable);
}
