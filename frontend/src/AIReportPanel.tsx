import { useEffect, useState } from "react";
import { api, ApiError, type AIResult, type ImpactAnalysis } from "./api";

function ReportList({ title, items }: { title: string; items: string[] }) {
  return <div className="ai-report-list"><h4>{title}</h4>
    {items.length ? <ul>{items.map((item, index) => <li key={index}>{item}</li>)}</ul> : <p className="hint">None returned.</p>}
  </div>;
}

function message(error: unknown): string {
  return error instanceof Error ? error.message : "AI report request failed.";
}

export default function AIReportPanel({ repositoryId, changeId, impact, initial, initialError }: {
  repositoryId: string;
  changeId: string;
  impact: ImpactAnalysis;
  initial: AIResult | null | undefined;
  initialError: string;
}) {
  const path = `/repositories/${repositoryId}/changes/${changeId}/impact/ai`;
  const [result, setResult] = useState<AIResult | null | undefined>(initial);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => { setResult(initial); }, [initial]);

  async function refresh() {
    setBusy(true);
    setError("");
    try {
      setResult(await api<AIResult>(path));
    } catch (cause) {
      if (cause instanceof ApiError && cause.status === 404) setResult(null);
      else setError(message(cause));
    } finally { setBusy(false); }
  }

  async function generate() {
    setBusy(true);
    setError("");
    try {
      // The backend accepts a bodyless POST and creates a new attempt for the latest impact snapshot.
      setResult(await api<AIResult>(path, { method: "POST" }));
    } catch (cause) {
      setError(message(cause));
    } finally { setBusy(false); }
  }

  const status = result?.status;
  const report = result?.impactAnalysisId === impact.id ? result.report : null;
  const action = status === "FAILED" || status === "RUNNING" ? "Retry AI Report"
    : status === "COMPLETED" ? "Generate New AI Report" : "Generate AI Report";

  return <section className="report-section" aria-labelledby="ai-heading">
    <div className="row report-heading">
      <div><h2 id="ai-heading">AI review report</h2>
        <p className="hint">AI interpretation of a bounded evidence package. Deterministic categories and Git history remain separate sources of evidence.</p></div>
      <div className="report-actions">
        <button type="button" className="secondary" disabled={busy} onClick={() => void refresh()}>Reload saved AI</button>
        <button type="button" disabled={busy || (result === undefined && !initialError)} onClick={() => void generate()}>{busy ? "Working…" : action}</button>
      </div>
    </div>
    {initialError && !result && <p className="warnings" role="status">Saved AI status could not be loaded: {initialError}. You can retry loading it.</p>}
    {error && <p className="error" role="alert">{error}</p>}
    {busy && <p role="status">Waiting for the backend AI operation. This may take up to its configured timeout.</p>}
    {result === undefined && !initialError ? <p role="status">Checking for a saved AI attempt…</p> : result === null ? (
      <p className="empty-state">No AI report has been generated for this impact snapshot.</p>
    ) : result && <>
      {result.impactAnalysisId !== impact.id ? <p className="warnings" role="status">This AI attempt belongs to another impact snapshot. Reload saved AI before relying on it.</p> : <>
        <p className={status === "COMPLETED" ? "notice" : status === "FAILED" ? "error" : "warnings"} role="status">
          {status}{result.failureCode ? ` · ${result.failureCode}` : ""}{result.message ? ` · ${result.message}` : ""}
        </p>
        <p className="hint">{result.provider} · {result.model} · Attempted {new Date(result.createdAt).toLocaleString()}</p>
        {status === "DISABLED" && <p className="hint">AI is disabled in the backend. The deterministic report above is still available.</p>}
        {status === "NOT_CONFIGURED" && <p className="hint">The backend has no Anthropic API key. Configure it on the server before trying again.</p>}
        {status === "FAILED" && <p className="hint">Retrying creates a new AI attempt for this saved impact. It does not rerun deterministic analysis.</p>}
        {status === "RUNNING" && <p className="hint">A previous attempt is still marked running. Reload its status or retry if it was interrupted.</p>}
        {result.contextMetadata && <p className="hint">AI context selected {result.contextMetadata.selectedImpacts} of {result.contextMetadata.availableImpacts} returned impact items.
          {result.contextMetadata.truncated && " Its evidence package was truncated."}
          {result.contextMetadata.gitAvailable ? " Git context was available." : " Git context was unavailable."}
        </p>}
      </>}
      {status === "COMPLETED" && !report && <p className="warnings">This completed attempt has no readable report for the selected impact.</p>}
      {report && <div className="ai-report">
        <h3>Summary</h3><p>{report.summary}</p>
        <h3>Component assessments</h3>
        {report.impacts.length === 0 ? <p className="hint">No component assessments returned.</p> : <div className="ai-assessments">{report.impacts.map((item, index) => <article key={`${item.component}-${index}`}>
          <div className="row"><h4>{item.component}</h4><span className={`impact-level level-${item.category.toLowerCase()}`}>{item.category}</span></div>
          <p className="hint">{item.assessment} · Evidence support: {item.certainty}</p>
          <p>{item.reason}</p>
          {item.evidenceReferences.length > 0 && <p className="hint">Cited evidence IDs: {item.evidenceReferences.join(", ")}. IDs identify supplied evidence, not proof of interpretation.</p>}
        </article>)}</div>}
        <div className="ai-report-grid">
          <ReportList title="Risks" items={report.risks} />
          <ReportList title="Recommended tests" items={report.recommendedTests} />
          <ReportList title="Manual review areas" items={report.manualReviewAreas} />
          <ReportList title="Uncertainties" items={report.uncertainties} />
        </div>
      </div>}
    </>}
  </section>;
}
