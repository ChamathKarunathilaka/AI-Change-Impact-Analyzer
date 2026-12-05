import { useEffect, useState } from "react";
import { api } from "./api";
interface Summary {
  status: string;
  analyzedAt: string;
  javaFiles: number;
  parsedFiles: number;
  typeCount: number;
  methodCount: number;
  relationshipCount: number;
  unresolvedCount: number;
  warnings: string[];
}
interface CodeType {
  id: string;
  fileId: string;
  qualifiedName: string;
  kind: string;
  startLine: number;
  endLine: number;
}
interface Method {
  id: string;
  signature: string;
  returnType: string;
  startLine: number;
}
interface Relationship {
  id: string;
  sourceName: string;
  targetName: string;
  kind: string;
  resolution: string;
  lineNumber: number;
  evidence: string;
}
export default function AnalysisPanel({
  repositoryId,
  onFile,
}: {
  repositoryId: string;
  onFile: (id: string) => void;
}) {
  const base = `/repositories/${repositoryId}`;
  const [summary, setSummary] = useState<Summary>();
  const [types, setTypes] = useState<CodeType[]>([]);
  const [selected, setSelected] = useState("");
  const [methods, setMethods] = useState<Method[]>([]);
  const [relations, setRelations] = useState<Relationship[]>([]);
  const [direction, setDirection] = useState("dependencies");
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [filter, setFilter] = useState("");
  const [relationPage, setRelationPage] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    fetch(`/api${base}/analysis`, { signal: controller.signal })
      .then(async (response) => {
        if (response.status === 404) return;
        if (!response.ok) throw Error("Could not load saved analysis.");
        setSummary(await response.json());
        setTypes(
          await api<CodeType[]>(`${base}/classes`, {
            signal: controller.signal,
          }),
        );
      })
      .catch((e) => {
        if (e.name !== "AbortError") setError(e.message);
      });
    return () => controller.abort();
  }, [base]);
  useEffect(() => {
    if (!selected) return;
    const controller = new AbortController();
    setLoading(true);
    setError("");
    setRelationPage(0);
    Promise.all([
      api<Method[]>(`${base}/classes/${selected}/methods`, {
        signal: controller.signal,
      }),
      api<Relationship[]>(`${base}/classes/${selected}/${direction}`, {
        signal: controller.signal,
      }),
    ])
      .then(([m, r]) => {
        setMethods(m);
        setRelations(r);
      })
      .catch((e) => {
        if (e.name !== "AbortError") setError(e.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [base, selected, direction]);
  async function analyze() {
    setBusy(true);
    setError("");
    setSelected("");
    try {
      setSummary(
        await api<Summary>(`${base}/analysis?force=${!!summary}`, {
          method: "POST",
        }),
      );
      setTypes(await api<CodeType[]>(`${base}/classes`));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  const type = types.find((t) => t.id === selected);
  return (
    <section>
      <div className="row">
        <div>
          <h2>Java structure & dependencies</h2>
          <p className="hint">
            Static source analysis. References to missing libraries may remain
            unresolved.
          </p>
        </div>
        <button onClick={analyze} disabled={busy}>
          {busy ? "Analyzing…" : summary ? "Reanalyze" : "Analyze Java"}
        </button>
      </div>
      {error && (
        <p className="error" role="alert">
          {error}
        </p>
      )}
      {!summary ? (
        <p>Run analysis to inspect types, methods, and direct dependencies.</p>
      ) : (
        <>
          <div className="metrics">
            <span>
              <strong>{summary.typeCount}</strong> Types
            </span>
            <span>
              <strong>{summary.methodCount}</strong> Methods
            </span>
            <span>
              <strong>{summary.relationshipCount}</strong> References
            </span>
            <span>
              <strong>{summary.unresolvedCount}</strong> Unresolved / ambiguous
            </span>
          </div>
          <p className="hint">
            {summary.status} · {summary.parsedFiles}/{summary.javaFiles} Java
            files parsed · Saved {new Date(summary.analyzedAt).toLocaleString()}
          </p>
          {summary.warnings.length > 0 && (
            <details className="warnings">
              <summary>
                Analysis diagnostics ({summary.warnings.length})
              </summary>
              <ul>
                {summary.warnings.map((w, i) => (
                  <li key={i}>{w}</li>
                ))}
              </ul>
            </details>
          )}
          <div className="analysis-grid">
            <div>
              <label>
                Filter types
                <input
                  value={filter}
                  onChange={(e) => setFilter(e.target.value)}
                  placeholder="Class or interface name"
                />
              </label>
              <div className="type-list">
                {types
                  .filter((t) =>
                    t.qualifiedName
                      .toLowerCase()
                      .includes(filter.toLowerCase()),
                  )
                  .map((t) => (
                    <button
                      key={t.id}
                      className={
                        selected === t.id ? "type-choice active" : "type-choice"
                      }
                      onClick={() => setSelected(t.id)}
                    >
                      <small>{t.kind}</small>
                      {t.qualifiedName}
                    </button>
                  ))}
              </div>
            </div>
            <div className="type-detail">
              {!type ? (
                <p>Select a type to inspect its methods and relationships.</p>
              ) : loading ? (
                <p role="status">Loading relationships…</p>
              ) : (
                <>
                  <div className="row">
                    <h3>{type.qualifiedName}</h3>
                    <button
                      className="secondary"
                      onClick={() => onFile(type.fileId)}
                    >
                      View source
                    </button>
                  </div>
                  <p className="hint">
                    {type.kind} · Lines {type.startLine}–{type.endLine}
                  </p>
                  <h4>Declared methods / constructors</h4>
                  {methods.length ? (
                    <ul className="methods">
                      {methods.map((m) => (
                        <li key={m.id}>
                          <code>{m.signature}</code>
                          <small>
                            {m.returnType} · line {m.startLine}
                          </small>
                        </li>
                      ))}
                    </ul>
                  ) : (
                    <p className="hint">No declared methods.</p>
                  )}
                  <div className="row">
                    <h4>Relationships ({relations.length})</h4>
                    <select
                      aria-label="Relationship direction"
                      value={direction}
                      onChange={(e) => setDirection(e.target.value)}
                    >
                      <option value="dependencies">Dependencies →</option>
                      <option value="dependents">← Dependents</option>
                    </select>
                  </div>
                  <div className="relationship-list">
                    {relations
                      .slice(relationPage * 30, (relationPage + 1) * 30)
                      .map((r) => (
                        <article key={r.id}>
                          <div className="row">
                            <span className="badge">{r.kind}</span>
                            <small>
                              {r.resolution} · line {r.lineNumber}
                            </small>
                          </div>
                          <p>
                            {direction === "dependents"
                              ? r.sourceName
                              : r.targetName}
                          </p>
                          <code>{r.evidence}</code>
                        </article>
                      ))}
                    {!relations.length && (
                      <p className="hint">
                        No relationships found in this direction.
                      </p>
                    )}
                  </div>
                  <div className="pagination">
                    <button
                      className="secondary"
                      disabled={relationPage === 0}
                      onClick={() => setRelationPage(relationPage - 1)}
                    >
                      Previous
                    </button>
                    <span>Page {relationPage + 1}</span>
                    <button
                      className="secondary"
                      disabled={(relationPage + 1) * 30 >= relations.length}
                      onClick={() => setRelationPage(relationPage + 1)}
                    >
                      Next
                    </button>
                  </div>
                </>
              )}
            </div>
          </div>
        </>
      )}
    </section>
  );
}
