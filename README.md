# AI Change Impact Analyzer

A Java/Spring Boot and React application for importing source snapshots, browsing code, analyzing Java structure, and producing deterministic change-impact evidence. JGit adds optional historical evidence. An optional Anthropic layer explains the saved evidence and recommends developer review; deterministic analysis remains responsible for impact categories. The frontend includes an impact report with a Java structure graph, Git history, and saved AI reports.

## Run locally

Requirements: JDK 21, Maven 3.9+, and Node 20.19+ or 22.12+ (validated with Node 24). Install dependencies once with `npm ci` in `frontend`.

In one terminal:

```sh
cd backend
mvn spring-boot:run
```

In another:

```sh
cd frontend
npm ci
npm run dev
```

Open the URL printed by Vite (normally http://127.0.0.1:5173). The API defaults to http://127.0.0.1:8080/api. Vite proxies `/api` to the backend; no separate CORS setup is needed. Health: `GET /api/health`.

The default database is **persistent, file-backed H2**, stored in `backend/data/impact`. Source snapshots are stored in `backend/data/repositories`. Both survive restarts and are Git-ignored. PostgreSQL is supported and validated; see below. Launch the backend from `backend` so the documented relative defaults apply.

If the default ports are occupied, use these PowerShell commands in separate terminals:

```powershell
# Backend terminal, from backend/
$env:SERVER_PORT = '18080'
mvn spring-boot:run
```

```powershell
# Frontend terminal, from frontend/
$env:API_PROXY_TARGET = 'http://127.0.0.1:18080'
npm run dev -- --port 15173
```

## Try it

1. Import a ZIP archive, or choose **Local directory** and enter `examples/sample-repository` with a repository name. Local paths are relative to `IMPORT_ROOT`, which defaults to this project's root.
2. Select **Explore**. Browse the tree, navigate using breadcrumbs, search paths, and view source in bounded pages. The viewer is read only.
3. Select **Analyze Java**. Choose a type to inspect its methods, outgoing dependencies, or incoming dependents. **View source** opens its file.
4. Reopen the repository to read the saved analysis. **Reanalyze** explicitly replaces it. Reading any explorer or analysis endpoint does not trigger parsing.
5. Select **Changes & impact**, create a request, review candidates, and run deterministic impact analysis. The dashboard shows categories, warnings, evidence paths, and a Java structure graph with returned impact items highlighted.
6. Review Git history for local imports with accessible `.git` metadata. ZIP imports show an unavailable status. Optionally enable Anthropic and select **Generate AI Report** after saving impact analysis. The dashboard displays the structured report or the backend's disabled, missing-key, or failure status. See [AI setup](#optional-anthropic-reasoning) and the [API reference](docs/API.md).

The small sample demonstrates `OrderController → OrderService → OrderRepository` and `InMemoryOrderRepository → OrderRepository (IMPLEMENTS)`. It is source input for the analyzer, not another runnable application.

You can also download [Spring Petclinic](https://github.com/spring-projects/spring-petclinic) as a ZIP and import it. Its dependencies do not need to be installed, and its code is never executed.

## PostgreSQL

The optional Compose file starts only a local database. It is not a production deployment.

```powershell
# From the project root; retain this password for later runs.
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
docker compose up -d

$env:DB_URL = 'jdbc:postgresql://127.0.0.1:5433/impact'
$env:DB_USERNAME = 'impact'
$env:DB_PASSWORD = $env:POSTGRES_PASSWORD
cd backend
mvn spring-boot:run
```

Alternatively copy `.env.example` to `.env`, fill in the database password for Compose, and export matching `DB_*` variables for Spring Boot. Spring Boot does not load the root `.env` automatically. The Compose database uses a named volume. Restarting Compose preserves data. H2 and PostgreSQL hold independent application datasets; switching backends does not migrate them.

## Configuration

| Variable/property | Default | Purpose |
| --- | --- | --- |
| `SERVER_ADDRESS` | `127.0.0.1` | Bind API to the local machine |
| `SERVER_PORT` | `8080` | API port |
| `DB_URL` | `jdbc:h2:file:./data/impact;AUTO_SERVER=TRUE` | JDBC URL |
| `DB_USERNAME`, `DB_PASSWORD` | H2 local defaults | Database credentials |
| `STORAGE_ROOT` | `backend/data/repositories` when launched as documented | Managed snapshot directory; use an absolute path for overrides |
| `IMPORT_ROOT` | Project root | Local directory import boundary; use an absolute path |
| `API_PROXY_TARGET` | `http://127.0.0.1:8080` | Vite proxy target, shell or `frontend/.env` |
| `impact.ignored-directories` | See `application.yml` | Central directory exclusion list |
| `impact.max-files` | `10000` | Maximum visited entries per import |
| `impact.max-file-bytes` | `2097152` | Maximum individual source file size (2 MiB) |
| `impact.max-total-bytes` | `104857600` | Maximum accepted local source bytes / inflated ZIP bytes (100 MiB) |
| `GIT_MAX_COMMITS` | `200` | Maximum recent commits inspected per Git request/impact run |
| `GIT_MAX_FILES_PER_COMMIT` | `200` | Maximum changed files retained per commit |
| `GIT_MAX_COCHANGE_FILES` | `50` | Maximum co-change entries returned |
| `GIT_MAX_RECENT_COMMITS` | `5` | Maximum commit references in each evidence summary |
| `GIT_TIMEOUT_MILLIS` | `5000` | Best-effort Git scan deadline |
| `AI_ENABLED` | `false` | Enable outbound Anthropic requests; a key is also required |
| `ANTHROPIC_API_KEY` | unset | Anthropic API credential; supply through the backend process environment |
| `ANTHROPIC_MODEL` | `claude-sonnet-4-6` | Anthropic model ID for AI reasoning |
| `AI_TIMEOUT_MILLIS` | `60000` | Maximum provider request duration |
| `AI_MAX_INPUT_CHARS` | `32000` | Maximum combined prompt length |
| `AI_MAX_IMPACTS` | `30` | Maximum impact items in AI evidence |
| `AI_MAX_COMMITS_PER_IMPACT` | `5` | Maximum historical commits selected per impact |
| `AI_MAX_OUTPUT_TOKENS` | `4096` | Anthropic output token ceiling |
| `AI_MAX_RESPONSE_CHARS` | `20000` | Maximum accepted model text length |

Spring configuration properties can also be supplied as command-line arguments or Spring environment variables, e.g. `IMPACT_MAX_FILES`. Multipart defaults are 50 MB per upload, 51 MB per request. Standard Spring multipart properties override them.

## Optional Anthropic reasoning

AI is disabled by default. To enable it for a backend process, set `AI_ENABLED=true` and `ANTHROPIC_API_KEY` in that process's environment before starting Spring Boot. In PowerShell, this reads the key without putting its value in command history:

```powershell
$secret = Read-Host 'Anthropic API key' -AsSecureString
$env:ANTHROPIC_API_KEY = [System.Net.NetworkCredential]::new('', $secret).Password
Remove-Variable secret
$env:AI_ENABLED = 'true'
cd backend
mvn spring-boot:run
```

Set `ANTHROPIC_MODEL` only if you need a different model. The root `.env.example` is for PostgreSQL Compose; Spring Boot does not load it automatically. Never commit an actual API key. The backend sends a bounded package of the change description, candidates, structural impact evidence, and available Git history to Anthropic. Review those data-sharing implications before enabling AI for a repository containing sensitive names, paths, commit messages, or request text. The application does not submit entire repository files or the dependency graph to the model.

First create a change request and run its deterministic impact endpoint. Then `POST /api/repositories/{repo}/changes/{change}/impact/ai` to generate a report, and `GET` the same path to retrieve the latest AI attempt for the latest deterministic impact snapshot. With AI disabled or the key missing, POST returns `DISABLED` or `NOT_CONFIGURED`; it does not call Anthropic. Provider and validation failures return `FAILED` with a bounded failure code/message. These states leave the deterministic impact result available. The AI report is a review aid, not a claim that a component is broken.

## Implemented features

| Step | Result |
| --- | --- |
| 1 | Spring Boot REST API, React/TypeScript dashboard, environment configuration, database access, health endpoint, validation and Problem Detail errors |
| 2 | Local directory and ZIP imports, immutable managed snapshots, repository records/status, recursive scanning, central exclusion rules, file metadata, SHA-256 duplicate detection, failed-import diagnostics |
| 3 | Repository selection, directory tree/navigation, breadcrumbs, case-insensitive literal path search, paginated file listing, read-only line-numbered source viewer, loading/error states |
| 4 | Java AST analysis, types/interfaces/records/enums, methods and constructors, imports, extends/implements, type uses, resolvable calls, reverse dependencies, persistent analysis, class/file graph APIs, structure inspection UI |
| 5 | Repository-scoped change requests and deterministic name/token candidate matching with explanations |
| 6 | Bounded deterministic impact traversal, structural paths/evidence, review categories, and saved impact snapshots |
| 7A | Optional JGit commit/file history, co-change evidence, and bounded historical context attached after deterministic impact analysis |
| 8 | Optional evidence-grounded Anthropic reasoning, structured report validation, and persisted AI attempts for saved impact snapshots |
| 9 | Backend contract, workflow and failure validation across 52 automated tests; frontend build and browser validation |
| 10A–10B | Frontend change-request workflow and impact report with category filters, Java structure graph with impact overlay, Git history/co-changes, and structured AI report states |

See [API reference](docs/API.md), [architecture and entities](docs/ARCHITECTURE.md), [validation results](docs/VALIDATION.md), and [file inventory](docs/FILES.md).

## Tests and builds

```sh
cd backend
mvn test
mvn package
```

```sh
cd frontend
npm ci
npm run build
```

The latest recorded backend package run passed 52 tests. They cover health, REST validation/errors, local and ZIP imports, source exploration, Java analysis, isolated JGit histories, and AI behavior without a live Anthropic request. Git tests create their own temporary repositories. Tests use isolated temporary directories and in-memory databases. Step 10B changed frontend and documentation only; its TypeScript check, production build and browser workflows passed. See [VALIDATION.md](docs/VALIDATION.md) for details.

The final application was also exercised in a headless Chromium browser, against real Spring Petclinic source, and against an isolated PostgreSQL 17 instance. Detailed counts and constraints are in [VALIDATION.md](docs/VALIDATION.md).

## Scope and limitations

- This is a local, single-user development tool. There is no authentication, authorization, or hosted multi-user isolation. The backend binds to loopback by default. Local import paths are checked against `IMPORT_ROOT`; snapshots are never exposed as arbitrary filesystem paths.
- Only supported UTF-8 source extensions are imported. Binary/non-UTF-8 files and unsupported extensions are skipped; configuration files, Markdown and images are not part of the source tree. Oversized relevant files reject the import. ZIP is the only archive format. Local symlinks are not followed; ZIP traversal and duplicate paths are rejected.
- Duplicate detection hashes the sorted relative paths and contents of supported files. A renamed ZIP wrapper directory changes the snapshot identity. Failed imports remain visible as `FAILED`; staging files are cleaned up. An abrupt process termination may leave an `IMPORTING` record or orphan snapshot; automatic recovery/deletion is not implemented.
- Analysis supports Java 21 syntax using JavaParser. It resolves against inferred source roots and JDK types, without loading Maven/Gradle dependencies or executing builds. Missing framework libraries, generated code and unsupported syntax reduce resolution. A `PARTIAL` result still exposes successfully extracted structure and its diagnostics.
- Graphs contain only unambiguously linked internal types; external, declared-only and unresolved references remain in relationship APIs. Calls describe static declarations, not runtime dispatch, dependency injection wiring, reflection, or actual execution. The deterministic impact engine traverses saved internal relationships; its categories indicate potential review scope, not confirmed breakage.
- Local/anonymous types, anonymous bodies, implicit/generated methods, compact record constructors, method references and annotation dependencies are not fully modeled. Nested named types and overloaded declared methods are supported. Imports are file-level declarations; the relationship view associates them with each named type in that file, even if unused.
- Imports and analysis run synchronously. Parsing is bounded by import limits and a 200,000-relationship cap, but there is no background job queue or timeout. Trees and analysis lists/graphs are returned as full bounded-snapshot collections; very large repositories need server pagination and analysis jobs later. Source responses default to 200 lines, with at most 500; a single long line is bounded by the configured source-file size limit.
- Database tables are created/updated by Hibernate for this foundation. Versioned migrations, backup/restore, durable import recovery and deployment hardening are future operational work. Back up both the database and managed snapshots together.
- The dashboard visualizes the saved Java class/file structure graph with returned impact items overlaid. Its edges are repository-wide static relationships, not a change-specific impact graph. The view caps visible nodes for readability and labels omissions; impact paths and evidence remain available in the result cards. No graph editor or graph-layout library is included.
- Git history is optional and read from the original local source; `.git` remains excluded from managed source snapshots and ZIP imports have no Git history. New local imports record HEAD and analyze that commit even if the source later moves. Older imports without a recorded HEAD use the current HEAD. If the original source or Git objects become unavailable, structural analysis and impact results still work. Uncommitted source changes are not represented by commit history.
- JGit inspects a bounded recent window and first-parent diff for merge commits. Rename detection follows a file within that window; deleted files appear in commit changes but have no file-history endpoint unless they are in the imported snapshot. Changed-file caps can omit evidence, and the timeout is checked between Git operations. Co-change is historical correlation, never a verified dependency or reason to promote an impact category.
- AI only explains a bounded subset of saved evidence. Its output can be incomplete or mistaken even after schema and evidence-reference checks. An evidence ID confirms that a supplied item exists; it does not prove the model's interpretation. Git co-change remains historical correlation. AI never adds graph edges or changes deterministic impact categories.
- AI runs synchronously over HTTPS when enabled and keyed. Timeouts, rate limits, provider failures, malformed output, and unsupported evidence references are recorded as failed AI attempts; the saved deterministic result remains available. The AI result stores a structured report and context counts, not the full prompt or API key. A process interrupted during a provider call can leave a `RUNNING` attempt until a later run creates a new one.

## What remains

Production deployment work remains: application containers, CI/CD, versioned database migrations, operational logging, recovery, and deployment hardening. Live Anthropic output still needs validation with an authorized configured key. The dashboard can display persisted AI reports, but no live provider call was made during Step 10B.

No Git commit or GitHub push was made.
