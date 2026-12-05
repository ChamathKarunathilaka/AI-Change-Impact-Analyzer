import { useEffect, useState, type FormEvent } from "react";
import { api, type Page, type Project } from "./api";

export default function RepositoryDashboard({
  onOpen,
}: {
  onOpen: (project: Project) => void;
}) {
  const [projects, setProjects] = useState<Page<Project>>();
  const [page, setPage] = useState(0);
  const [mode, setMode] = useState("zip");
  const [name, setName] = useState("");
  const [path, setPath] = useState("");
  const [archive, setArchive] = useState<File>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const load = () =>
    api<Page<Project>>(`/repositories?page=${page}`)
      .then(setProjects)
      .catch((e) => setError(e.message));
  useEffect(() => {
    void load();
  }, [page]);
  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError("");
    setNotice("");
    try {
      let project: Project;
      if (mode === "zip") {
        if (!archive) throw Error("Choose a ZIP archive.");
        const form = new FormData();
        form.append("name", name);
        form.append("archive", archive);
        project = await api<Project>("/repositories/upload", {
          method: "POST",
          body: form,
        });
      } else {
        project = await api<Project>("/repositories/local", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ name, path }),
        });
      }
      setNotice(
        `Imported ${project.fileCount} source files. ${project.skippedFiles} files skipped.`,
      );
      await load();
    } catch (e) {
      setError((e as Error).message);
      await load();
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <p className="eyebrow">WORKSPACE</p>
      <h1>Your repositories</h1>
      <p>Import a snapshot to explore its source and Java dependencies.</p>
      <section>
        <h2>Import repository</h2>
        <form onSubmit={submit} className="import-form">
          <label>
            Repository name
            <input
              value={name}
              maxLength={120}
              onChange={(e) => setName(e.target.value)}
              required
              placeholder="e.g. Spring Petclinic"
            />
          </label>
          <label>
            Source
            <select value={mode} onChange={(e) => setMode(e.target.value)}>
              <option value="zip">ZIP archive</option>
              <option value="local">Local directory</option>
            </select>
          </label>
          {mode === "zip" ? (
            <label>
              Archive
              <input
                type="file"
                accept=".zip"
                onChange={(e) => setArchive(e.target.files?.[0])}
                required
              />
            </label>
          ) : (
            <label>
              Directory inside server IMPORT_ROOT
              <input
                value={path}
                onChange={(e) => setPath(e.target.value)}
                required
                placeholder="Relative or absolute path"
              />
            </label>
          )}
          <button disabled={busy}>
            {busy ? "Importing…" : "Import repository"}
          </button>
        </form>
        <p className="hint">
          Read-only snapshot · UTF-8 source files · ZIP upload up to 50 MB
        </p>
      </section>
      {error && (
        <p role="alert" className="error">
          {error}
        </p>
      )}
      {notice && (
        <p role="status" className="notice">
          {notice}
        </p>
      )}
      <section>
        <div className="row">
          <h2>Repositories</h2>
          <button className="secondary" onClick={load}>
            Refresh
          </button>
        </div>
        {!projects ? (
          <p>Loading repositories…</p>
        ) : projects.items.length === 0 ? (
          <p>No repositories yet. Import a directory or ZIP archive above.</p>
        ) : (
          <div className="repo-list">
            {projects.items.map((p) => (
              <article key={p.id}>
                <div>
                  <h3>{p.name}</h3>
                  <p className="source-path">{p.source}</p>
                  <small>
                    {new Date(p.importedAt).toLocaleString()} · {p.fileCount}{" "}
                    files
                  </small>
                  {p.message && <p className="error">{p.message}</p>}
                </div>
                <span className="badge">{p.status}</span>
                <button
                  disabled={p.status !== "READY"}
                  onClick={() => onOpen(p)}
                >
                  Explore
                </button>
              </article>
            ))}
          </div>
        )}
        <div className="pagination">
          <button
            className="secondary"
            disabled={page === 0}
            onClick={() => setPage(page - 1)}
          >
            Previous
          </button>
          <span>
            Page {page + 1} · {projects?.totalElements ?? 0} repositories
          </span>
          <button
            className="secondary"
            disabled={!projects || page + 1 >= projects.totalPages}
            onClick={() => setPage(page + 1)}
          >
            Next
          </button>
        </div>
      </section>
    </>
  );
}
