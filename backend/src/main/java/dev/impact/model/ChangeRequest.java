package dev.impact.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="change_request", indexes=@Index(columnList="repository_id,createdAt"))
public class ChangeRequest {
    @Id public UUID id=UUID.randomUUID();
    public UUID getId() { return id; }
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="repository_id")
    public RepositoryProject repository;
    @Column(nullable=false,length=4000) public String description;
    @Column(nullable=false) public Instant createdAt;
    public String status;
    public Instant structureAnalyzedAt;
    public String matcherVersion;
    @Column(nullable=false,columnDefinition="text") public String candidatesJson;
}
