import { useEffect, useState, type FormEvent } from "react";
import {
  api,
  ApiError,
  type AIResult,
  type AnalysisSummary,
  type ChangeRequest,
  type ImpactAnalysis,
  type ImpactItem,
  type Page,
  type Project,
} from "./api";
import ImpactGraph from "./ImpactGraph";
import GitEvidencePanel from "./GitEvidencePanel";
import AIReportPanel from "./AIReportPanel";

const levels = ["DIRECT", "INDIRECT", "RELATED", "TEST"] as const;

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : "The request could not be completed.";
}

function isMissing(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

function ImpactResults({ repositoryId, changeId, impact, ai, aiError }: {
  repositoryId: string; changeId: string; impact: ImpactAnalysis; ai: AIResult | null | undefined; aiError: string;
}) {
  const { result } = impact;
  const [category, setCategory] = useState<"ALL" | ImpactItem["level"]>("ALL");
  const counts = Object.fromEntries(levels.map((level) => [level, 0])) as Record<(typeof levels)[number], number>;
  for (const item of result.items) counts[item.level]++;
  const shown = category === "ALL" ? result.items : result.items.filter((item) => item.level === category);

  return (
    <div className="impact-report">
    <section aria-labelledby="impact-heading">
      <div className="row">
        <div>
          <h2 id="impact-heading">Saved impact analysis</h2>
          <p className="hint">Saved {new Date(impact.createdAt).toLocaleString()} · Maximum depth {result.maxDepth} · {result.status}</p>
        </div>
      </div>
      {impact.stale && <p className="warnings" role="status">This result uses an older Java analysis. Run impact analysis again to use the latest saved structure.</p>}
      {result.truncated && (
        <p className="warnings" role="status"><strong>Results truncated.</strong> The components shown are only a limited subset; the counts below are not totals for the repository.</p>
      )}
      {result.warnings.length > 0 && (
        <div className="warnings" role="status">
          <strong>Analysis notes</strong>
          <ul>{result.warnings.map((warning, index) => <li key={index}>{warning}</li>)}</ul>
        </div>
      )}
      <div className="metrics impact-metrics" aria-label="Displayed impact counts">
        <span><strong>{result.items.length}</strong> Components shown</span>
        {levels.map((level) => <span key={level}><strong>{counts[level]}</strong> {level} shown</span>)}
      </div>
      <p className="hint">Categories indicate potential review scope, not confirmed breakage.{result.truncated ? " Counts include only returned items." : " Counts are derived from this saved result."}</p>
      {result.gitStatus?.state === "AVAILABLE" ? (
        <p className="notice" role="status">Git history available for this impact snapshot{result.gitStatus.truncated ? "; the inspected history was limited" : ""}.</p>
      ) : (
        <p className="hint" role="status">Git history {result.gitStatus?.state.toLowerCase() ?? "unavailable"}: {result.gitStatus?.message ?? "No Git status was saved with this impact."} Structural impact results remain available.</p>
      )}
    </section>
    <ImpactGraph repositoryId={repositoryId} impact={impact} />
    <section className="report-section" aria-labelledby="components-heading">
      <div className="row report-heading">
        <div><h2 id="components-heading">Affected components</h2><p className="hint">Review the returned components and their saved evidence paths.</p></div>
        <label>Category
          <select value={category} onChange={(event) => setCategory(event.target.value as typeof category)}>
            <option value="ALL">All categories</option>
            {levels.map((level) => <option key={level} value={level}>{level}</option>)}
          </select>
        </label>
      </div>
      <p className="hint">Showing {shown.length} of {result.items.length} returned items{result.truncated ? " in a truncated result" : ""}.</p>
      {result.items.length === 0 ? <p className="empty-state">No affected components were returned for this change request.</p>
        : shown.length === 0 ? <p className="empty-state">No returned components match this category.</p>
        : <div className="impact-list">{shown.map((item) => <ImpactCard key={item.evidenceId} item={item} />)}</div>}
    </section>
    <GitEvidencePanel repositoryId={repositoryId} changeId={changeId} impact={impact} />
    <AIReportPanel repositoryId={repositoryId} changeId={changeId} impact={impact} initial={ai} initialError={aiError} />
    </div>
  );
}

function ImpactCard({ item }: { item: ImpactItem }) {
  const [expanded, setExpanded] = useState(false);
  return (
    <article className="impact-card">
      <div className="row impact-title">
        <h3>{item.entity.name}</h3>
        <span className={`impact-level level-${item.level.toLowerCase()}`}>{item.level}</span>
      </div>
      <p className="source-path">{item.entity.filePath}{item.entity.startLine > 0 ? ` · line ${item.entity.startLine}` : ""}</p>
      <p>{item.reason}</p>
      {item.path.length > 0 && <p className="impact-path"><strong>Evidence path:</strong> {item.path.join(" → ")}</p>}
      <button type="button" className="secondary" aria-expanded={expanded} onClick={() => setExpanded((value) => !value)}>{expanded ? "Hide details" : "Inspect component"}</button>
      {expanded && item.evidence.length > 0 && (
        <div>
          <h4>Structural and name-match evidence ({item.evidence.length})</h4>
          <ul className="evidence-list">
            {item.evidence.map((evidence, index) => (
              <li key={`${item.evidenceId}-${index}`}>
                <strong>{evidence.kind}</strong> · {evidence.source} → {evidence.target}
                {evidence.lineNumber > 0 && ` · line ${evidence.lineNumber}`}
                <span>{evidence.detail}</span>
              </li>
            ))}
          </ul>
        </div>
      )}
      {expanded && item.gitEvidence && (
        <div className="impact-git-detail">
          <h4>Saved Git context</h4>
          <p className="hint">{item.gitEvidence.historicalChanges} historical changes; {item.gitEvidence.sharedCommitCount} commits shared with starting files. Historical correlation is not a dependency.</p>
          {item.gitEvidence.recentCommits.length > 0 && <ul className="evidence-list">{item.gitEvidence.recentCommits.map((commit) => <li key={commit.hash}>{commit.hash.slice(0, 10)} · {commit.message}</li>)}</ul>}
          {item.gitEvidence.coChangedFiles.length > 0 && <p className="hint">Co-changed paths: {item.gitEvidence.coChangedFiles.map((file) => `${file.filePath} (${file.sharedCommitCount})`).join(", ")}</p>}
        </div>
      )}
    </article>
  );
}

export default function ChangeImpactPanel({ project, onExplore }: { project: Project; onExplore: () => void }) {
  const base = `/repositories/${project.id}`;
  const [analysis, setAnalysis] = useState<AnalysisSummary | null>();
  const [analysisError, setAnalysisError] = useState("");
  const [analysisLoading, setAnalysisLoading] = useState(true);
  const [description, setDescription] = useState("");
  const [creating, setCreating] = useState(false);
  const [createError, setCreateError] = useState("");
  const [page, setPage] = useState(0);
  const [listVersion, setListVersion] = useState(0);
  const [requests, setRequests] = useState<Page<ChangeRequest>>();
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState("");
  const [selectedId, setSelectedId] = useState<string>();
  const [reloadVersion, setReloadVersion] = useState(0);
  const [change, setChange] = useState<ChangeRequest>();
  const [impact, setImpact] = useState<ImpactAnalysis | null>();
  const [ai, setAi] = useState<AIResult | null>();
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState("");
  const [impactError, setImpactError] = useState("");
  const [aiError, setAiError] = useState("");
  const [running, setRunning] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    setAnalysisLoading(true);
    api<AnalysisSummary>(`${base}/analysis`, { signal: controller.signal })
      .then(setAnalysis)
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        if (isMissing(error)) setAnalysis(null);
        else setAnalysisError(errorMessage(error));
      })
      .finally(() => { if (!controller.signal.aborted) setAnalysisLoading(false); });
    return () => controller.abort();
  }, [base]);

  useEffect(() => {
    const controller = new AbortController();
    setListLoading(true);
    setListError("");
    api<Page<ChangeRequest>>(`${base}/changes?page=${page}&size=10`, { signal: controller.signal })
      .then(setRequests)
      .catch((error: unknown) => { if (!controller.signal.aborted) setListError(errorMessage(error)); })
      .finally(() => { if (!controller.signal.aborted) setListLoading(false); });
    return () => controller.abort();
  }, [base, page, listVersion]);

  useEffect(() => {
    if (!selectedId) return;
    const controller = new AbortController();
    const path = `${base}/changes/${selectedId}`;
    setDetailLoading(true);
    setDetailError("");
    setImpactError("");
    setAiError("");
    setChange(undefined);
    setImpact(undefined);
    setAi(undefined);
    async function load() {
      try {
        const detail = await api<ChangeRequest>(path, { signal: controller.signal });
        if (controller.signal.aborted) return;
        setChange(detail);
        try {
          const saved = await api<ImpactAnalysis>(`${path}/impact`, { signal: controller.signal });
          if (controller.signal.aborted) return;
          setImpact(saved);
          try {
            setAi(await api<AIResult>(`${path}/impact/ai`, { signal: controller.signal }));
          } catch (error) {
            if (controller.signal.aborted) return;
            if (isMissing(error)) setAi(null);
            else { setAi(null); setAiError(errorMessage(error)); }
          }
        } catch (error) {
          if (controller.signal.aborted) return;
          if (isMissing(error)) { setImpact(null); setAi(null); }
          else setImpactError(errorMessage(error));
        }
      } catch (error) {
        if (!controller.signal.aborted) setDetailError(errorMessage(error));
      } finally {
        if (!controller.signal.aborted) setDetailLoading(false);
      }
    }
    void load();
    return () => controller.abort();
  }, [base, selectedId, reloadVersion]);

  async function create(event: FormEvent) {
    event.preventDefault();
    if (!description.trim()) { setCreateError("Enter a change description."); return; }
    setCreating(true);
    setCreateError("");
    try {
      const created = await api<ChangeRequest>(`${base}/changes`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ description: description.trim() }),
      });
      setDescription("");
      setPage(0);
      setListVersion((version) => version + 1);
      setSelectedId(created.id);
    } catch (error) {
      setCreateError(errorMessage(error));
    } finally {
      setCreating(false);
    }
  }

  async function runImpact() {
    if (!selectedId) return;
    setRunning(true);
    setImpactError("");
    try {
      const saved = await api<ImpactAnalysis>(`${base}/changes/${selectedId}/impact`, { method: "POST" });
      setImpact(saved);
      setAi(null);
      setReloadVersion((version) => version + 1);
      setListVersion((version) => version + 1);
    } catch (error) {
      setImpactError(errorMessage(error));
    } finally {
      setRunning(false);
    }
  }

  return (
    <>
      <p className="eyebrow">CHANGE IMPACT</p>
      <h1>{project.name}</h1>
      <p>Create a change request, review its name-matched candidates, and run saved deterministic impact analysis.</p>
      {analysisLoading ? <p role="status">Checking Java analysis…</p> : analysisError ? (
        <p className="error" role="alert">Could not check Java analysis: {analysisError}</p>
      ) : analysis === null ? (
        <section className="notice" role="status">
          <p>Run Java analysis before creating a change request.</p>
          <button className="secondary" onClick={onExplore}>Go to code exploration</button>
        </section>
      ) : analysis?.status === "PARTIAL" ? (
        <p className="warnings" role="status">Java analysis is partial: {analysis.unresolvedCount} unresolved or ambiguous references. Impact traversal may miss relationships.</p>
      ) : null}
      <section aria-labelledby="new-change-heading">
        <h2 id="new-change-heading">New change request</h2>
        <form className="change-form" onSubmit={create}>
          <label htmlFor="change-description">Describe the proposed code change</label>
          <textarea id="change-description" value={description} onChange={(event) => setDescription(event.target.value)}
            maxLength={4000} rows={4} required placeholder="For example: Add validation before OrderRepository.save in OrderService" />
          <div className="row">
            <small>{description.length}/4000 characters</small>
            <button disabled={creating || analysisLoading || !analysis || !description.trim()}>{creating ? "Creating…" : "Create request"}</button>
          </div>
        </form>
        {createError && <p className="error" role="alert">{createError}</p>}
      </section>
      <div className="changes-grid">
        <section aria-labelledby="requests-heading">
          <div className="row">
            <h2 id="requests-heading">Change requests</h2>
            <button className="secondary" disabled={listLoading} onClick={() => setListVersion((version) => version + 1)}>Refresh</button>
          </div>
          {listError && <p className="error" role="alert">{listError}</p>}
          {listLoading ? <p role="status">Loading requests…</p> : !requests || requests.items.length === 0 ? (
            <p>No change requests on this page.</p>
          ) : (
            <div className="change-list">
              {requests.items.map((request) => (
                <button key={request.id} className={selectedId === request.id ? "change-choice active" : "change-choice"}
                  disabled={running}
                  aria-pressed={selectedId === request.id} onClick={() => setSelectedId(request.id)}>
                  <span>{request.description}</span>
                  <small>{new Date(request.createdAt).toLocaleString()} · {request.status}</small>
                </button>
              ))}
            </div>
          )}
          <div className="pagination">
            <button className="secondary" disabled={listLoading || page === 0} onClick={() => setPage(page - 1)}>Previous</button>
            <span>Page {page + 1} · {requests?.totalElements ?? 0} requests</span>
            <button className="secondary" disabled={listLoading || !requests || page + 1 >= requests.totalPages} onClick={() => setPage(page + 1)}>Next</button>
          </div>
        </section>
        <div className="change-detail">
          {!selectedId ? <section><h2>Select a request</h2><p>Choose a saved request to see candidates and impact.</p></section> : (
            <>
              <section aria-labelledby="selected-change-heading">
                <div className="row">
                  <h2 id="selected-change-heading">Selected request</h2>
                  <button className="secondary" disabled={detailLoading || running} onClick={() => setReloadVersion((version) => version + 1)}>Reload saved result</button>
                </div>
                {detailLoading && <p role="status">Loading request and saved impact…</p>}
                {detailError && <p className="error" role="alert">{detailError}</p>}
                {change && (
                  <>
                    <p className="change-description">{change.description}</p>
                    <p className="hint">{change.status} · Created {new Date(change.createdAt).toLocaleString()}</p>
                    {change.stale && <p className="warnings" role="status">Candidates were matched against an older Java analysis. Run impact again to refresh them.</p>}
                    <h3>Matched candidates ({change.candidates.length} shown)</h3>
                    {change.candidatesTruncated && <p className="warnings" role="status">Candidate matches were truncated; this list is incomplete.</p>}
                    {change.candidates.length === 0 ? <p>No matching candidates were found. Try a more specific class, method or filename in a new request.</p> : (
                      <ul className="candidate-list">{change.candidates.slice(0, 8).map((candidate) => (
                        <li key={candidate.entity.id}><strong>{candidate.entity.name}</strong> <span className="badge">{candidate.matchKind}</span><small>{candidate.reason}</small></li>
                      ))}</ul>
                    )}
                    {change.candidates.length > 8 && <p className="hint">Showing the first 8 candidates here; impact analysis uses the saved candidate set.</p>}
                    <button disabled={running || detailLoading} onClick={() => void runImpact()}>{running ? "Analyzing impact…" : impact ? "Run impact again" : "Run impact analysis"}</button>
                  </>
                )}
                {impactError && <p className="error" role="alert">{impactError}</p>}
              </section>
              {impact && <ImpactResults key={impact.id} repositoryId={project.id} changeId={selectedId} impact={impact} ai={ai} aiError={aiError} />}
              {impact === null && !detailLoading && <section><h2>No saved impact yet</h2><p>Run impact analysis to create the first result for this request.</p></section>}
            </>
          )}
        </div>
      </div>
    </>
  );
}
