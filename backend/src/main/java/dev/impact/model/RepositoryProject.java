package dev.impact.model;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "repository_project")
public class RepositoryProject {
    @Id public UUID id = UUID.randomUUID();

    public UUID getId() {
        return id;
    }

    @Column(nullable = false, length = 120)
    public String name;

    @Column(nullable = false, length = 2048)
    public String source;

    @Column(nullable = false)
    public Instant importedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);

    @Column(nullable = false)
    public String status = "IMPORTING";

    @Column(unique = true, length = 64)
    public String fingerprint;

    @Column(length = 40)
    public String gitHead;

    public int fileCount;
    public int skippedFiles;

    @Column(length = 1000)
    public String message;
}
