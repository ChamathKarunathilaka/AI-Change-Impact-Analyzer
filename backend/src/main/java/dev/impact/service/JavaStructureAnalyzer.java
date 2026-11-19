package dev.impact.service;

import com.github.javaparser.*;
import com.github.javaparser.ast.*;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.*;

import dev.impact.model.*;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Static structure only. Does not execute repository code or resolve build dependencies. */
@Component
public class JavaStructureAnalyzer {
    public static final String VERSION = "javaparser-3.28.2/structure-v1";
    private final SnapshotStorage storage;

    public JavaStructureAnalyzer(SnapshotStorage storage) {
        this.storage = storage;
    }

    public record Result(
            List<CodeType> types,
            List<CodeMethod> methods,
            List<CodeImport> imports,
            List<CodeRelationship> relationships,
            List<String> warnings,
            int javaFiles,
            int parsedFiles) {}

    private record Unit(CodeFile file, CompilationUnit ast) {}

    private record Decl(CodeType model, TypeDeclaration<?> ast, CompilationUnit unit) {}

    public Result analyze(UUID repositoryId, List<CodeFile> files) {
        List<String> warnings = new ArrayList<>();
        List<Unit> units = new ArrayList<>();
        Set<Path> roots = new LinkedHashSet<>();
        var configuration =
                new ParserConfiguration()
                        .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
        var parser = new JavaParser(configuration);
        int javaFiles = 0;
        for (CodeFile file : files) {
            if (!"java".equals(file.extension)) continue;
            javaFiles++;
            Path path = storage.file(repositoryId, file.relativePath);
            try {
                ParseResult<CompilationUnit> parsed = parser.parse(path);
                if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) {
                    warn(
                            warnings,
                            file.relativePath
                                    + ": parse failed; "
                                    + parsed.getProblems().stream()
                                            .findFirst()
                                            .map(Problem::getMessage)
                                            .orElse("unknown syntax error"));
                    continue;
                }
                CompilationUnit cu = parsed.getResult().orElseThrow();
                units.add(new Unit(file, cu));
                // A package declaration identifies a source root without assuming Maven layout.
                Path root = path.getParent();
                String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
                boolean matches = true;
                if (!pkg.isEmpty()) {
                    String[] parts = pkg.split("\\.");
                    for (int i = parts.length - 1; i >= 0; i--) {
                        if (root == null
                                || root.getFileName() == null
                                || !root.getFileName().toString().equals(parts[i])) {
                            matches = false;
                            break;
                        }
                        root = root.getParent();
                    }
                }
                if (matches && root != null && root.startsWith(storage.root(repositoryId)))
                    roots.add(root);
                else
                    warn(
                            warnings,
                            file.relativePath
                                    + ": package does not match directory layout; symbol resolution"
                                    + " may be incomplete.");
            } catch (IOException | RuntimeException e) {
                warn(
                        warnings,
                        file.relativePath
                                + ": unable to parse source ("
                                + e.getClass().getSimpleName()
                                + ").");
            }
        }
        var solver = new CombinedTypeSolver();
        roots.forEach(root -> solver.add(new JavaParserTypeSolver(root, configuration)));
        solver.add(
                new ReflectionTypeSolver(
                        true)); // JDK only; never leak analyzer application dependencies into the
                                // result.
        var resolver = new JavaSymbolSolver(solver);
        units.forEach(u -> u.ast.setData(Node.SYMBOL_RESOLVER_KEY, resolver));

        List<Decl> declarations = new ArrayList<>();
        List<CodeType> types = new ArrayList<>();
        List<CodeMethod> methods = new ArrayList<>();
        List<CodeImport> imports = new ArrayList<>();
        Map<String, List<CodeType>> index = new HashMap<>();
        for (Unit unit : units) {
            for (var imp : unit.ast.getImports()) {
                CodeImport model = new CodeImport();
                model.repositoryId = repositoryId;
                model.file = unit.file;
                model.name = imp.getNameAsString();
                model.staticImport = imp.isStatic();
                model.wildcard = imp.isAsterisk();
                model.lineNumber = line(imp);
                imports.add(model);
            }
            for (TypeDeclaration<?> type : unit.ast.findAll(TypeDeclaration.class)) {
                Optional<String> name = type.getFullyQualifiedName();
                if (name.isEmpty() || insideAnonymous(type)) {
                    warn(
                            warnings,
                            unit.file.relativePath
                                    + ":"
                                    + line(type)
                                    + ": local/anonymous type omitted.");
                    continue;
                }
                CodeType model = new CodeType();
                model.repositoryId = repositoryId;
                model.file = unit.file;
                model.qualifiedName = name.get();
                model.name = type.getNameAsString();
                model.kind =
                        type instanceof ClassOrInterfaceDeclaration c
                                ? c.isInterface() ? "INTERFACE" : "CLASS"
                                : type instanceof EnumDeclaration
                                        ? "ENUM"
                                        : type instanceof RecordDeclaration
                                                ? "RECORD"
                                                : "ANNOTATION";
                model.startLine = line(type);
                model.endLine = endLine(type);
                types.add(model);
                index.computeIfAbsent(model.qualifiedName, k -> new ArrayList<>()).add(model);
                declarations.add(new Decl(model, type, unit.ast));
                for (BodyDeclaration<?> member : type.getMembers()) {
                    if (member instanceof CallableDeclaration<?> callable) {
                        CodeMethod method = new CodeMethod();
                        method.repositoryId = repositoryId;
                        method.owner = model;
                        method.name = callable.getNameAsString();
                        method.signature = clip(callable.getSignature().asString(), 4000);
                        method.returnType =
                                callable instanceof MethodDeclaration m
                                        ? clip(m.getTypeAsString(), 2048)
                                        : "";
                        method.constructor = callable instanceof ConstructorDeclaration;
                        method.startLine = line(member);
                        method.endLine = endLine(member);
                        methods.add(method);
                    }
                }
            }
        }
        index.forEach(
                (name, matches) -> {
                    if (matches.size() > 1)
                        warn(
                                warnings,
                                "Ambiguous qualified type "
                                        + name
                                        + " occurs in multiple files; references to it are not"
                                        + " linked.");
                });
        List<CodeRelationship> relationships = new ArrayList<>();
        for (Decl decl : declarations) {
            for (var imp : decl.unit.getImports()) {
                String target = imp.getNameAsString();
                if (imp.isStatic() && !imp.isAsterisk())
                    target = target.substring(0, Math.max(0, target.lastIndexOf('.')));
                // A wildcard import declares a namespace, not a dependency on every class in it.
                if (imp.isAsterisk() && !imp.isStatic()) target += ".*";
                add(
                        relationships,
                        index,
                        decl.model,
                        target,
                        "IMPORT",
                        line(imp),
                        imp.toString().trim(),
                        "DECLARED");
            }
            if (decl.ast instanceof ClassOrInterfaceDeclaration c) {
                c.getExtendedTypes()
                        .forEach(t -> typeEdge(relationships, index, decl.model, t, "EXTENDS"));
                c.getImplementedTypes()
                        .forEach(t -> typeEdge(relationships, index, decl.model, t, "IMPLEMENTS"));
            } else if (decl.ast instanceof EnumDeclaration e) {
                e.getImplementedTypes()
                        .forEach(t -> typeEdge(relationships, index, decl.model, t, "IMPLEMENTS"));
            } else if (decl.ast instanceof RecordDeclaration r) {
                r.getImplementedTypes()
                        .forEach(t -> typeEdge(relationships, index, decl.model, t, "IMPLEMENTS"));
            }
            for (ClassOrInterfaceType t : decl.ast.findAll(ClassOrInterfaceType.class)) {
                if (owner(t) != decl.ast || insideAnonymous(t)) continue;
                typeEdge(relationships, index, decl.model, t, "TYPE_USE");
            }
            for (MethodCallExpr call : decl.ast.findAll(MethodCallExpr.class)) {
                if (owner(call) != decl.ast || insideAnonymous(call)) continue;
                try {
                    var resolved = call.resolve();
                    add(
                            relationships,
                            index,
                            decl.model,
                            resolved.declaringType().getQualifiedName(),
                            "CALL",
                            line(call),
                            resolved.getQualifiedSignature(),
                            "RESOLVED");
                } catch (RuntimeException | StackOverflowError e) {
                    add(
                            relationships,
                            index,
                            decl.model,
                            call.getNameAsString(),
                            "CALL",
                            line(call),
                            call.toString(),
                            "UNRESOLVED");
                }
            }
            for (ObjectCreationExpr creation : decl.ast.findAll(ObjectCreationExpr.class)) {
                if (owner(creation) != decl.ast || insideAnonymous(creation)) continue;
                try {
                    var resolved = creation.resolve();
                    add(
                            relationships,
                            index,
                            decl.model,
                            resolved.declaringType().getQualifiedName(),
                            "CONSTRUCT",
                            line(creation),
                            resolved.getQualifiedSignature(),
                            "RESOLVED");
                } catch (RuntimeException | StackOverflowError e) {
                    add(
                            relationships,
                            index,
                            decl.model,
                            creation.getTypeAsString(),
                            "CONSTRUCT",
                            line(creation),
                            creation.toString(),
                            "UNRESOLVED");
                }
            }
        }
        return new Result(
                types, methods, imports, relationships, warnings, javaFiles, units.size());
    }

    private static void typeEdge(
            List<CodeRelationship> edges,
            Map<String, List<CodeType>> index,
            CodeType source,
            ClassOrInterfaceType type,
            String kind) {
        try {
            var resolved = type.resolve();
            if (resolved.isReferenceType())
                add(
                        edges,
                        index,
                        source,
                        resolved.asReferenceType().getQualifiedName(),
                        kind,
                        line(type),
                        type.toString(),
                        "RESOLVED");
        } catch (RuntimeException | StackOverflowError e) {
            add(
                    edges,
                    index,
                    source,
                    type.getNameWithScope(),
                    kind,
                    line(type),
                    type.toString(),
                    "UNRESOLVED");
        }
    }

    private static void add(
            List<CodeRelationship> edges,
            Map<String, List<CodeType>> index,
            CodeType source,
            String target,
            String kind,
            int line,
            String evidence,
            String resolution) {
        if (edges.size() >= 200000)
            throw dev.impact.exception.ApiException.badRequest(
                    "Analysis exceeds 200,000 relationships. Import a smaller repository.");
        CodeRelationship r = new CodeRelationship();
        r.repositoryId = source.repositoryId;
        r.source = source;
        List<CodeType> candidates = index.getOrDefault(target, List.of());
        if (!resolution.equals("UNRESOLVED") && candidates.size() == 1) {
            r.target = candidates.getFirst();
            r.resolution = "INTERNAL";
        } else
            r.resolution =
                    candidates.size() > 1
                            ? "AMBIGUOUS"
                            : resolution.equals("RESOLVED") ? "EXTERNAL" : resolution;
        r.targetName = clip(target, 2048);
        r.kind = kind;
        r.lineNumber = line;
        r.evidence = clip(evidence, 4000);
        edges.add(r);
    }

    private static TypeDeclaration<?> owner(Node node) {
        Node parent = node.getParentNode().orElse(null);
        while (parent != null) {
            if (parent instanceof TypeDeclaration<?> type) return type;
            parent = parent.getParentNode().orElse(null);
        }
        return null;
    }

    private static boolean insideAnonymous(Node node) {
        Node parent = node.getParentNode().orElse(null);
        while (parent != null) {
            if (parent instanceof ObjectCreationExpr e && e.getAnonymousClassBody().isPresent())
                return true;
            if (parent instanceof EnumConstantDeclaration e && !e.getClassBody().isEmpty())
                return true;
            parent = parent.getParentNode().orElse(null);
        }
        return false;
    }

    private static int line(Node n) {
        return n.getBegin().map(p -> p.line).orElse(0);
    }

    private static int endLine(Node n) {
        return n.getEnd().map(p -> p.line).orElse(0);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void warn(List<String> warnings, String message) {
        if (warnings.size() < 200) warnings.add(clip(message, 1000));
    }
}
