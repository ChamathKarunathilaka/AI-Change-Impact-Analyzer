# Validation record

Validated on Windows with JDK 21.0.10, Maven 3.9.12, Node 24.13.1 and npm 11.8.0. The workspace was initially empty. No existing project files were replaced, and no commit or push was made.

## Stage checks

| Stage | Backend | Frontend / live API |
| --- | --- | --- |
| 1 | Compilation and health integration test passed | Production build passed; Vite proxy returned backend `UP` |
| 2 | Local/ZIP ingestion, exclusions, metadata, duplicate handling, archive traversal and inflated-size checks passed | Build passed; imported the analyzer's own Java source through Vite's `/api` proxy and read paginated metadata |
| 3 | Directory navigation, literal search, source paging, scope checks and immutable snapshot test passed | Build passed; live tree and source chunk requests through Vite succeeded |
| 4 | Structure, inheritance, resolved calls, overloads, nested ownership, ambiguity, parse failures and cached/replaced results passed | Build passed; real Petclinic import/analysis, PostgreSQL validation and Chromium browser workflow passed |

Final `mvn package` completed with **10 tests, 0 failures, 0 errors**. Final `npm run build` completed successfully. Tests use separate in-memory H2 databases and temporary storage; they do not alter saved development imports.

## Automated backend tests

| File | Tests | Coverage |
| --- | ---: | --- |
| `FoundationTest` | 1 | Health endpoint and application boot |
| `IngestionTest` | 4 | Local import metadata/parent ID, generated-directory exclusions, duplicate snapshots, ZIP import, traversal rejection, failed records, missing/empty/out-of-root sources, inflated-byte limit even for ignored files |
| `ExplorerTest` | 1 | Tree/directory navigation, case-insensitive literal search, `%` escaping, snapshot independence from original edits, page boundaries, invalid limits, repository-scoped access |
| `AnalysisTest` | 2 | Interface implementation, inheritance, typed calls, overloads, constructors, nested method ownership, file/class edges, imports, unresolved calls, malformed source, duplicate qualified names, wildcard semantics, caching and forced replacement |
| `ApiContractTest` | 2 | Problem Details, invalid JSON fields/UUIDs/pagination, missing resources and missing multipart parameters |

Integration checks exposed and fixed incorrect lazy-proxy ID access in file metadata and nanosecond-to-microsecond timestamp rounding. Browser validation exposed and fixed reselecting an already-open source file.

## Real repository: Spring Petclinic

Source: [spring-projects/spring-petclinic](https://github.com/spring-projects/spring-petclinic), `main` ZIP downloaded on 2026-09-25. Archive SHA-256:

```text
264e874ddf653d5b36bdc158b953cae80d182b1b31012b3713a39e1c1f6c519b
```

| Measurement | Result |
| --- | ---: |
| Imported source files | 74 |
| Skipped files | 58 |
| Java files / successfully parsed | 50 / 50 |
| Named types | 50 |
| Declared methods/constructors | 190 |
| Relationship occurrences | 2,923 |
| Unresolved/ambiguous occurrences | 1,238 |
| Internal class graph nodes / edges | 50 / 124 |
| Internal file graph edges | 118 |

These counts matched on file-backed H2 and PostgreSQL 17. The status is `PARTIAL`, not a claim of complete dependency coverage. The analyzer does not load Petclinic's framework/test dependency JARs, so missing types and calls remain visible as unresolved references. No Petclinic build or code execution was performed.

## PostgreSQL checks

An isolated temporary PostgreSQL 17 container was used on port 15432 with a generated password. The API ran on 18081 against it. Verified schema creation, ZIP import, persisted classes/relationships, both graph levels, restart persistence, and forced transactional replacement with the same result counts. Existing databases were not reused. The validation container is temporary; the provided Compose setup instead uses a persistent named volume.

## Browser and frontend/backend communication

The local development app was checked in headless Chromium at 1440px and 390px widths. Verified backend health, a successful four-file local import through the form, repository selection, path search, source display, next/previous source pages, root breadcrumb navigation, saved analysis, method/relationship inspection, switching to dependents, returning to source, and no horizontal page overflow or JavaScript page errors.

Development ports 18080 and 15173 were used because this machine already had services on 8080 and 5173. No unrelated services were stopped. The default ports remain configurable.

## Limits of validation

No load/performance benchmark, hosted security assessment, crash-recovery test, or production deployment was performed. The browser check is a local smoke check, not a committed cross-browser test suite. The PostgreSQL check is a live integration validation, not a Testcontainers test dependency. See README for analysis coverage and operational limitations.

## Git-history evidence validation (2026-10-03)

The earlier sections record the original Steps 1–4 validation. A later backend change added JGit history and impact-evidence enrichment. `GitHistoryTest` creates isolated temporary JGit repositories and covers commit metadata, changed files, per-file history, deterministic co-change counts, rename and deletion handling, imported-HEAD anchoring, absent/empty/invalid Git metadata, bounded large commits, REST responses, legacy impact-snapshot deserialization, and unchanged deterministic impact categories. `mvn package` passed with 17 tests, 0 failures, and 0 errors. The packaged application started with an isolated in-memory H2 database, and `GET /api/health` returned `UP`. The test suite does not depend on this workspace's Git history.

## Grounded AI reasoning validation (2026-10-03)

After Step 8 implementation, `mvn -o -q package` passed **33 tests, 0 failures, 0 errors, 0 skipped** across eight suites and built the backend package. The earlier 17 tests still pass. `AIReasoningTest` adds twelve integration tests against an isolated H2 database and temporary JGit repository; `AnthropicAIProviderTest` adds four tests using a local HTTP server. No normal test calls the live Anthropic API.

| Suite | Tests | Evidence checked |
| --- | ---: | --- |
| `AIReasoningTest` | 12 | Deterministic bounded context and evidence IDs; tight impact and commit limits; structural and historical labels; grounding prompt; POST/GET and report persistence; malformed JSON, schema errors, invented and wrong-target evidence IDs, including citations inside reasons; provider failure isolation; repository scope and required impact snapshot; disabled and missing-key states |
| `AnthropicAIProviderTest` | 4 | Authenticated/versioned Messages request and response ID; rate-limit handling without exposing provider body; incomplete response; oversized response rejection |

The test configuration uses only a placeholder API key with a mocked provider or a local HTTP server. `ANTHROPIC_API_KEY` was not available in the environment for a controlled real request, so no live model report or live provider persistence has been verified. The AI endpoint defaults to `DISABLED` without `AI_ENABLED=true`, and a configured-enabled instance without a key returns `NOT_CONFIGURED`; both states preserve deterministic impact results.

The packaged application started against an isolated H2 database, and `GET /api/health` returned `UP`. A live API workflow imported the sample repository, ran Java analysis, created a change request, and saved a deterministic impact result with status `SUCCESS` and 12 items. AI POST and GET both returned `DISABLED` (`AI_DISABLED`) for the same AI row and impact ID. This confirms the disabled path persists and retrieves its status without altering the deterministic result. No real Anthropic request was made because `ANTHROPIC_API_KEY` was absent.

## Step 9 validation (2026-10-03)

### Test coverage audit

All eight preexisting backend test files were inspected before adding tests. The baseline was 33 passing tests. The inventory below distinguishes existing coverage from the gaps addressed in Step 9; a test can cover several areas.

| Area | Baseline evidence | Step 9 status |
| --- | --- | --- |
| Foundation | Health endpoint and Problem Detail errors | Preserved; full workflow starts the packaged application |
| Repository ingestion | Local/ZIP import, duplicate snapshots, archive and size limits | Reused in full API and real Petclinic runs |
| Explorer | Tree, search, immutable source paging and scope | Frontend browser smoke and real API workflow added |
| JavaParser | Types, methods, parse failures, caching and graph APIs | Full API workflow reloads analyzed types and methods |
| Dependency relationships | Resolution, reverse edges and ambiguity | Controlled workflow checks saved relationships; known external-resolution limits remain |
| Candidate matching | Indirectly exercised only | Dedicated exact, probable, keyword, no-match, validation and persistence tests added |
| Impact analysis | One Git-enriched category comparison | Dedicated category, path, cycle, depth, result-limit and snapshot tests added |
| Git history and co-change | Commit/file history, 2/1 shared counts, rename, delete, unavailable/invalid Git | Commit-window bound strengthened; full API workflow includes Git routes |
| AI context and prompt | Bounded, deterministic structural/historical context and grounding text | Added path, source-line, unique-ID and unrelated-file assertions |
| AI response/evidence validation | Malformed JSON, missing fields, unknown and wrong-target IDs | Dedicated schema/type/category/size/certainty tests added |
| AI persistence | Completed, failed, disabled and no-key records | Full API workflow reloads the completed record and all persistence tables |
| Anthropic provider | Success, 429, incomplete and oversized response | Added 400, 401, 500, timeout, malformed response and custom-model tests |
| REST endpoints and failures | Basic contract, Git endpoints, AI POST/GET | One sequential import-to-AI API test and missing-key API test added |

### Automated tests

`mvn -o -q package` passed **52 tests, 0 failures, 0 errors, 0 skipped** across 13 suites and built the backend package. The previous 33-test baseline remains passing. The new focused suites are `ChangeRequestTest` (4), `ImpactEngineTest` (5), `WorkflowApiTest` (1), `AIConfigurationApiTest` (1), and `AIResponseValidatorTest` (3). Existing suites were strengthened: `GitHistoryTest` is now 8 tests and `AnthropicAIProviderTest` is now 8 tests. `AIReasoningTest` remains 12 tests with stronger evidence and model-override assertions. No normal test calls Anthropic.

### Integration validation

`WorkflowApiTest` creates an isolated four-file Git repository, then uses the public REST API to import it, analyze Java, create and reload a change request, run and reload deterministic impact, read Git status/commits/file history/co-changes, construct bounded AI evidence, accept a mocked grounded report, and reload the persisted AI result. It checks `DIRECT`, `INDIRECT` and `TEST` items, the evidence reference, unchanged deterministic categories after AI, and nonempty repository/file/type/method/relationship/change/impact/AI database tables. `AIConfigurationApiTest` verifies that an enabled API without a key persists `NOT_CONFIGURED` and preserves the deterministic impact. Existing tests cover disabled and failed AI states. A separate live API smoke on the sample repository in Step 8 already verified disabled POST/GET persistence.

One bug was found and fixed: `ImpactEngine` could seed more matches than `maxResults`, return a capped list, but leave `truncated=false`. A focused regression now verifies the truncation flag and warning for that case. No test assertion was weakened to hide this defect.

### Real repository validation: Spring Petclinic

The existing `.validation/petclinic.zip` was reused; no new copy was downloaded. Its recorded SHA-256 is `264e874ddf653d5b36bdc158b953cae80d182b1b31012b3713a39e1c1f6c519b`. A packaged backend on isolated H2 imported 74 files (58 skipped), then parsed all 50 Java files. It reported 50 types, 190 methods/constructors, 2,923 relationship occurrences, and 1,238 unresolved or ambiguous occurrences (`PARTIAL` structure status).

The change request was: “Add duplicate-owner validation to `OwnerController.processCreationForm` before `OwnerRepository.save`.” Those symbols and the creation/save flow were checked in the archived source. Candidate matching returned 100 retained candidates and marked the list truncated: 9 `EXACT`, 12 `PROBABLE`, and 79 `KEYWORD`. Deterministic impact returned `SUCCESS` with 122 review items and `truncated=true`: 9 `DIRECT`, 71 `TEST`, 11 `INDIRECT`, and 31 `RELATED`. The saved change and impact were retrieved again by GET. Git status was `UNAVAILABLE` because ZIP imports do not retain Git history. These numbers show the pipeline ran and persisted; they do not establish that every match is behaviorally affected. The broad owner/method tokens and unresolved external symbols limit precision and completeness.

### Real Anthropic validation

**Live Anthropic validation was not performed because `ANTHROPIC_API_KEY` was not configured.** The local fake-HTTP provider tests and mocked full workflow passed. No live model output, live evidence interpretation, or completed live-provider persistence is claimed.

### Frontend and security checks

`npm run build` passed with Vite 7.3.6. A headless Chromium smoke of the existing frontend used controlled API routes and exercised import/list, explorer tree/search/source paging/breadcrumbs, Java analysis, type filtering, methods, dependency direction, source navigation, a 390-pixel viewport, and page-error detection. It reported no page errors or horizontal overflow. An initial long-running smoke instance used temporary in-memory H2 and later lost its schema after idle; that validation instance was stopped. A second headless Chromium smoke ran against the packaged backend with Petclinic imported into isolated file-backed H2; it verified backend health, the real repository list, OwnerController search/tree/source, persisted Java analysis, methods/relationships, direction switching, source navigation, mobile width and no browser errors. The current frontend has no impact/AI actions; those are reserved for the later report UI.

The source/config/docs scan found no credential-shaped Anthropic key. Step 9 application and test logs contained neither the test configuration marker nor authorization-header text, and the application log contained no Petclinic source body. The provider tests verify that HTTP error bodies are not copied into public failure messages. The check is limited to the inspected sources and logs, not a production logging audit.

### Known limitations

Petclinic analysis remains partial because external dependencies and ambiguous references are unresolved. Candidate matching is name/token based and can overselect; its 100-candidate cap and impact truncation must be shown to reviewers. ZIP imports have no Git history. AI calls are synchronous, and a process interruption can leave a `RUNNING` attempt. Evidence-ID validation checks citations against supplied items but cannot prove the model's interpretation. The final report/dashboard and a live Anthropic result remain unverified work for later steps.

### Step status and next task

| Step | Status after validation |
| --- | --- |
| 1 Foundation | Implemented; health and API-error checks pass |
| 2 Repository ingestion | Implemented; local and ZIP tests plus real Petclinic import pass |
| 3 Codebase explorer | Existing functionality works in controlled and live-backend browser smokes; final dashboard remains separate |
| 4 JavaParser analysis | Implemented and tested; external-symbol resolution remains partial on Petclinic |
| 5 Change requests/candidates | Implemented and directly tested; name-based matching can overselect |
| 6 Deterministic impact | Implemented, directly tested, and result-limit truncation bug fixed; categories describe review scope |
| 7 Git history | Implemented and tested on isolated repositories; unavailable for ZIP imports |
| 8 Grounded AI | Implemented and validated with mocked/model-server responses and persistence; live Anthropic call unverified without a key |

The next implementation task is the final report/dashboard presentation of deterministic impact, Git context and optional AI explanations. Deployment work, Docker and GitHub Actions were not part of Step 9.

## Step 10A–10B frontend dashboard validation (2026-10-10)

Step 10A added the change-request and deterministic-impact workflow. Step 10B added a repository-wide Java structure graph with returned impact items overlaid, Git history and co-change panels, and a structured AI report view. No backend source changed in these steps, so the 52-test backend result above remains the latest recorded backend test run; it was not rerun for Step 10B.

`npx tsc --noEmit --incremental false` and `npm run build` passed after Step 10B. A headless Chromium workflow against the packaged backend and isolated file-backed H2 imported a temporary two-commit Git repository, analyzed its Java source, created a change request, ran and reloaded impact, inspected real graph nodes and edges, filtered categories, and displayed Git commits, affected-file history and co-changes. Graph zoom, fit, pointer pan and keyboard node selection passed. The same browser workflow confirmed the backend's `DISABLED` AI response and saved reload. After restarting the isolated backend with AI enabled but without a key, the UI displayed the actual `NOT_CONFIGURED` response. A temporary ZIP import confirmed Git `UNAVAILABLE` while deterministic impact remained visible. Browser page-error checks and a 390-pixel overflow check passed.

Controlled browser API responses covered graph empty/error/retry states, a failed AI attempt with a retry action, and rendering every structured report section from a completed AI response. Those controlled responses validate UI behavior, not a live provider result or persistence of a completed provider report. No real Anthropic request was made. Vite's dev server was blocked locally by `spawn EPERM`, so the browser used the production build through a temporary local HTTP proxy. Temporary databases, repositories and snapshots were isolated from development data.
