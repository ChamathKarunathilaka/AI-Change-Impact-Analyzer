export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
export interface Project {
  id: string;
  name: string;
  source: string;
  importedAt: string;
  status: string;
  fileCount: number;
  skippedFiles: number;
  message: string | null;
}
export interface FileInfo {
  id: string;
  repositoryId: string;
  relativePath: string;
  fileName: string;
  extension: string;
  language: string;
  parentDirectory: string;
  sizeBytes: number;
  lineCount: number;
}

export interface AnalysisSummary {
  status: string;
  unresolvedCount: number;
  warnings: string[];
}

export interface EntityRef {
  id: string;
  kind: string;
  name: string;
  fileId: string;
  filePath: string;
  classId: string | null;
  startLine: number;
  endLine: number;
}

export interface Candidate {
  entity: EntityRef;
  matchKind: string;
  matchedTokens: string[];
  reason: string;
}

export interface ChangeRequest {
  id: string;
  repositoryId: string;
  description: string;
  createdAt: string;
  status: string;
  structureAnalyzedAt: string;
  stale: boolean;
  candidates: Candidate[];
  candidatesTruncated: boolean;
  matcherVersion: string;
}

export interface GitStatus {
  state: string;
  message: string | null;
  head: string | null;
  truncated: boolean;
}

export interface CommitRef {
  hash: string;
  timestamp: string;
  message: string;
}

export interface ChangedFile {
  oldPath: string | null;
  newPath: string | null;
  changeType: string;
  additions: number | null;
  deletions: number | null;
}

export interface Commit extends CommitRef {
  author: string;
  changedFiles: ChangedFile[];
  filesTruncated: boolean;
}

export interface CommitHistory {
  status: GitStatus;
  commits: Commit[];
}

export interface FileHistory {
  status: GitStatus;
  fileId: string;
  filePath: string;
  commits: Commit[];
}

export interface CoChange {
  filePath: string;
  sharedCommitCount: number;
  strength: number;
  recentSharedCommits: CommitRef[];
}

export interface CoChanges {
  status: GitStatus;
  fileId: string;
  filePath: string;
  targetCommitCount: number;
  files: CoChange[];
}

export interface GitEvidence {
  historicalChanges: number;
  sharedCommitCount: number;
  coChangedFiles: CoChange[];
  recentCommits: CommitRef[];
  recentSharedCommits: CommitRef[];
}

export interface ImpactGitEvidence {
  impactAnalysisId: string;
  status: GitStatus;
  items: { evidenceId: string; level: string; filePath: string; gitEvidence: GitEvidence | null }[];
}

export interface StructureGraph {
  level: "file" | "class";
  nodes: { id: string; label: string; kind: string; fileId: string }[];
  edges: { source: string; target: string; kinds: string[]; occurrences: number }[];
}

export interface ImpactItem {
  evidenceId: string;
  entity: EntityRef;
  level: "DIRECT" | "INDIRECT" | "RELATED" | "TEST";
  depth: number;
  reason: string;
  path: string[];
  evidence: {
    kind: string;
    relationshipId: string | null;
    source: string;
    target: string;
    relationship: string;
    fileId: string | null;
    lineNumber: number;
    detail: string;
  }[];
  gitEvidence: GitEvidence | null;
}

export interface ImpactAnalysis {
  id: string;
  changeRequestId: string;
  createdAt: string;
  structureAnalyzedAt: string;
  stale: boolean;
  result: {
    status: string;
    maxDepth: number;
    items: ImpactItem[];
    warnings: string[];
    truncated: boolean;
    engineVersion: string;
    gitStatus: GitStatus | null;
  };
}

export interface AIReport {
  summary: string;
  impacts: {
    component: string;
    category: string;
    assessment: string;
    reason: string;
    evidenceReferences: string[];
    certainty: string;
  }[];
  risks: string[];
  recommendedTests: string[];
  manualReviewAreas: string[];
  uncertainties: string[];
}

export interface AIResult {
  id: string;
  impactAnalysisId: string;
  createdAt: string;
  completedAt: string | null;
  status: string;
  provider: string;
  model: string;
  failureCode: string | null;
  message: string | null;
  report: AIReport | null;
  contextMetadata: {
    inputChars: number;
    selectedImpacts: number;
    availableImpacts: number;
    selectedCandidates: number;
    availableCandidates: number;
    evidenceCount: number;
    truncated: boolean;
    gitAvailable: boolean;
  } | null;
}

export class ApiError extends Error {
  constructor(message: string, public status: number) {
    super(message);
    this.name = "ApiError";
  }
}

export async function api<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch(`/api${path}`, options);
  if (!response.ok) {
    const problem: { detail?: string } = await response.json().catch(() => ({}));
    throw new ApiError(problem.detail || `Request failed (${response.status})`, response.status);
  }
  return response.json();
}
