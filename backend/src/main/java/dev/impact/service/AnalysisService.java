package dev.impact.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.impact.dto.AnalysisDtos.*;
import dev.impact.exception.ApiException;
import dev.impact.model.*;
import dev.impact.repository.*;

import org.slf4j.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;

@Service
@Transactional(readOnly = true)
public class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private final ProjectRepository projects;
    private final CodeFileRepository files;
    private final CodeTypeRepository types;
    private final CodeMethodRepository methods;
    private final CodeImportRepository imports;
    private final RelationshipRepository relationships;
    private final AnalysisSnapshotRepository snapshots;
    private final JavaStructureAnalyzer analyzer;
    private final ObjectMapper json;

    public AnalysisService(
            ProjectRepository projects,
            CodeFileRepository files,
            CodeTypeRepository types,
            CodeMethodRepository methods,
            CodeImportRepository imports,
            RelationshipRepository relationships,
            AnalysisSnapshotRepository snapshots,
            JavaStructureAnalyzer analyzer,
            ObjectMapper json) {
        this.projects = projects;
        this.files = files;
        this.types = types;
        this.methods = methods;
        this.imports = imports;
        this.relationships = relationships;
        this.snapshots = snapshots;
        this.analyzer = analyzer;
        this.json = json;
    }

    @Transactional
    public Summary analyze(UUID repo, boolean force) {
        var project =
                projects.lockById(repo)
                        .orElseThrow(() -> ApiException.notFound("Repository not found."));
        if (!"READY".equals(project.status))
            throw ApiException.badRequest(
                    "Only a successfully imported repository can be analyzed.");
        var existing = snapshots.findById(repo);
        if (!force
                && existing.isPresent()
                && JavaStructureAnalyzer.VERSION.equals(existing.get().analyzerVersion))
            return summary(existing.get());
        var result = analyzer.analyze(repo, files.findByRepositoryIdOrderByRelativePath(repo));
        // Replacement is atomic; failures retain the previously persisted analysis.
        relationships.deleteByRepositoryId(repo);
        methods.deleteByRepositoryId(repo);
        imports.deleteByRepositoryId(repo);
        relationships.flush();
        methods.flush();
        imports.flush();
        types.deleteByRepositoryId(repo);
        types.flush();
        types.saveAll(result.types());
        methods.saveAll(result.methods());
        imports.saveAll(result.imports());
        relationships.saveAll(result.relationships());
        AnalysisSnapshot snapshot = existing.orElseGet(AnalysisSnapshot::new);
        snapshot.repositoryId = repo;
        snapshot.analyzedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        snapshot.analyzerVersion = JavaStructureAnalyzer.VERSION;
        snapshot.javaFiles = result.javaFiles();
        snapshot.parsedFiles = result.parsedFiles();
        snapshot.typeCount = result.types().size();
        snapshot.methodCount = result.methods().size();
        snapshot.relationshipCount = result.relationships().size();
        snapshot.unresolvedCount =
                (int)
                        result.relationships().stream()
                                .filter(
                                        r ->
                                                r.resolution.equals("UNRESOLVED")
                                                        || r.resolution.equals("AMBIGUOUS"))
                                .count();
        snapshot.status =
                result.warnings().isEmpty() && snapshot.unresolvedCount == 0
                        ? "COMPLETE"
                        : "PARTIAL";
        try {
            snapshot.warningsJson = json.writeValueAsString(result.warnings());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        snapshots.save(snapshot);
        log.info(
                "Analyzed repository {}: {} types, {} relationships, {} unresolved",
                repo,
                snapshot.typeCount,
                snapshot.relationshipCount,
                snapshot.unresolvedCount);
        return summary(snapshot);
    }

    public Summary summary(UUID repo) {
        return summary(require(repo));
    }

    private AnalysisSnapshot require(UUID repo) {
        if (!projects.existsById(repo)) throw ApiException.notFound("Repository not found.");
        return snapshots
                .findById(repo)
                .orElseThrow(
                        () ->
                                ApiException.notFound(
                                        "No analysis yet. Run structure analysis first."));
    }

    private Summary summary(AnalysisSnapshot s) {
        List<String> warnings;
        try {
            warnings = json.readValue(s.warningsJson, new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new Summary(
                s.repositoryId,
                s.status,
                s.analyzedAt,
                s.analyzerVersion,
                s.javaFiles,
                s.parsedFiles,
                s.typeCount,
                s.methodCount,
                s.relationshipCount,
                s.unresolvedCount,
                warnings);
    }

    public List<TypeInfo> classes(UUID repo, UUID fileId) {
        require(repo);
        if (fileId != null) requireFile(repo, fileId);
        return types.findByRepositoryIdOrderByQualifiedName(repo).stream()
                .filter(t -> fileId == null || t.file.getId().equals(fileId))
                .map(TypeInfo::from)
                .toList();
    }

    public List<MethodInfo> methods(UUID repo, UUID classId) {
        requireType(repo, classId);
        return methods.findByOwnerIdOrderByStartLine(classId).stream()
                .map(MethodInfo::from)
                .toList();
    }

    private CodeType requireType(UUID repo, UUID id) {
        return types.findByIdAndRepositoryId(id, repo)
                .orElseThrow(() -> ApiException.notFound("Class not found in this repository."));
    }

    private void requireFile(UUID repo, UUID file) {
        if (files.findByIdAndRepositoryId(file, repo).isEmpty())
            throw ApiException.notFound("File not found in this repository.");
    }

    public List<RelationshipInfo> relationships(
            UUID repo, UUID classId, UUID fileId, String direction) {
        require(repo);
        if (classId != null) requireType(repo, classId);
        if (fileId != null) requireFile(repo, fileId);
        if (!Set.of("both", "outgoing", "incoming").contains(direction))
            throw ApiException.badRequest("direction must be both, incoming or outgoing.");
        Predicate<CodeRelationship> outgoing =
                r ->
                        (classId == null || r.source.getId().equals(classId))
                                && (fileId == null || r.source.getFile().getId().equals(fileId));
        Predicate<CodeRelationship> incoming =
                r ->
                        r.target != null
                                && (classId == null || r.target.getId().equals(classId))
                                && (fileId == null || r.target.getFile().getId().equals(fileId));
        return relationships.findByRepositoryIdOrderByLineNumber(repo).stream()
                .filter(
                        r ->
                                direction.equals("outgoing")
                                        ? outgoing.test(r)
                                        : direction.equals("incoming")
                                                ? incoming.test(r)
                                                : outgoing.test(r) || incoming.test(r))
                .map(RelationshipInfo::from)
                .toList();
    }

    public List<ImportInfo> imports(UUID repo, UUID fileId) {
        require(repo);
        if (fileId != null) requireFile(repo, fileId);
        return imports.findByRepositoryIdOrderByLineNumber(repo).stream()
                .filter(i -> fileId == null || i.file.getId().equals(fileId))
                .map(ImportInfo::from)
                .toList();
    }

    public Graph graph(UUID repo, String level) {
        require(repo);
        if (!Set.of("class", "file").contains(level))
            throw ApiException.badRequest("Graph level must be class or file.");
        List<GraphNode> nodes =
                level.equals("class")
                        ? types.findByRepositoryIdOrderByQualifiedName(repo).stream()
                                .map(
                                        t ->
                                                new GraphNode(
                                                        t.id,
                                                        t.qualifiedName,
                                                        t.kind,
                                                        t.file.getId()))
                                .toList()
                        : files.findByRepositoryIdOrderByRelativePath(repo).stream()
                                .filter(f -> f.extension.equals("java"))
                                .map(f -> new GraphNode(f.id, f.relativePath, "FILE", f.id))
                                .toList();
        record Pair(UUID source, UUID target) {}
        Map<Pair, List<CodeRelationship>> groups = new LinkedHashMap<>();
        for (CodeRelationship r : relationships.findByRepositoryIdOrderByLineNumber(repo)) {
            if (r.target == null) continue;
            UUID source = level.equals("class") ? r.source.getId() : r.source.getFile().getId();
            UUID target = level.equals("class") ? r.target.getId() : r.target.getFile().getId();
            if (!source.equals(target))
                groups.computeIfAbsent(new Pair(source, target), k -> new ArrayList<>()).add(r);
        }
        List<GraphEdge> edges =
                groups.entrySet().stream()
                        .map(
                                e ->
                                        new GraphEdge(
                                                e.getKey().source,
                                                e.getKey().target,
                                                e.getValue().stream()
                                                        .map(r -> r.kind)
                                                        .distinct()
                                                        .sorted()
                                                        .toList(),
                                                e.getValue().size()))
                        .toList();
        return new Graph(level, nodes, edges);
    }
}
