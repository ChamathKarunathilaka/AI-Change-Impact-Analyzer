package dev.impact.service;

import dev.impact.model.RepositoryProject;
import dev.impact.repository.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ImportPersistence {
    private final ProjectRepository projects;
    private final CodeFileRepository files;

    public ImportPersistence(ProjectRepository projects, CodeFileRepository files) {
        this.projects = projects;
        this.files = files;
    }

    @Transactional
    public RepositoryProject complete(
            RepositoryProject project, SnapshotStorage.Snapshot snapshot) {
        project.status = "READY";
        project.fileCount = snapshot.files().size();
        project.skippedFiles = snapshot.skipped();
        project.fingerprint = snapshot.fingerprint();
        RepositoryProject saved = projects.saveAndFlush(project);
        snapshot.files().forEach(f -> f.repository = saved);
        files.saveAll(snapshot.files());
        return saved;
    }
}
