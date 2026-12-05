import { useEffect, useMemo, useState } from "react";
import {
  api,
  type CoChanges,
  type Commit,
  type CommitHistory,
  type FileHistory,
  type GitStatus,
  type ImpactAnalysis,
  type ImpactGitEvidence,
} from "./api";

function message(error: unknown): string {
  return error instanceof Error ? error.message : "Git evidence could not be loaded.";
}

function CommitList({ commits, empty }: { commits: Commit[]; empty: string }) {
  if (commits.length === 0) return <p className="hint">{empty}</p>;
  return <ul className="commit-list">{commits.map((commit) => <li key={commit.hash}>
    <strong>{commit.message.split("\n")[0]}</strong>
    <small>{commit.hash.slice(0, 10)} · {commit.author} · {new Date(commit.timestamp).toLocaleString()}</small>
    <details><summary>{commit.changedFiles.length} changed paths{commit.filesTruncated ? " · file list limited" : ""}</summary>
      <ul>{commit.changedFiles.map((file, index) => <li key={`${commit.hash}-${index}`}>
        {file.changeType}: {file.oldPath && file.newPath && file.oldPath !== file.newPath ? `${file.oldPath} → ${file.newPath}` : file.newPath ?? file.oldPath ?? "Unknown path"}
        {file.additions !== null && file.deletions !== null && ` (+${file.additions}/−${file.deletions})`}
      </li>)}</ul>
    </details>
  </li>)}</ul>;
}

export default function GitEvidencePanel({ repositoryId, changeId, impact }: {
  repositoryId: string; changeId: string; impact: ImpactAnalysis;
}) {
  const base = `/repositories/${repositoryId}`;
  const files = useMemo(() => [...new Map(impact.result.items.map((item) => [item.entity.fileId, {
    id: item.entity.fileId, path: item.entity.filePath,
  }])).values()].filter((file) => file.id), [impact]);
  const [selectedFileId, setSelectedFileId] = useState(files[0]?.id ?? "");
  const [status, setStatus] = useState<GitStatus>();
  const [savedEvidence, setSavedEvidence] = useState<ImpactGitEvidence>();
  const [commits, setCommits] = useState<CommitHistory>();
  const [fileHistory, setFileHistory] = useState<FileHistory>();
  const [cochanges, setCochanges] = useState<CoChanges>();
  const [loading, setLoading] = useState(true);
  const [fileLoading, setFileLoading] = useState(false);
  const [error, setError] = useState("");
  const [fileError, setFileError] = useState("");
  const [version, setVersion] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    setStatus(undefined);
    setSavedEvidence(undefined);
    setCommits(undefined);
    async function load() {
      try {
        const [repositoryResult, storedResult] = await Promise.allSettled([
          api<GitStatus>(`${base}/git`, { signal: controller.signal }),
          api<ImpactGitEvidence>(`${base}/changes/${changeId}/impact/git`, { signal: controller.signal }),
        ]);
        if (controller.signal.aborted) return;
        if (storedResult.status === "fulfilled") setSavedEvidence(storedResult.value);
        else setError(`Saved impact Git evidence: ${message(storedResult.reason)}`);
        if (repositoryResult.status === "rejected") {
          setError((current) => `${current ? `${current} ` : ""}Repository Git status: ${message(repositoryResult.reason)}`);
          return;
        }
        setStatus(repositoryResult.value);
        if (repositoryResult.value.state === "AVAILABLE") {
          try {
            const recent = await api<CommitHistory>(`${base}/git/commits?limit=10`, { signal: controller.signal });
            if (!controller.signal.aborted) setCommits(recent);
          } catch (cause) {
            if (!controller.signal.aborted) setError((current) => `${current ? `${current} ` : ""}Recent commits: ${message(cause)}`);
          }
        }
      } catch (cause) {
        if (!controller.signal.aborted) setError(message(cause));
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }
    void load();
    return () => controller.abort();
  }, [base, changeId, impact.id, version]);

  useEffect(() => {
    if (status?.state !== "AVAILABLE" || !selectedFileId) return;
    const controller = new AbortController();
    setFileLoading(true);
    setFileError("");
    setFileHistory(undefined);
    setCochanges(undefined);
    Promise.all([
      api<FileHistory>(`${base}/git/files/${selectedFileId}/history?limit=10`, { signal: controller.signal }),
      api<CoChanges>(`${base}/git/files/${selectedFileId}/cochanges`, { signal: controller.signal }),
    ]).then(([history, shared]) => {
      if (!controller.signal.aborted) { setFileHistory(history); setCochanges(shared); }
    }).catch((cause: unknown) => {
      if (!controller.signal.aborted) setFileError(message(cause));
    }).finally(() => {
      if (!controller.signal.aborted) setFileLoading(false);
    });
    return () => controller.abort();
  }, [base, selectedFileId, status, version]);

  const effectiveStatus = commits?.status ?? status;
  const savedCount = savedEvidence?.impactAnalysisId === impact.id
    ? savedEvidence.items.filter((item) => item.gitEvidence !== null).length : null;

  return <section className="report-section" aria-labelledby="git-heading">
    <div className="row report-heading">
      <div><h2 id="git-heading">Git history and co-change evidence</h2>
        <p className="hint">Historical correlation provides review context. It does not establish a dependency or change an impact category.</p></div>
      <button type="button" className="secondary" disabled={loading} onClick={() => setVersion((value) => value + 1)}>Refresh Git</button>
    </div>
    {loading && <p role="status">Checking repository Git history…</p>}
    {error && <p className="error" role="alert">{error}</p>}
    {effectiveStatus && <p className={effectiveStatus.state === "AVAILABLE" ? "notice" : "warnings"} role="status">
      Git: {effectiveStatus.state}. {effectiveStatus.message}
      {effectiveStatus.head && ` Imported HEAD: ${effectiveStatus.head.slice(0, 12)}.`}
      {effectiveStatus.truncated && " The inspected history was limited."}
    </p>}
    {savedCount !== null && <p className="hint">Saved Git summaries exist for {savedCount} of {savedEvidence!.items.length} returned impact items in this snapshot.</p>}
    {savedEvidence && savedEvidence.impactAnalysisId !== impact.id && <p className="warnings">The saved Git evidence belongs to another impact snapshot. Reload the report.</p>}
    {effectiveStatus?.state === "AVAILABLE" && <>
      <div className="git-columns">
        <div>
          <h3>Recent commits</h3>
          <p className="hint">Up to 10 commits from the bounded imported-HEAD history window.</p>
          {commits ? <CommitList commits={commits.commits} empty="No recent commits in the inspected window." /> : !loading && <p className="hint">Recent commits could not be loaded.</p>}
        </div>
        <div>
          <h3>Affected file history</h3>
          {files.length === 0 ? <p className="hint">No returned impact item has a selectable imported file.</p> : <>
            <label className="git-file-select">Affected file
              <select value={selectedFileId} onChange={(event) => setSelectedFileId(event.target.value)}>
                {files.map((file) => <option key={file.id} value={file.id}>{file.path}</option>)}
              </select>
            </label>
            <p className="hint">Only files in the imported snapshot can be selected. Deleted paths can still appear in commit details.</p>
            {fileLoading && <p role="status">Loading file history and co-changes…</p>}
            {fileError && <p className="error" role="alert">{fileError}</p>}
            {fileHistory && fileHistory.status.state === "AVAILABLE" && <>
              <h4>File commits</h4>
              <CommitList commits={fileHistory.commits} empty="No commits for this file in the inspected window." />
            </>}
            {fileHistory && fileHistory.status.state !== "AVAILABLE" && <p className="warnings">File history: {fileHistory.status.state}. {fileHistory.status.message}</p>}
            {cochanges && cochanges.status.state === "AVAILABLE" && <>
              <h4>Co-changed paths</h4>
              <p className="hint">Based on {cochanges.targetCommitCount} commits for the selected file in the inspected window.</p>
              {cochanges.files.length === 0 ? <p className="hint">No co-changed paths in that window.</p> : <ul className="cochange-list">{cochanges.files.map((file) => <li key={file.filePath}>
                <strong>{file.filePath}</strong><small>{file.sharedCommitCount} shared commits · strength {file.strength.toFixed(3)}</small>
              </li>)}</ul>}
            </>}
            {cochanges && cochanges.status.state !== "AVAILABLE" && <p className="warnings">Co-changes: {cochanges.status.state}. {cochanges.status.message}</p>}
          </>}
        </div>
      </div>
    </>}
  </section>;
}
