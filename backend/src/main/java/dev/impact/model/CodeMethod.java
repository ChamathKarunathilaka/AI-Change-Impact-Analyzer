package dev.impact.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "code_method", indexes = @Index(columnList = "owner_id"))
public class CodeMethod {
    @Id public UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id")
    public CodeType owner;

    public UUID repositoryId;
    public String name;

    @Column(length = 4000)
    public String signature;

    @Column(length = 2048)
    public String returnType;

    public boolean constructor;
    public int startLine;
    public int endLine;
}
