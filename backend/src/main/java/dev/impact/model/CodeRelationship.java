package dev.impact.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(
        name = "code_relationship",
        indexes = {
            @Index(columnList = "repositoryId"),
            @Index(columnList = "source_id"),
            @Index(columnList = "target_id")
        })
public class CodeRelationship {
    @Id public UUID id = UUID.randomUUID();
    public UUID repositoryId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id")
    public CodeType source;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_id")
    public CodeType target;

    @Column(length = 2048)
    public String targetName;

    public String kind;
    public String resolution;
    public int lineNumber;

    @Column(length = 4000)
    public String evidence;
}
