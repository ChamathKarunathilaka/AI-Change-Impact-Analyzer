import { useEffect, useMemo, useRef, useState, type PointerEvent } from "react";
import { api, type ImpactAnalysis, type ImpactItem, type StructureGraph } from "./api";

const WIDTH = 1080;
const HEIGHT = 620;
const NODE_WIDTH = 220;
const NODE_HEIGHT = 70;

function nodeId(item: ImpactItem, level: StructureGraph["level"]): string | null {
  if (level === "file") return item.entity.fileId;
  if (item.entity.kind === "FILE") return null;
  return item.entity.kind === "METHOD" ? item.entity.classId : item.entity.id;
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : "Could not load the Java structure graph.";
}

export default function ImpactGraph({ repositoryId, impact }: { repositoryId: string; impact: ImpactAnalysis }) {
  const [level, setLevel] = useState<StructureGraph["level"]>("file");
  const [expanded, setExpanded] = useState(false);
  const [graph, setGraph] = useState<StructureGraph>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [version, setVersion] = useState(0);
  const [selectedId, setSelectedId] = useState<string>();
  const [view, setView] = useState({ x: 0, y: 0, scale: 1 });
  const drag = useRef<{ x: number; y: number; offsetX: number; offsetY: number } | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    setGraph(undefined);
    setSelectedId(undefined);
    api<StructureGraph>(`/repositories/${repositoryId}/graph?level=${level}`, { signal: controller.signal })
      .then(setGraph)
      .catch((cause: unknown) => { if (!controller.signal.aborted) setError(errorMessage(cause)); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [repositoryId, level, version]);

  const affected = useMemo(() => {
    const byNode = new Map<string, ImpactItem[]>();
    for (const item of impact.result.items) {
      const id = nodeId(item, level);
      if (id) byNode.set(id, [...(byNode.get(id) ?? []), item]);
    }
    return byNode;
  }, [impact, level]);

  const visible = useMemo(() => {
    if (!graph) return [];
    const nodeIds = new Set(graph.nodes.map((node) => node.id));
    const affectedIds = new Set([...affected.keys()].filter((id) => nodeIds.has(id)));
    const neighbors = new Set<string>();
    for (const edge of graph.edges) {
      if (affectedIds.has(edge.source)) neighbors.add(edge.target);
      if (affectedIds.has(edge.target)) neighbors.add(edge.source);
    }
    const priority = (id: string) => affectedIds.has(id) ? 0 : neighbors.has(id) ? 1 : 2;
    return [...graph.nodes].sort((a, b) => priority(a.id) - priority(b.id) || a.label.localeCompare(b.label))
      .slice(0, expanded ? 80 : 24);
  }, [graph, affected, expanded]);

  const positions = useMemo(() => new Map(visible.map((node, index) => [node.id, {
    x: 30 + (index % 4) * 265,
    y: 55 + Math.floor(index / 4) * 112,
  }])), [visible]);
  const layoutHeight = 90 + Math.ceil(visible.length / 4) * 112;
  const fitScale = Math.min(1, (HEIGHT - 30) / layoutHeight);
  const fitX = (WIDTH - WIDTH * fitScale) / 2;

  useEffect(() => {
    setView({ x: fitX, y: 0, scale: fitScale });
  }, [fitScale, fitX, level, expanded]);

  const selectedNode = visible.find((node) => node.id === selectedId);
  const selectedItems = selectedId ? affected.get(selectedId) ?? [] : [];
  const visibleIds = new Set(visible.map((node) => node.id));
  const visibleEdges = graph?.edges.filter((edge) => visibleIds.has(edge.source) && visibleIds.has(edge.target)) ?? [];
  const unmapped = graph ? impact.result.items.filter((item) => !visibleIds.has(nodeId(item, level) ?? "")).length : 0;

  function zoom(factor: number) {
    setView((current) => {
      const scale = Math.max(0.25, Math.min(3, current.scale * factor));
      const ratio = scale / current.scale;
      return { scale, x: WIDTH / 2 - (WIDTH / 2 - current.x) * ratio, y: HEIGHT / 2 - (HEIGHT / 2 - current.y) * ratio };
    });
  }

  function startPan(event: PointerEvent<SVGSVGElement>) {
    if (event.button !== 0) return;
    if ((event.target as Element).closest(".graph-node")) return;
    event.currentTarget.setPointerCapture(event.pointerId);
    drag.current = { x: event.clientX, y: event.clientY, offsetX: view.x, offsetY: view.y };
  }

  function movePan(event: PointerEvent<SVGSVGElement>) {
    if (!drag.current) return;
    const rect = event.currentTarget.getBoundingClientRect();
    setView((current) => ({ ...current,
      x: drag.current!.offsetX + (event.clientX - drag.current!.x) * WIDTH / rect.width,
      y: drag.current!.offsetY + (event.clientY - drag.current!.y) * HEIGHT / rect.height,
    }));
  }

  return (
    <section className="report-section" aria-labelledby="graph-heading">
      <div className="row report-heading">
        <div>
          <h2 id="graph-heading">Java dependency graph</h2>
          <p className="hint">Repository-wide saved Java structure. Nodes containing returned impact items are highlighted; arrows point from a dependent to its dependency.</p>
        </div>
        <div className="graph-controls">
          <label>Graph level
            <select value={level} onChange={(event) => setLevel(event.target.value as StructureGraph["level"])}>
              <option value="file">Files</option>
              <option value="class">Types</option>
            </select>
          </label>
          <button type="button" className="secondary" onClick={() => zoom(1.25)} aria-label="Zoom in">+</button>
          <button type="button" className="secondary" onClick={() => zoom(0.8)} aria-label="Zoom out">−</button>
          <button type="button" className="secondary" onClick={() => setView({ x: fitX, y: 0, scale: fitScale })}>Fit</button>
        </div>
      </div>
      {impact.stale && <p className="warnings" role="status">This impact snapshot is stale. The graph uses the latest saved Java structure, so its overlay may omit older impact IDs.</p>}
      {loading ? <p role="status">Loading structure graph…</p> : error ? (
        <p className="error" role="alert">{error} <button type="button" className="secondary" onClick={() => setVersion((value) => value + 1)}>Retry graph</button></p>
      ) : !graph || graph.nodes.length === 0 ? (
        <p className="empty-state">No Java {level === "file" ? "files" : "types"} are available in the saved structure graph.</p>
      ) : (
        <>
          <p className="hint">Showing {visible.length} of {graph.nodes.length} structure nodes and {visibleEdges.length} edges among them.
            {unmapped > 0 && ` ${unmapped} returned impact items have no visible ${level} node.`}
            {impact.result.truncated && " The impact overlay is limited by the truncated result."}
          </p>
          {graph.nodes.length > 24 && <button type="button" className="secondary" onClick={() => setExpanded((value) => !value)}>{expanded ? "Show focused graph" : "Show more structure nodes"}</button>}
          {expanded && graph.nodes.length > 80 && <p className="hint">The graph view is capped at 80 nodes; the backend may contain more structure.</p>}
          <div className="graph-layout">
            <svg className="impact-graph" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} role="group" aria-label={`Interactive ${level} dependency graph`}
              onPointerDown={startPan} onPointerMove={movePan} onPointerUp={() => { drag.current = null; }} onPointerCancel={() => { drag.current = null; }}>
              <defs><marker id="impact-arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto"><path d="M0 0 L8 4 L0 8 Z" fill="#8da2b5" /></marker></defs>
              <g transform={`translate(${view.x} ${view.y}) scale(${view.scale})`}>
                {visibleEdges.map((edge, index) => {
                  const source = positions.get(edge.source)!;
                  const target = positions.get(edge.target)!;
                  const x1 = source.x + NODE_WIDTH / 2;
                  const y1 = source.y + NODE_HEIGHT / 2;
                  const x2 = target.x + NODE_WIDTH / 2;
                  const y2 = target.y + NODE_HEIGHT / 2;
                  const distance = Math.hypot(x2 - x1, y2 - y1) || 1;
                  const inset = 75;
                  const focused = selectedId && (edge.source === selectedId || edge.target === selectedId);
                  return <line key={`${edge.source}-${edge.target}-${index}`} x1={x1 + (x2 - x1) * inset / distance} y1={y1 + (y2 - y1) * inset / distance}
                    x2={x2 - (x2 - x1) * inset / distance} y2={y2 - (y2 - y1) * inset / distance}
                    className={focused ? "graph-edge focused" : "graph-edge"} markerEnd="url(#impact-arrow)">
                    <title>{`${graph.nodes.find((node) => node.id === edge.source)?.label} → ${graph.nodes.find((node) => node.id === edge.target)?.label}: ${edge.kinds.join(", ")} (${edge.occurrences} occurrences)`}</title>
                  </line>;
                })}
                {visible.map((node) => {
                  const position = positions.get(node.id)!;
                  const items = affected.get(node.id) ?? [];
                  const categories = [...new Set(items.map((item) => item.level))];
                  return <g key={node.id} role="button" tabIndex={0} aria-label={`${node.label}, ${items.length} affected items`}
                    className={selectedId === node.id ? "graph-node selected" : items.length ? "graph-node affected" : "graph-node"}
                    onClick={() => setSelectedId(node.id)} onKeyDown={(event) => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); setSelectedId(node.id); } }}>
                    <rect x={position.x} y={position.y} width={NODE_WIDTH} height={NODE_HEIGHT} rx="8" />
                    <title>{node.label}</title>
                    <text x={position.x + 12} y={position.y + 28}>{node.label.length > 29 ? `${node.label.slice(0, 28)}…` : node.label}</text>
                    <text className="graph-node-meta" x={position.x + 12} y={position.y + 51}>{categories.length ? `Items: ${categories.join(" · ")}` : node.kind}</text>
                  </g>;
                })}
              </g>
            </svg>
            <aside className="graph-inspector" aria-live="polite">
              {selectedNode ? <>
                <h3>{selectedNode.label}</h3>
                <p className="hint">{selectedNode.kind} · {level === "class" ? "Type" : "File"} node</p>
                {selectedItems.length === 0 ? <p>No returned impact item maps to this node.</p> : selectedItems.map((item) => <div className="graph-impact" key={item.evidenceId}>
                  <span className={`impact-level level-${item.level.toLowerCase()}`}>{item.level}</span>
                  <strong>{item.entity.name}</strong>
                  <p className="source-path">{item.entity.filePath}</p>
                  <p>{item.reason}</p>
                  {item.path.length > 0 && <p className="impact-path">Evidence path: {item.path.join(" → ")}</p>}
                  {item.evidence.length > 0 && <ul className="evidence-list">{item.evidence.map((evidence, index) => <li key={index}>{evidence.kind}: {evidence.detail}{evidence.lineNumber > 0 ? ` (line ${evidence.lineNumber})` : ""}</li>)}</ul>}
                </div>)}
                <h4>Direct structure links</h4>
                <ul className="graph-links">{visibleEdges.filter((edge) => edge.source === selectedNode.id || edge.target === selectedNode.id).map((edge, index) => <li key={index}>
                  {graph.nodes.find((node) => node.id === edge.source)?.label} → {graph.nodes.find((node) => node.id === edge.target)?.label} · {edge.kinds.join(", ")} ({edge.occurrences})
                </li>)}</ul>
              </> : <p>Select a node to inspect its actual impact items and structure links. Drag the graph to pan.</p>}
            </aside>
          </div>
        </>
      )}
    </section>
  );
}
