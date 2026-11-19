package dev.impact.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(
        name = "code_file",
        uniqueConstraints = @UniqueConstraint(columnNames = {"repository_id", "relative_path"}),
        indexes = @Index(columnList = "repository_id"))
public class CodeFile {
    @Id public UUID id = UUID.randomUUID();

    public UUID getId() {
        return id;
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "repository_id")
    public RepositoryProject repository;

    @Column(name = "relative_path", nullable = false, length = 1024)
    public String relativePath;

    @Column(nullable = false)
    public String fileName;

    public String extension;
    public String language;

    @Column(length = 1024)
    public String parentDirectory;

    public long sizeBytes;
    public int lineCount;

    @Column(length = 64)
    public String contentHash;
}
