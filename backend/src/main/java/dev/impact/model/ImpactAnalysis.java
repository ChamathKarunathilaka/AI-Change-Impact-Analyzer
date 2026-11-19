package dev.impact.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="impact_analysis",indexes=@Index(columnList="change_request_id,createdAt"))
public class ImpactAnalysis {
    @Id public UUID id=UUID.randomUUID();
    public UUID getId() { return id; }
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="change_request_id")
    public ChangeRequest changeRequest;
    public Instant createdAt;
    public Instant structureAnalyzedAt;
    @Column(nullable=false,columnDefinition="text") public String resultJson;
}
