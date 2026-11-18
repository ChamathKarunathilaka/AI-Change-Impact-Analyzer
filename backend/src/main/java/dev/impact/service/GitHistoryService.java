package dev.impact.service;

import dev.impact.configuration.GitHistoryProperties;
import dev.impact.configuration.IngestionProperties;
import dev.impact.dto.ChangeDtos.*;
import dev.impact.dto.GitDtos.*;
import dev.impact.exception.ApiException;
import dev.impact.model.CodeFile;
import dev.impact.model.RepositoryProject;
import dev.impact.repository.CodeFileRepository;
import dev.impact.repository.ProjectRepository;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevTree;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.AbstractTreeIterator;
import org.eclipse.jgit.treewalk.CanonicalTreeParser;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Optional, read-only history from the original local source, anchored to its imported HEAD. */
@Service
public class GitHistoryService {
    private static final Logger log = LoggerFactory.getLogger(GitHistoryService.class);
    private final ProjectRepository projects;
    private final CodeFileRepository files;
    private final GitHistoryProperties config;
    private final IngestionProperties ingestion;

    public GitHistoryService(ProjectRepository projects, CodeFileRepository files,
                             GitHistoryProperties config, IngestionProperties ingestion) {
        this.projects = projects;
        this.files = files;
        this.config = config;
        this.ingestion = ingestion;
    }

    /** Best effort: a Git problem must never reject a source import. */
    public String captureHead(Path source) {
        if (!Files.exists(source.resolve(".git"))) return null;
        try (Git git = Git.open(source.toFile())) {
            if (!git.getRepository().getWorkTree().toPath().toRealPath().equals(source.toRealPath())) return null;
            ObjectId head = git.getRepository().resolve("HEAD");
            return head == null ? null : head.name();
        } catch (Exception e) {
            log.warn("Git HEAD unavailable during import: {}", e.toString());
            return null;
        }
    }

    public Status status(UUID repoId) { return status(requireProject(repoId)); }

    public Status status(RepositoryProject project) {
        try (Opened opened = open(project)) { return opened.status; }
        catch (HistoryProblem e) { return e.status; }
    }

    public CommitHistory commits(UUID repoId, Integer limit) {
        int count = limit(limit, config.maxCommits());
        Scan scan = scan(requireProject(repoId));
        return new CommitHistory(scan.status, scan.commits.stream().limit(count).toList());
    }

    public FileHistory fileHistory(UUID repoId, UUID fileId, Integer limit) {
        CodeFile file = requireFile(repoId, fileId);
        int count = limit(limit, config.maxCommits());
        Scan scan = scan(requireProject(repoId));
        return new FileHistory(scan.status, fileId, file.relativePath,
                history(scan.commits, file.relativePath).stream().limit(count).toList());
    }

    public CoChanges coChanges(UUID repoId, UUID fileId) {
        CodeFile file = requireFile(repoId, fileId);
        Scan scan = scan(requireProject(repoId));
        CoChanges result = coChanges(scan, fileId, file.relativePath);
        return new CoChanges(scan.status, result.fileId(), result.filePath(),
                result.targetCommitCount(), result.files());
    }

    /** Preserves every deterministic category, reason, path and structural evidence item. */
    public ImpactResult enrich(RepositoryProject project, ImpactResult deterministic,
                               CandidateResult candidates) {
        Scan scan = scan(project);
        if (!"AVAILABLE".equals(scan.status.state()) || deterministic.items().isEmpty())
            return copy(deterministic, deterministic.items(), scan.status);

        String tier = candidates.candidates().stream().anyMatch(c -> c.matchKind().equals("EXACT"))
                ? "EXACT" : candidates.candidates().stream().anyMatch(c -> c.matchKind().equals("PROBABLE"))
                ? "PROBABLE" : "KEYWORD";
        List<String> targets = candidates.candidates().stream()
                .filter(c -> c.matchKind().equals(tier)).limit(20)
                .map(c -> c.entity().filePath()).distinct().toList();
        List<ImpactItem> enriched = new ArrayList<>();
        Map<String, List<Commit>> histories = new HashMap<>();
        for (ImpactItem item : deterministic.items()) {
            String path = item.entity().filePath();
            List<Commit> own = histories.computeIfAbsent(path, p -> history(scan.commits, p));
            Set<String> ownHashes = new HashSet<>();
            own.forEach(c -> ownHashes.add(c.hash()));
            List<CoChange> sharedFiles = new ArrayList<>();
            Set<String> sharedHashes = new HashSet<>();
            for (String target : targets) {
                if (target.equals(path)) continue;
                List<Commit> targetHistory = histories.computeIfAbsent(target, p -> history(scan.commits, p));
                List<Commit> common = targetHistory.stream().filter(c -> ownHashes.contains(c.hash())).toList();
                if (common.isEmpty()) continue;
                common.forEach(c -> sharedHashes.add(c.hash()));
                sharedFiles.add(new CoChange(target, common.size(),
                        strength(common.size(), targetHistory.size()), refs(common)));
            }
            sharedFiles.sort(Comparator.comparingInt(CoChange::sharedCommitCount).reversed()
                    .thenComparing(CoChange::filePath));
            List<CommitRef> recentShared = own.stream().filter(c -> sharedHashes.contains(c.hash()))
                    .limit(config.maxRecentCommits()).map(GitHistoryService::ref).toList();
            GitEvidence evidence = new GitEvidence(own.size(), sharedHashes.size(),
                    sharedFiles.stream().limit(config.maxCochangeFiles()).toList(), refs(own), recentShared);
            enriched.add(new ImpactItem(item.evidenceId(), item.entity(), item.level(), item.depth(),
                    item.reason(), item.path(), item.evidence(), evidence));
        }
        return copy(deterministic, enriched, scan.status);
    }

    private ImpactResult copy(ImpactResult source, List<ImpactItem> items, Status status) {
        return new ImpactResult(source.status(), source.maxDepth(), items, source.warnings(),
                source.truncated(), source.engineVersion(), status);
    }

    private CoChanges coChanges(Scan scan, UUID fileId, String path) {
        List<Commit> target = history(scan.commits, path);
        Set<String> targetAliases = aliases(scan.commits, path);
        Map<String, List<Commit>> shared = new HashMap<>();
        for (Commit commit : target) {
            Set<String> paths = new HashSet<>();
            for (ChangedFile change : commit.changedFiles()) {
                String other = change.newPath() == null ? change.oldPath() : change.newPath();
                if (other != null && !targetAliases.contains(other)) paths.add(other);
            }
            for (String other : paths) shared.computeIfAbsent(other, p -> new ArrayList<>()).add(commit);
        }
        List<CoChange> ranked = shared.entrySet().stream()
                .map(e -> new CoChange(e.getKey(), e.getValue().size(),
                        strength(e.getValue().size(), target.size()), refs(e.getValue())))
                .sorted(Comparator.comparingInt(CoChange::sharedCommitCount).reversed()
                        .thenComparing(CoChange::filePath))
                .limit(config.maxCochangeFiles()).toList();
        return new CoChanges(scan.status, fileId, path, target.size(), ranked);
    }

    private List<Commit> history(List<Commit> commits, String path) {
        Set<String> aliases = new LinkedHashSet<>();
        aliases.add(path);
        List<Commit> result = new ArrayList<>();
        for (Commit commit : commits) {
            boolean matched = false;
            for (ChangedFile change : commit.changedFiles()) {
                if (aliases.contains(change.newPath()) || aliases.contains(change.oldPath())) matched = true;
                if ("RENAME".equals(change.changeType()) && aliases.contains(change.newPath()))
                    aliases.add(change.oldPath());
            }
            if (matched) result.add(commit);
        }
        return result;
    }

    private Set<String> aliases(List<Commit> commits, String path) {
        Set<String> aliases = new LinkedHashSet<>();
        aliases.add(path);
        for (Commit commit : commits) for (ChangedFile change : commit.changedFiles()) {
            if ("RENAME".equals(change.changeType()) && aliases.contains(change.newPath()))
                aliases.add(change.oldPath());
        }
        return aliases;
    }

    private Scan scan(RepositoryProject project) {
        try (Opened opened = open(project)) {
            if (!"AVAILABLE".equals(opened.status.state())) return new Scan(opened.status, List.of());
            long deadline = System.nanoTime() + config.timeoutMillis() * 1_000_000L;
            List<Commit> commits = new ArrayList<>();
            boolean truncated = false;
            try (RevWalk walk = new RevWalk(opened.git.getRepository());
                 DiffFormatter diff = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
                Repository repository = opened.git.getRepository();
                diff.setRepository(repository);
                diff.setDetectRenames(true);
                int visited = 0;
                for (RevCommit commit : opened.git.log().add(opened.anchor)
                        .setMaxCount(config.maxCommits() + 1).call()) {
                    checkDeadline(deadline);
                    if (visited++ >= config.maxCommits()) { truncated = true; break; }
                    try (var reader = repository.newObjectReader()) {
                        RevTree parent = commit.getParentCount() == 0 ? null
                                : walk.parseCommit(commit.getParent(0).getId()).getTree();
                        // Preflight with a streaming TreeWalk so a huge commit cannot make
                        // DiffFormatter allocate an unbounded changed-file list.
                        boolean tooMany = exceedsFileLimit(repository, reader, parent,
                                commit.getTree(), deadline);
                        List<DiffEntry> entries = tooMany ? List.of()
                                : diff.scan(iterator(reader, parent), iterator(reader, commit.getTree()));
                        checkDeadline(deadline);
                        boolean filesTruncated = tooMany || entries.size() > config.maxFilesPerCommit();
                        List<ChangedFile> changed = new ArrayList<>();
                        for (DiffEntry entry : entries) {
                            if (changed.size() >= config.maxFilesPerCommit()) break;
                            int additions = 0, deletions = 0;
                            try {
                                for (Edit edit : diff.toFileHeader(entry).toEditList()) {
                                    additions += edit.getEndB() - edit.getBeginB();
                                    deletions += edit.getEndA() - edit.getBeginA();
                                }
                            } catch (IOException e) {
                                // Binary or inaccessible patches still retain path/change metadata.
                                changed.add(new ChangedFile(oldPath(entry), newPath(entry),
                                        entry.getChangeType().name(), null, null));
                                continue;
                            }
                            changed.add(new ChangedFile(oldPath(entry), newPath(entry),
                                    entry.getChangeType().name(), additions, deletions));
                            checkDeadline(deadline);
                        }
                        truncated |= filesTruncated;
                        commits.add(new Commit(commit.getName(),
                                clip(commit.getAuthorIdent().getName(), 200),
                                Instant.ofEpochSecond(commit.getCommitTime()),
                                clip(commit.getFullMessage(), 2000), List.copyOf(changed), filesTruncated));
                    }
                }
            }
            String message = truncated ? "History is limited by configured commit/file caps." : opened.status.message();
            return new Scan(new Status("AVAILABLE", message, opened.anchor.name(), truncated), commits);
        } catch (HistoryProblem e) {
            return new Scan(e.status, List.of());
        } catch (Exception e) {
            log.warn("Git history read failed for repository {}", project.id, e);
            return new Scan(new Status("ERROR", "Git history could not be read.", project.gitHead, false), List.of());
        }
    }

    private boolean exceedsFileLimit(Repository repository, ObjectReader reader,
                                     RevTree oldTree, RevTree newTree, long deadline) throws IOException {
        try (TreeWalk walk = new TreeWalk(repository)) {
            walk.addTree(iterator(reader, oldTree));
            walk.addTree(iterator(reader, newTree));
            walk.setRecursive(true);
            walk.setFilter(TreeFilter.ANY_DIFF);
            int changed = 0;
            while (walk.next()) {
                checkDeadline(deadline);
                if (++changed > config.maxFilesPerCommit()) return true;
            }
            return false;
        }
    }

    private static AbstractTreeIterator iterator(ObjectReader reader, RevTree tree) throws IOException {
        if (tree == null) return new EmptyTreeIterator();
        CanonicalTreeParser parser = new CanonicalTreeParser();
        parser.reset(reader, tree);
        return parser;
    }

    private Opened open(RepositoryProject project) {
        if (!"READY".equals(project.status)) throw problem("UNAVAILABLE", "Repository is not ready.", project.gitHead);
        if (project.source.startsWith("zip:")) throw problem("UNAVAILABLE", "ZIP imports do not retain Git history.", null);
        try {
            Path source = Path.of(project.source).toRealPath();
            if (!source.startsWith(ingestion.importRoot().toRealPath()))
                throw problem("UNAVAILABLE", "Original source is outside the configured import root.", project.gitHead);
            if (!Files.isDirectory(source) || !Files.exists(source.resolve(".git")))
                throw problem("UNAVAILABLE", "Git history unavailable at the original local source.", project.gitHead);
            Git git = Git.open(source.toFile());
            try {
                if (!git.getRepository().getWorkTree().toPath().toRealPath().equals(source))
                    throw problem("UNAVAILABLE", "Git metadata does not belong to the imported source root.", project.gitHead);
                ObjectId current = git.getRepository().resolve("HEAD");
                if (current == null) return new Opened(git, null,
                        new Status("EMPTY", "Git repository has no commits.", null, false));
                ObjectId anchor = project.gitHead == null ? current : ObjectId.fromString(project.gitHead);
                if (!git.getRepository().hasObject(anchor))
                    throw problem("UNAVAILABLE", "Imported Git HEAD is no longer available in the original repository.", project.gitHead);
                String message = project.gitHead == null
                        ? "History uses the current HEAD; this import has no recorded Git anchor."
                        : current.equals(anchor) ? "History is anchored to the imported HEAD."
                        : "History is anchored to the imported HEAD; the source repository has since moved.";
                return new Opened(git, anchor, new Status("AVAILABLE", message, anchor.name(), false));
            } catch (Exception e) {
                git.close();
                if (e instanceof HistoryProblem historyProblem) throw historyProblem;
                throw new IllegalStateException(e);
            }
        } catch (HistoryProblem e) { throw e; }
        catch (Exception e) {
            log.warn("Git repository unavailable for import {}: {}", project.id, e.toString());
            throw problem("ERROR", "Git metadata is invalid or inaccessible.", project.gitHead);
        }
    }

    private RepositoryProject requireProject(UUID id) {
        return projects.findById(id).orElseThrow(() -> ApiException.notFound("Repository not found."));
    }
    private CodeFile requireFile(UUID repo, UUID id) {
        return files.findByIdAndRepositoryId(id, repo)
                .orElseThrow(() -> ApiException.notFound("File not found in this repository."));
    }
    private int limit(Integer requested, int max) {
        if (requested == null) return max;
        if (requested < 1 || requested > max)
            throw ApiException.badRequest("limit must be between 1 and " + max + ".");
        return requested;
    }
    private void checkDeadline(long deadline) {
        if (System.nanoTime() > deadline) throw problem("TIMEOUT", "Git history exceeded the configured time limit.", null);
    }
    private static double strength(int shared, int target) {
        return target == 0 ? 0 : Math.round((shared / (double) target) * 1000d) / 1000d;
    }
    private List<CommitRef> refs(List<Commit> commits) {
        return commits.stream().limit(config.maxRecentCommits()).map(GitHistoryService::ref).toList();
    }
    private static CommitRef ref(Commit commit) {
        return new CommitRef(commit.hash(), commit.timestamp(), commit.message());
    }
    private static String oldPath(DiffEntry entry) {
        return DiffEntry.DEV_NULL.equals(entry.getOldPath()) ? null : entry.getOldPath();
    }
    private static String newPath(DiffEntry entry) {
        return DiffEntry.DEV_NULL.equals(entry.getNewPath()) ? null : entry.getNewPath();
    }
    private static String clip(String text, int max) {
        return text == null ? "" : text.substring(0, Math.min(max, text.length()));
    }
    private static HistoryProblem problem(String state, String message, String head) {
        return new HistoryProblem(new Status(state, message, head, false));
    }
    private record Scan(Status status, List<Commit> commits) {}
    private record Opened(Git git, ObjectId anchor, Status status) implements AutoCloseable {
        @Override public void close() { git.close(); }
    }
    private static final class HistoryProblem extends RuntimeException {
        final Status status;
        HistoryProblem(Status status) { this.status = status; }
    }
}
