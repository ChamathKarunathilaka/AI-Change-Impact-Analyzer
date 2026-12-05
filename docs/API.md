# REST API

All paths are relative to `/api`. IDs are UUIDs. JSON responses use DTOs, not JPA entities. Imports return `201`; normal reads and synchronous analysis return `200`. Errors use `application/problem+json` with `status` and `detail`: invalid input `400`, missing resources `404`, duplicate snapshots `409`, missing stored source `410`, and oversized uploads `413`.

## Foundation and repositories

| Method | Path | Input / result |
| --- | --- | --- |
| GET | `/health` | Application liveness: `status`, `application`, `time` |
| POST | `/repositories/local` | JSON `{ "name": "Orders", "path": "examples/sample-repository" }`; returns repository |
| POST | `/repositories/upload` | Multipart fields `name`, `archive` (`.zip`); returns repository |
| GET | `/repositories?page=0&size=20` | Paginated repositories, newest first |
| GET | `/repositories/{repo}` | Repository ID, name, source, timestamp, status, file/skipped counts, failure message |
| GET | `/repositories/{repo}/files?query=&page=0&size=100` | Paginated file metadata; case-insensitive literal substring search over relative paths |

Pages are zero based. `size` is 1–200; `query` is at most 200 characters. Page DTO: `{ "items": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }`. File metadata includes ID, repository ID, relative path, filename, extension, detected language, parent directory, byte size and line count.

## Explorer

| Method | Path | Result |
| --- | --- | --- |
| GET | `/repositories/{repo}/tree?path=` | Children of the requested directory, recursively nested; directories sort before files |
| GET | `/repositories/{repo}/files/{file}` | File metadata, scoped to the repository |
| GET | `/repositories/{repo}/files/{file}/content?startLine=1&limit=200` | Bounded source chunk with `fileId`, `startLine`, `totalLines`, `lines`, `hasMore`, `nextStartLine` |

Tree node: `{ "name": "src", "path": "src", "kind": "directory", "fileId": null, "children": [] }`. Only directories containing imported source files appear. Paths use `/` on every platform. Unknown directories return 404; traversal paths are rejected.

Source lines are one based. `limit` is 1–500. Use `nextStartLine` for subsequent requests rather than assuming a full page: responses also stop at roughly 256 KiB of characters, except that the first line is always returned. The maximum single line is bounded by the source-file import limit (2 MiB by default). Empty files accept `startLine=1` and return zero lines. Source contents are served from the snapshot, not the original directory.

## Analysis

Prefix for all paths below: `/repositories/{repo}`.

| Method | Path | Result |
| --- | --- | --- |
| POST | `/analysis?force=false` | Analyze Java; reuse saved results when the analyzer version matches. `force=true` atomically replaces the saved analysis |
| GET | `/analysis` | Saved status/time/version, file/type/method/reference counts, unresolved count, diagnostics; 404 before first analysis |
| GET | `/classes?fileId={file}` | Named types, optionally restricted to a file; includes kind, qualified name, file ID and source range |
| GET | `/classes/{class}/methods` | Declared methods/constructors, signatures, return types and source ranges |
| GET | `/classes/{class}/dependencies` | Outgoing relationship occurrences |
| GET | `/classes/{class}/dependents` | Incoming internal relationship occurrences |
| GET | `/relationships?classId=&fileId=&direction=both` | Filter by class/file, with `both`, `outgoing`, or `incoming`; omit optional ID parameters instead of sending empty strings |
| GET | `/imports?fileId={file}` | File-level import declarations including static/wildcard flags; omit file ID for all |
| GET | `/graph?level=class` | Internal type graph; `level=file` aggregates it by source file |

Relationship fields include `sourceId`, nullable `targetId`, source/target file IDs, names, `kind`, `resolution`, source `lineNumber`, and bounded `evidence`. Evidence for resolved calls is the qualified signature. Relationship kinds: `IMPORT`, `EXTENDS`, `IMPLEMENTS`, `TYPE_USE`, `CALL`, `CONSTRUCT`.

Resolution states:

- `INTERNAL`: exactly one matching imported type.
- `EXTERNAL`: symbol solver resolved a declaration outside the imported type index.
- `DECLARED`: import syntax was recorded; wildcard imports do not imply edges to every type in a package.
- `UNRESOLVED`: resolution failed; no target ID is guessed.
- `AMBIGUOUS`: multiple imported declarations have the same qualified name; no target ID is assigned.

`PARTIAL` means parsing/layout diagnostics or unresolved/ambiguous occurrences exist. `COMPLETE` means no such diagnostics were recorded within the analyzer's stated scope; it does not prove full runtime dependency coverage. Up to 200 parse/layout diagnostics are retained. The unresolved occurrence count includes more than method calls.

Graph shape:

```json
{
  "level": "class",
  "nodes": [{ "id": "uuid", "label": "demo.OrderService", "kind": "CLASS", "fileId": "uuid" }],
  "edges": [{ "source": "source-uuid", "target": "target-uuid", "kinds": ["CALL", "TYPE_USE"], "occurrences": 2 }]
}
```

Edges point from a dependent to its dependency. `Implementation → Interface` is an `IMPLEMENTS` relationship. Graphs aggregate occurrences per source/target pair and omit self-links. Raw relationships retain source-level occurrences, including self-references. Graphs include isolated nodes. Type and relationship IDs are regenerated on forced reanalysis; repository and file IDs stay stable.

Example PowerShell workflow (default ports):

```powershell
$body = @{ name = 'Orders'; path = 'examples/sample-repository' } | ConvertTo-Json
$repo = Invoke-RestMethod http://127.0.0.1:8080/api/repositories/local -Method Post -ContentType application/json -Body $body
Invoke-RestMethod "http://127.0.0.1:8080/api/repositories/$($repo.id)/analysis" -Method Post
Invoke-RestMethod "http://127.0.0.1:8080/api/repositories/$($repo.id)/graph"
```

## Change requests, deterministic impact, and Git evidence

Paths below are relative to `/api`; `{repo}`, `{file}`, and `{change}` are UUIDs. Run Java analysis before creating a change request.

| Method | Path | Result |
| --- | --- | --- |
| POST | `/repositories/{repo}/changes` | JSON `{ "description": "Modify OrderService" }`; saves the request and deterministic candidates |
| GET | `/repositories/{repo}/changes` | Paginated change requests and candidates |
| GET | `/repositories/{repo}/changes/{change}` | Saved change request and candidates |
| POST | `/repositories/{repo}/changes/{change}/impact` | Optional JSON `{ "maxDepth": 3 }`; saves deterministic impact plus optional Git evidence |
| GET | `/repositories/{repo}/changes/{change}/impact` | Latest saved impact snapshot, including `gitStatus` and per-item `gitEvidence` when available |
| GET | `/repositories/{repo}/changes/{change}/impact/git` | Git status and per-item historical summaries from the latest saved impact; no rescan |
| GET | `/repositories/{repo}/git` | `AVAILABLE`, `UNAVAILABLE`, `EMPTY`, `ERROR`, or `TIMEOUT` status and anchored HEAD |
| GET | `/repositories/{repo}/git/commits?limit=20` | Bounded recent commits: hash, author, timestamp, message, changed paths/type, additions/deletions where available |
| GET | `/repositories/{repo}/git/files/{file}/history?limit=20` | Recent commits for an imported file, including detected renames |
| GET | `/repositories/{repo}/git/files/{file}/cochanges` | Ranked historical co-changes, shared-commit counts, strength, and recent shared commits |

Git `limit` must be from 1 to configured `GIT_MAX_COMMITS`; invalid values return 400. Unknown repository or repository-scoped file IDs return 404. No `.git`, ZIP import, empty history, corrupted metadata, lost original source, and scan timeout produce explicit status bodies rather than breaking normal code analysis. Git endpoints are read-only. File co-change strength is shared commits divided by target-file commits within the inspected window, rounded to three decimals.

`ImpactItem.evidence` retains the deterministic engine's structural relationships, source locations, and candidate name-match reasons. Structural edges with internal targets are verified static relationships; name matches identify possible starting points. `ImpactItem.gitEvidence` holds bounded historical counts and commit references. Git data never adds an impacted item or changes `DIRECT`, `INDIRECT`, `RELATED`, or `TEST` categories. An unavailable Git source leaves `gitEvidence` null and explains why in `gitStatus`.

## Grounded AI reasoning

These endpoints use a **saved deterministic impact snapshot**. Run `POST /repositories/{repo}/changes/{change}/impact` first. `{repo}` and `{change}` must refer to the same repository and change request. The AI POST has no request body. The AI layer never reparses source or discovers graph edges.

| Method | Path | Result |
| --- | --- | --- |
| POST | `/repositories/{repo}/changes/{change}/impact/ai` | Synchronously create an AI attempt for the latest deterministic impact snapshot; return its status and structured report when completed |
| GET | `/repositories/{repo}/changes/{change}/impact/ai` | Read the latest AI attempt associated with the latest deterministic impact snapshot; no provider call |

The response contains `id`, `impactAnalysisId`, `createdAt`, nullable `completedAt`, `status`, `provider`, `model`, nullable `failureCode` and `message`, nullable `report`, and nullable `contextMetadata`. A completed `report` contains `summary`, `impacts`, `risks`, `recommendedTests`, `manualReviewAreas`, and `uncertainties`. Each impact has `component`, `category`, `assessment`, `reason`, `evidenceReferences`, and `certainty`. `assessment` is one of `REVIEW_RECOMMENDED`, `TEST_RECOMMENDED`, `CONTEXT_ONLY`, or `INSUFFICIENT_EVIDENCE`; `certainty` is one of `SUPPORTED_BY_EVIDENCE`, `PLAUSIBLE`, or `INSUFFICIENT_EVIDENCE`. Certainty expresses support for a review recommendation, not a numerical probability of breakage. `contextMetadata.inputChars` counts serialized evidence payload characters; the remaining fields report selected/available impact and candidate counts, evidence count, truncation, and whether Git was available. It does not expose the full prompt.

An example response shape, with illustrative text only:

```json
{
  "id": "00000000-0000-0000-0000-000000000001",
  "impactAnalysisId": "00000000-0000-0000-0000-000000000002",
  "createdAt": "2026-10-03T10:00:00Z",
  "completedAt": "2026-10-03T10:00:03Z",
  "status": "COMPLETED",
  "provider": "ANTHROPIC",
  "model": "claude-sonnet-4-6",
  "failureCode": null,
  "message": "Grounded AI reasoning completed.",
  "report": {
    "summary": "Review the service and its callers before changing the order flow.",
    "impacts": [{
      "component": "demo.OrderService",
      "category": "DIRECT",
      "assessment": "REVIEW_RECOMMENDED",
      "reason": "The saved impact result identifies this service as a direct candidate.",
      "evidenceReferences": ["E1"],
      "certainty": "SUPPORTED_BY_EVIDENCE"
    }],
    "risks": [],
    "recommendedTests": [],
    "manualReviewAreas": [],
    "uncertainties": []
  },
  "contextMetadata": {
    "inputChars": 2890,
    "selectedImpacts": 1,
    "availableImpacts": 1,
    "selectedCandidates": 1,
    "availableCandidates": 1,
    "evidenceCount": 3,
    "truncated": false,
    "gitAvailable": false
  }
}
```

The evidence collector assigns stable IDs within each bounded request. The prompt instructs Anthropic to distinguish static relationships from historical Git correlation and to cite supplied IDs. Validation rejects malformed or incomplete JSON, oversized responses, unsupported categories, and references to IDs that were not supplied. An ID proves that the referenced evidence was in the prompt; it does not prove the model's interpretation.

POST returns HTTP 200 with an `AIResult`: status `DISABLED` when `AI_ENABLED=false`, `NOT_CONFIGURED` when enabled without `ANTHROPIC_API_KEY`, `COMPLETED` on success, or `FAILED` on a provider or validation error. `RUNNING` is persisted while a call is in progress and can be observed with GET. Failed or unavailable attempts have a null `report` plus safe `failureCode` and `message`. A missing deterministic impact analysis, unknown IDs, or a repository/change mismatch returns 404. GET returns 404 if there is no AI attempt for the latest deterministic impact snapshot. A new deterministic impact run creates a new snapshot, so GET no longer returns an older snapshot's AI report. All these AI states leave the deterministic impact endpoint available.

AI sends a bounded evidence package to Anthropic only when enabled and configured. It includes the change request, relevant candidates and impact items, structural reasons/paths/locations, and limited Git summaries where available. Git entries are labeled historical evidence. No entire repository or unlimited commit history is sent. The result is advisory developer review, not a substitute for source inspection and testing.
