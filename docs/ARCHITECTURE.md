# Architecture

```mermaid
flowchart LR
    UI[React dashboard and explorer] --> API[REST controllers and DTOs]
    API --> Import[RepositoryService]
    API --> Explorer[ExplorerService]
    API --> Analysis[AnalysisService]
    API --> Changes[ChangeRequestService]
    API --> Impact[ImpactAnalysisService]
    API --> AI[AIReasoningService]
    Import --> Storage[SnapshotStorage and SourcePolicy]
    Import --> Persistence[ImportPersistence]
    Explorer --> Storage
    Analysis --> Parser[JavaStructureAnalyzer]
    Parser --> Storage
    Persistence --> DB[(JPA: H2 or PostgreSQL)]
    Explorer --> DB
    Analysis --> DB
    Changes --> DB
    Impact --> Engine[ImpactEngine]
    Impact --> Git[GitHistoryService / JGit]
    Impact --> DB
    AI --> Collector[AIContextBuilder]
    AI --> Prompts[AIPromptBuilder]
    AI --> Provider[AIProvider / Anthropic HTTP adapter]
    AI --> Validation[AIResponseValidator]
    AI --> DB
    Collector --> DB
```

Controllers validate HTTP inputs and delegate. Services implement use cases, repositories handle database access, and DTOs define the API contract. JPA entities never leave controllers. The frontend uses same-origin `/api` calls through Vite's development proxy and renders source as escaped text.

## Import lifecycle

1. Validate the source and name; create an `IMPORTING` record.
2. Copy source into a UUID-scoped directory under managed storage. Central policy excludes generated directories and maps supported extensions to languages. Local path imports must resolve inside `IMPORT_ROOT`; symlinks are not followed. ZIP extraction validates names, duplicate paths, file count and inflated-byte limits, including ignored entries.
3. Decode supported source as UTF-8, reject binary text, compute metadata/content hashes, and fingerprint the sorted source snapshot.
4. Reject a duplicate fingerprint, or atomically save files and transition to `READY`. A unique constraint handles concurrent duplicates.
5. On failure, roll back file metadata, remove the partial snapshot and persist `FAILED` with a useful message. A hard process crash is outside this compensating cleanup and requires manual recovery in this version.

The managed copy makes subsequent reads independent of edits to the original repository. This is an import snapshot, not a filesystem watcher. Metadata and analysis reference the same bytes.

## Entities

| Entity / table | Purpose |
| --- | --- |
| `RepositoryProject` / `repository_project` | Name, original source, imported time, lifecycle status, source fingerprint, counts and failure message |
| `CodeFile` / `code_file` | Repository foreign key, unique relative path per repository, language, byte/line counts and content hash |
| `CodeType` / `code_type` | File foreign key, repository ID, qualified name, class/interface/enum/record/annotation kind and source range |
| `CodeMethod` / `code_method` | Type foreign key, repository ID, signature, constructor flag, return type and source range |
| `CodeImport` / `code_import` | File foreign key and import declaration, including wildcard/static flags |
| `CodeRelationship` / `code_relationship` | Source type foreign key, optional target type foreign key, kind, resolution, evidence and line number |
| `AnalysisSnapshot` / `analysis_snapshot` | One summary per repository, analyzer version/time, counts, status and bounded JSON diagnostics |
| `ChangeRequest` / `change_request` | Repository-scoped request and bounded candidate JSON |
| `ImpactAnalysis` / `impact_analysis` | Saved deterministic result with optional bounded Git evidence JSON |
| `AIReasoning` / `ai_reasoning` | Per-attempt status, provider/model, bounded structured result, context counts, failure information and timestamps, linked to a deterministic impact snapshot |

Interfaces share the `CodeType` entity with a `kind` discriminator. File dependencies are derived by aggregating internal type relationships, avoiding a redundant persisted graph. Repository IDs on analysis rows support scoped queries and replacement. Foreign keys protect file/type/method/relationship associations; repository IDs on analysis summaries and rows are scalar scope fields managed by the service.

## Java analysis

Parsing first discovers compilation units and package layouts. Source roots are inferred from package declarations, so Maven, Gradle and conventional plain Java layouts work. A second pass attaches JavaParser's symbol solver using those roots and JDK reflection types. There is no dependency download, repository compilation or code execution.

The analyzer extracts named types and directly declared methods, then records imports, inheritance, type references and resolvable calls. It distinguishes confirmed internal targets from external, unresolved, declared-only and ambiguous references. Parse failures do not discard successfully analyzed files. Multiple declarations with the same qualified name are never linked arbitrarily.

`AnalysisService` holds a database row lock on the repository during analysis and replaces saved structure in one transaction. A failure leaves the previous analysis intact. Repeated analysis requests reuse the existing version unless forced. Results are persisted in normalized rows; opening the UI only reads those rows. Timestamps use microsecond precision to match both databases.

## Extension points

`AIReasoningService` and `AIProvider` isolate the application workflow from the Anthropic HTTP adapter. A future analysis-job layer can call the same parser and persistence use case. Incremental analysis would use file hashes and stable logical symbol keys; current forced reanalysis intentionally replaces generated analysis IDs. Additional language analyzers can be introduced when their requirements are known.

## Optional Git-history evidence

`GitHistoryService` uses JGit directly and reads `.git` from the original local import directory. Source ingestion still excludes `.git`; ZIP imports and local directories without Git return an explicit unavailable status. A new local import stores its HEAD hash in `RepositoryProject.gitHead`, so later scans stay anchored to the imported commit. Existing imports without that field use their current source HEAD. Git objects are not stored in the database. Loss of the original source or anchored commit makes Git evidence unavailable without affecting the managed source snapshot.

Commit reads have configured limits for commits, changed files per commit, co-change rows, recent commit references, and a best-effort deadline. A first-parent tree diff is used for merge commits. JGit rename detection helps follow an imported file across names within the inspected window. Co-change strength is shared commits divided by target-file commits in that window. `ImpactAnalysisService` first calls the unchanged `ImpactEngine`, then attaches `GitEvidence` to its items and saves the bounded result JSON. Structural relationships and history remain separate in the DTO. Historical co-change is supporting context and never creates or promotes an impact category.

## Optional AI reasoning

The reasoning pipeline runs after a deterministic impact snapshot has been saved:

```mermaid
flowchart LR
    Request[Saved change request] --> Candidates[Deterministic candidates]
    Candidates --> Structure[JavaParser relationships]
    Structure --> Impact[ImpactEngine result]
    Impact --> History[Optional JGit history]
    History --> Context[Bounded evidence with IDs]
    Context --> Anthropic[Anthropic Messages API]
    Anthropic --> Check[Structured report and evidence validation]
    Check --> Saved[(AIReasoning attempt)]
```

`AIContextBuilder` selects a deterministic subset of the saved change candidates, impact items, relationship paths and source locations, and any available Git summaries. It caps item counts, commit counts, string lengths and total prompt characters. Evidence IDs give the model a finite set of references to cite. Git entries are labeled historical: shared commits show correlation, not a structural dependency. The complete source tree and unlimited history are never put in a prompt.

`AIPromptBuilder` asks for developer review, risks, tests and uncertainty based only on supplied evidence. It prohibits invented files, methods, graph edges and commits. The model cannot change the persisted deterministic impact result. `AIResponseValidator` checks the JSON shape, required fields, size, supported values and every evidence reference against the supplied IDs before saving the structured report. This validation reduces unsupported citations; it cannot prove that a model's explanation is correct.

`AIProvider` is implemented by an Anthropic Messages API adapter using Java's HTTP client. The call is synchronous and bounded by timeout, input, output-token and response-size settings. `AIReasoning` is created as `RUNNING` for the current impact snapshot and finished as `COMPLETED`, `DISABLED`, `NOT_CONFIGURED`, or `FAILED`. The latest attempt for the latest impact snapshot is returned by GET. Provider failures, malformed JSON and unsupported evidence references only affect that attempt; the deterministic result remains readable. An interrupted backend process may leave a `RUNNING` row until another attempt is started.

The database stores the bounded structured report, provider/model, timestamps, safe failure details, a provider request ID where available, and context metadata. It does not store API keys, full prompt text or raw provider responses. Logs omit secrets and full evidence payloads. AI is disabled by default; an operator supplies `ANTHROPIC_API_KEY` through the backend environment. When enabled, names, paths, change descriptions and limited Git metadata are sent to Anthropic, so repository data should be assessed before use.

## Dependency choices

- [Spring Boot 3.5](https://docs.spring.io/spring-boot/3.5/system-requirements.html): web, validation and JPA with Java 21.
- [JavaParser with Symbol Solver](https://github.com/javaparser/javaparser): actual Java syntax and declaration resolution instead of regular-expression parsing.
- [Vite](https://vite.dev/guide/) with React and TypeScript: a small frontend build toolchain. No routing library or graph library is necessary for the current single-workspace UI.
- H2 supports a setup-free persistent local start; the PostgreSQL driver supports the preferred external database.
- [Eclipse JGit](https://projects.eclipse.org/projects/technology.jgit): read-only Git commit, diff, rename, and co-change inspection without shelling out to Git.
- Java `HttpClient`: bounded outbound [Anthropic Messages API](https://platform.claude.com/docs/en/api/messages/create) call without a shell client or provider SDK dependency.
