package dev.impact.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="ai_reasoning",indexes=@Index(columnList="impact_analysis_id,createdAt"))
public class AIReasoning {
    @Id public UUID id=UUID.randomUUID();
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="impact_analysis_id")
    public ImpactAnalysis impactAnalysis;
    public Instant createdAt;
    public Instant completedAt;
    public String status;
    public String failureCode;
    public String provider;
    public String model;
    @Column(length=120) public String requestId;
    @Column(length=500) public String message;
    @Column(columnDefinition="text") public String resultJson;
    @Column(columnDefinition="text") public String contextJson;
}
