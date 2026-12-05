package dev.impact.repository;

import dev.impact.model.AnalysisSnapshot;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AnalysisSnapshotRepository extends JpaRepository<AnalysisSnapshot, UUID> {}
