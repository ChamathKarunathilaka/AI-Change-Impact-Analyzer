# Project file inventory

Application source, configuration, tests and example files are listed here. Generated `target`, `node_modules`, `dist`, `backend/data`, logs and `.validation` files are local artifacts, excluded from version control and not application dependencies.

## Root and documentation

- `.gitignore`: excludes builds, dependencies, local data, secrets and validation artifacts.
- `.env.example`, `compose.yml`: optional PostgreSQL development configuration. Anthropic credentials are read from the backend environment, not this file.
- `README.md`: setup, features, AI configuration, tests and limitations.
- `docs/API.md`: REST endpoints, request/response shapes, paging and relationship semantics.
- `docs/ARCHITECTURE.md`: service boundaries, analysis pipelines and database entities.
- `docs/VALIDATION.md`: test and live-validation records.
- `docs/FILES.md`: this inventory.

## Backend

`backend/pom.xml` and `backend/src/main/resources/application.yml` configure Spring Boot, JPA, JavaParser, JGit, databases, import limits and optional Anthropic reasoning.

All Java files below are under `backend/src/main/java/dev/impact/`:

| Package | Files |
| --- | --- |
| Root | `ImpactApplication.java` |
| `configuration` | `IngestionProperties.java`, `ImpactProperties.java`, `GitHistoryProperties.java`, `AIProperties.java` |
| `controller` | `HealthController.java`, `RepositoryController.java`, `ExplorerController.java`, `AnalysisController.java`, `ChangeRequestController.java`, `GitController.java`, `AIReasoningController.java` |
| `dto` | `RepositoryDtos.java`, `ExplorerDtos.java`, `AnalysisDtos.java`, `ChangeDtos.java`, `GitDtos.java`, `AIDtos.java` |
| `exception` | `ApiException.java`, `GlobalExceptionHandler.java` |
| `model` | `RepositoryProject.java`, `CodeFile.java`, `CodeType.java`, `CodeMethod.java`, `CodeImport.java`, `CodeRelationship.java`, `AnalysisSnapshot.java`, `ChangeRequest.java`, `ImpactAnalysis.java`, `AIReasoning.java` |
| `repository` | `ProjectRepository.java`, `CodeFileRepository.java`, `CodeTypeRepository.java`, `CodeMethodRepository.java`, `CodeImportRepository.java`, `RelationshipRepository.java`, `AnalysisSnapshotRepository.java`, `ChangeRequestRepository.java`, `ImpactAnalysisRepository.java`, `AIReasoningRepository.java` |
| `service` | `RepositoryService.java`, `ImportPersistence.java`, `SnapshotStorage.java`, `SourcePolicy.java`, `ExplorerService.java`, `JavaStructureAnalyzer.java`, `AnalysisService.java`, `ChangeRequestService.java`, `ChangeStructure.java`, `CandidateMatcher.java`, `ImpactEngine.java`, `ImpactAnalysisService.java`, `GitHistoryService.java`, `JsonSnapshots.java` |
| `service/ai` | `AIReasoningService.java`, `DefaultAIReasoningService.java`, `AIReasoningPersistence.java`, `AIProvider.java`, `AnthropicAIProvider.java`, `AIProviderException.java`, `AIValidationException.java`, `AIContextBuilder.java`, `AIPromptBuilder.java`, `AIResponseValidator.java` |

Tests under `backend/src/test/java/dev/impact/`: `FoundationTest.java`, `IngestionTest.java`, `ExplorerTest.java`, `AnalysisTest.java`, `ApiContractTest.java`, `ChangeRequestTest.java`, `ImpactEngineTest.java`, `GitHistoryTest.java`, `AIReasoningTest.java`, `WorkflowApiTest.java`, `AIConfigurationApiTest.java`. AI unit/provider tests are under `backend/src/test/java/dev/impact/service/ai/`: `AIResponseValidatorTest.java`, `AnthropicAIProviderTest.java`.

## Frontend

- `frontend/package.json`, `frontend/package-lock.json`: scripts and locked dependencies.
- `frontend/tsconfig.json`, `frontend/vite.config.ts`, `frontend/index.html`, `frontend/.env.example`: TypeScript, Vite, page entry and proxy configuration.
- `frontend/src/main.tsx`, `frontend/src/App.tsx`: React entry and application shell.
- `frontend/src/api.ts`: shared request handling and core DTO types.
- `frontend/src/RepositoryDashboard.tsx`: import form and paginated repository list.
- `frontend/src/Explorer.tsx`: directory navigation, search, metadata and source paging.
- `frontend/src/AnalysisPanel.tsx`: saved analysis, types, methods and dependencies/dependents.
- `frontend/src/ChangeImpactPanel.tsx`: change requests, candidates, deterministic impact summary, category filters and evidence details.
- `frontend/src/ImpactGraph.tsx`: interactive Java file/type structure graph with returned impact items overlaid.
- `frontend/src/GitEvidencePanel.tsx`: repository status, recent commits, affected-file history, co-changes and saved impact Git evidence.
- `frontend/src/AIReportPanel.tsx`: AI attempt actions, statuses, retries and structured report display.
- `frontend/src/style.css`: responsive developer-oriented layout.

## Example source

`examples/sample-repository/src/main/java/demo/` contains `OrderController.java`, `OrderService.java`, `OrderRepository.java`, and `InMemoryOrderRepository.java` for a small local-import demonstration.

`.validation` contains the downloaded Petclinic archive and browser-check evidence.
