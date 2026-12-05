import { useEffect, useState } from "react";
import { api, type FileInfo, type Page, type Project } from "./api";
import AnalysisPanel from "./AnalysisPanel";

interface TreeNode {
  name: string;
  path: string;
  kind: string;
  fileId: string | null;
  children: TreeNode[];
}
interface SourceChunk {
  fileId: string;
  startLine: number;
  totalLines: number;
  lines: string[];
  hasMore: boolean;
  nextStartLine: number;
}
function FileTree({
  nodes,
  selected,
  onSelect,
}: {
  nodes: TreeNode[];
  selected?: string;
  onSelect: (id: string) => void;
}) {
  return (
    <ul className="file-tree">
      {nodes.map((n) => (
        <li key={n.path}>
          {n.kind === "directory" ? (
            <details open>
              <summary>{n.name}</summary>
              <FileTree
                nodes={n.children}
                selected={selected}
                onSelect={onSelect}
              />
            </details>
          ) : (
            <button
              className={n.fileId === selected ? "file active" : "file"}
              title={n.path}
              onClick={() => onSelect(n.fileId!)}
            >
              {n.name}
            </button>
          )}
        </li>
      ))}
    </ul>
  );
}
export default function Explorer({ project }: { project: Project }) {
  const [tree, setTree] = useState<TreeNode[]>([]);
  const [directory, setDirectory] = useState("");
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<Page<FileInfo>>();
  const [searchPage, setSearchPage] = useState(0);
  const [fileId, setFileId] = useState<string>();
  const [metadata, setMetadata] = useState<FileInfo>();
  const [source, setSource] = useState<SourceChunk>();
  const [startLine, setStartLine] = useState(1);
  const [history, setHistory] = useState<number[]>([]);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);
  const [treeLoading, setTreeLoading] = useState(false);
  const base = `/repositories/${project.id}`;
  useEffect(() => {
    const controller = new AbortController();
    setTreeLoading(true);
    setError("");
    api<TreeNode[]>(`${base}/tree?path=${encodeURIComponent(directory)}`, {
      signal: controller.signal,
    })
      .then(setTree)
      .catch((e) => {
        if (e.name !== "AbortError") setError(e.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setTreeLoading(false);
      });
    return () => controller.abort();
  }, [base, directory]);
  useEffect(() => {
    const controller = new AbortController();
    setResults(undefined);
    if (!query.trim()) return () => controller.abort();
    const timer = setTimeout(() => {
      api<Page<FileInfo>>(
        `${base}/files?query=${encodeURIComponent(query)}&page=${searchPage}&size=30`,
        { signal: controller.signal },
      )
        .then(setResults)
        .catch((e) => {
          if (e.name !== "AbortError") setError(e.message);
        });
    }, 250);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [base, query, searchPage]);
  useEffect(() => {
    if (!fileId) return;
    const controller = new AbortController();
    setLoading(true);
    setError("");
    setSource(undefined);
    Promise.all([
      api<FileInfo>(`${base}/files/${fileId}`, { signal: controller.signal }),
      api<SourceChunk>(
        `${base}/files/${fileId}/content?startLine=${startLine}`,
        { signal: controller.signal },
      ),
    ])
      .then(([file, chunk]) => {
        setMetadata(file);
        setSource(chunk);
      })
      .catch((e) => {
        if (e.name !== "AbortError") setError(e.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [base, fileId, startLine]);
  function select(id: string) {
    if (id !== fileId) setMetadata(undefined);
    setFileId(id);
    setStartLine(1);
    setHistory([]);
  }
  function navigateDirectory(path: string) {
    setDirectory(path);
    setFileId(undefined);
    setMetadata(undefined);
    setSource(undefined);
    setQuery("");
  }
  const crumbPath = metadata?.parentDirectory ?? directory;
  return (
    <>
      <div className="row">
        <div>
          <p className="eyebrow">REPOSITORY EXPLORER</p>
          <h1>{project.name}</h1>
          <p>{project.fileCount} source files · Read-only snapshot</p>
        </div>
      </div>
      {error && (
        <p role="alert" className="error">
          {error}
        </p>
      )}
      <nav className="breadcrumbs" aria-label="Directory breadcrumbs">
        <button onClick={() => navigateDirectory("")}>Root</button>
        {crumbPath
          .split("/")
          .filter(Boolean)
          .map((part, i, parts) => (
            <span key={i}>
              {" "}
              /{" "}
              <button
                onClick={() =>
                  navigateDirectory(parts.slice(0, i + 1).join("/"))
                }
              >
                {part}
              </button>
            </span>
          ))}
        {metadata && <span> / {metadata.fileName}</span>}
      </nav>
      <div className="explorer">
        <aside>
          <label>
            Find a file
            <input
              type="search"
              value={query}
              placeholder="Search by path…"
              onChange={(e) => {
                setQuery(e.target.value);
                setSearchPage(0);
              }}
            />
          </label>
          <div className="tree-area">
            {query.trim() ? (
              !results ? (
                <p>Searching…</p>
              ) : (
                <>
                  <p className="hint">{results.totalElements} matches</p>
                  {results.items.map((f) => (
                    <button
                      className="search-result"
                      key={f.id}
                      onClick={() => select(f.id)}
                    >
                      {f.relativePath}
                    </button>
                  ))}
                  <div className="pagination">
                    <button
                      disabled={searchPage === 0}
                      onClick={() => setSearchPage(searchPage - 1)}
                    >
                      ←
                    </button>
                    <button
                      disabled={searchPage + 1 >= results.totalPages}
                      onClick={() => setSearchPage(searchPage + 1)}
                    >
                      →
                    </button>
                  </div>
                </>
              )
            ) : treeLoading ? (
              <p>Loading tree…</p>
            ) : (
              <FileTree nodes={tree} selected={fileId} onSelect={select} />
            )}
          </div>
        </aside>
        <div className="source-panel">
          {!fileId ? (
            <div className="empty-view">
              <h2>Explore your codebase</h2>
              <p>Select a source file from the tree or search by path.</p>
            </div>
          ) : loading ? (
            <p className="empty-view" role="status">
              Loading source…
            </p>
          ) : source && metadata ? (
            <>
              <div className="source-header">
                <strong>{metadata.fileName}</strong>
                <span className="badge">READ ONLY</span>
                <small>
                  {metadata.language} · {metadata.sizeBytes.toLocaleString()}{" "}
                  bytes · {metadata.lineCount} lines
                </small>
              </div>
              <div
                className="code-scroll"
                tabIndex={0}
                aria-label={`Source code for ${metadata.relativePath}`}
              >
                <pre>
                  {source.lines.map((line, i) => (
                    <div className="code-line" key={source.startLine + i}>
                      <span className="line-number" aria-hidden="true">
                        {source.startLine + i}
                      </span>
                      <code>{line || " "}</code>
                    </div>
                  ))}
                </pre>
                {source.totalLines === 0 && <p className="hint">Empty file</p>}
              </div>
              <div className="pagination source-footer">
                <span>
                  {source.lines.length
                    ? `Lines ${source.startLine}–${source.nextStartLine - 1} of ${source.totalLines}`
                    : "0 lines"}
                </span>
                <button
                  className="secondary"
                  disabled={history.length === 0}
                  onClick={() => {
                    setStartLine(history[history.length - 1]);
                    setHistory(history.slice(0, -1));
                  }}
                >
                  Previous
                </button>
                <button
                  className="secondary"
                  disabled={!source.hasMore}
                  onClick={() => {
                    setHistory([...history, startLine]);
                    setStartLine(source.nextStartLine);
                  }}
                >
                  Next
                </button>
              </div>
            </>
          ) : (
            <p className="empty-view">Source could not be loaded.</p>
          )}
        </div>
      </div>
      <AnalysisPanel
        repositoryId={project.id}
        onFile={(id) => {
          select(id);
          window.scrollTo({ top: 0, behavior: "instant" });
        }}
      />
    </>
  );
}
