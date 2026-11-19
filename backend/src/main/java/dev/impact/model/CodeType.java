package dev.impact.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "code_type", indexes = @Index(columnList = "repositoryId"))
public class CodeType {
    @Id public UUID id = UUID.randomUUID();

    public UUID getId() {
        return id;
    }

    public CodeFile getFile() {
        return file;
    }

    public String getQualifiedName() {
        return qualifiedName;
    }

    @Column(nullable = false)
    public UUID repositoryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id")
    public CodeFile file;

    @Column(nullable = false, length = 1024)
    public String qualifiedName;

    public String name;
    public String kind;
    public int startLine;
    public int endLine;
}
