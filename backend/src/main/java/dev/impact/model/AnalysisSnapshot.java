package dev.impact.model;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
public class AnalysisSnapshot {
    @Id public UUID repositoryId;
    public Instant analyzedAt;
    public String analyzerVersion;
    public String status;
    public int javaFiles;
    public int parsedFiles;
    public int typeCount;
    public int methodCount;
    public int relationshipCount;
    public int unresolvedCount;

    @Column(columnDefinition = "text")
    public String warningsJson;
}
