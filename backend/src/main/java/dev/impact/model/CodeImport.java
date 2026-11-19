package dev.impact.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "code_import", indexes = @Index(columnList = "repositoryId"))
public class CodeImport {
    @Id public UUID id = UUID.randomUUID();
    public UUID repositoryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "file_id")
    public CodeFile file;

    @Column(length = 2048)
    public String name;

    public boolean staticImport;
    public boolean wildcard;
    public int lineNumber;
}
