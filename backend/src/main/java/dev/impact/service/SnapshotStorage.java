package dev.impact.service;

import dev.impact.configuration.IngestionProperties;
import dev.impact.exception.ApiException;
import dev.impact.model.*;

import org.slf4j.*;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.zip.*;

@Service
public class SnapshotStorage {
    private static final Logger log = LoggerFactory.getLogger(SnapshotStorage.class);
    private final IngestionProperties config;
    private final SourcePolicy policy;

    public SnapshotStorage(IngestionProperties config, SourcePolicy policy) {
        this.config = config;
        this.policy = policy;
    }

    public Path root(UUID id) {
        return config.storageRoot().toAbsolutePath().normalize().resolve(id.toString());
    }

    public Path file(UUID repo, String relative) {
        Path root = root(repo), path = root.resolve(relative).normalize();
        if (!path.startsWith(root)) throw ApiException.badRequest("Invalid source path.");
        return path;
    }

    public Path localSource(String value) throws IOException {
        Path allowed = config.importRoot().toRealPath();
        Path requested;
        try {
            requested = Path.of(value);
        } catch (InvalidPathException e) {
            throw ApiException.badRequest("Invalid directory path.");
        }
        Path source =
                (requested.isAbsolute() ? requested : allowed.resolve(requested)).toRealPath();
        if (!source.startsWith(allowed) || !Files.isDirectory(source))
            throw ApiException.badRequest("Choose a directory inside IMPORT_ROOT.");
        Path storage = config.storageRoot().toAbsolutePath().normalize();
        if (source.startsWith(storage))
            throw ApiException.badRequest("Managed storage cannot be imported.");
        return source;
    }

    public record Snapshot(List<CodeFile> files, int skipped, String fingerprint) {}

    private final class Collector {
        final RepositoryProject project;
        final List<CodeFile> files = new ArrayList<>();
        int visited, skipped;
        long total;

        Collector(RepositoryProject project) throws IOException {
            this.project = project;
            Files.createDirectories(root(project.id));
        }

        void visit() {
            if (++visited > config.maxFiles())
                throw ApiException.badRequest("Repository exceeds the entry limit.");
        }

        byte[] read(InputStream input, long limit) throws IOException {
            var output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                total += n;
                if (total > config.maxTotalBytes() || output.size() + (long) n > limit)
                    throw ApiException.badRequest("Repository exceeds configured size limits.");
                output.write(buffer, 0, n);
            }
            return output.toByteArray();
        }

        void accept(String relative, byte[] bytes) throws IOException {
            if (relative.length() > 1024)
                throw ApiException.badRequest("A source path is too long.");
            String text;
            try {
                text =
                        StandardCharsets.UTF_8
                                .newDecoder()
                                .decode(ByteBuffer.wrap(bytes))
                                .toString();
            } catch (CharacterCodingException e) {
                skipped++;
                return;
            }
            if (text.indexOf('\0') >= 0) {
                skipped++;
                return;
            }
            Path target = file(project.id, relative);
            Files.createDirectories(target.getParent());
            Files.write(target, bytes, StandardOpenOption.CREATE_NEW);
            CodeFile f = new CodeFile();
            f.repository = project;
            f.relativePath = relative;
            f.fileName = target.getFileName().toString();
            f.extension = policy.extension(relative);
            f.language = policy.language(relative);
            int slash = relative.lastIndexOf('/');
            f.parentDirectory = slash < 0 ? "" : relative.substring(0, slash);
            f.sizeBytes = bytes.length;
            f.lineCount = (int) text.lines().count();
            f.contentHash = hash(bytes);
            files.add(f);
        }

        Snapshot finish() {
            if (files.isEmpty())
                throw ApiException.badRequest("No supported UTF-8 source files were found.");
            files.sort(Comparator.comparing(f -> f.relativePath));
            StringBuilder signature = new StringBuilder();
            files.forEach(
                    f ->
                            signature
                                    .append(f.relativePath)
                                    .append('\0')
                                    .append(f.contentHash)
                                    .append('\n'));
            return new Snapshot(
                    files, skipped, hash(signature.toString().getBytes(StandardCharsets.UTF_8)));
        }
    }

    public Snapshot copyLocal(RepositoryProject project, Path source) throws IOException {
        Collector c = new Collector(project);
        Path storage = config.storageRoot().toAbsolutePath().normalize();
        Files.walkFileTree(
                source,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        c.visit();
                        return dir.toAbsolutePath().normalize().startsWith(storage)
                                        || (!dir.equals(source)
                                                && policy.ignored(dir.getFileName().toString()))
                                ? FileVisitResult.SKIP_SUBTREE
                                : FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path path, BasicFileAttributes attrs)
                            throws IOException {
                        c.visit();
                        if (!attrs.isRegularFile()
                                || Files.isSymbolicLink(path)
                                || policy.language(path.getFileName().toString()) == null) {
                            c.skipped++;
                            return FileVisitResult.CONTINUE;
                        }
                        if (attrs.size() > config.maxFileBytes())
                            throw ApiException.badRequest(
                                    "A source file exceeds the configured size limit.");
                        try (InputStream in =
                                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                            c.accept(
                                    source.relativize(path).toString().replace('\\', '/'),
                                    c.read(in, config.maxFileBytes()));
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
        return c.finish();
    }

    public Snapshot extractZip(RepositoryProject project, InputStream input) throws IOException {
        Collector c = new Collector(project);
        Set<String> seen = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                c.visit();
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/")
                        || name.contains(":")
                        || Arrays.asList(name.split("/")).contains(".."))
                    throw ApiException.badRequest("Archive contains an unsafe path.");
                Path normalized;
                try {
                    normalized = Path.of(name).normalize();
                } catch (InvalidPathException e) {
                    throw ApiException.badRequest("Archive contains an invalid path.");
                }
                String relative = normalized.toString().replace('\\', '/');
                if (relative.isBlank() || !seen.add(relative.toLowerCase(Locale.ROOT)))
                    throw ApiException.badRequest("Archive contains an empty or duplicate path.");
                boolean ignored = Arrays.stream(name.split("/")).anyMatch(policy::ignored);
                if (entry.isDirectory()) {
                    c.read(zip, config.maxTotalBytes());
                    continue;
                }
                // Even ignored entries are bounded while inflating: a skipped entry can still be a
                // ZIP bomb.
                if (ignored || policy.language(relative) == null) {
                    c.read(zip, config.maxTotalBytes());
                    c.skipped++;
                    continue;
                }
                c.accept(relative, c.read(zip, config.maxFileBytes()));
            }
        }
        return c.finish();
    }

    public void discard(UUID id) {
        Path directory = root(id);
        if (!Files.exists(directory)) return;
        try {
            Files.walkFileTree(
                    directory,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                                throws IOException {
                            Files.delete(file);
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult postVisitDirectory(Path dir, IOException error)
                                throws IOException {
                            if (error != null) throw error;
                            Files.delete(dir);
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            log.warn("Could not remove failed snapshot {}", id, e);
        }
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
