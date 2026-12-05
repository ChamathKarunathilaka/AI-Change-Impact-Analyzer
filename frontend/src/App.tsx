import { useEffect, useState } from "react";
import RepositoryDashboard from "./RepositoryDashboard";
import type { Project } from "./api";
import Explorer from "./Explorer";
import ChangeImpactPanel from "./ChangeImpactPanel";
export default function App() {
  const [selected, setSelected] = useState<Project>();
  const [view, setView] = useState<"explore" | "changes">("explore");
  const [health, setHealth] = useState("Connecting");
  useEffect(() => {
    fetch("/api/health")
      .then((r) => {
        if (!r.ok) throw Error();
        return r.json();
      })
      .then((r) => setHealth(r.status))
      .catch(() => setHealth("Offline"));
  }, []);
  return (
    <>
      <header>
        <strong>Impact</strong>
        <span>Codebase intelligence</span>
        <small>Backend: {health}</small>
      </header>
      <main>
        {selected ? (
          <>
            <button
              className="secondary"
              onClick={() => {
                setSelected(undefined);
                setView("explore");
              }}
            >
              ← All repositories
            </button>
            <nav className="workspace-tabs" aria-label="Repository views">
              <button className={view === "explore" ? "active" : "secondary"}
                aria-current={view === "explore" ? "page" : undefined}
                onClick={() => setView("explore")}>Explore code</button>
              <button className={view === "changes" ? "active" : "secondary"}
                aria-current={view === "changes" ? "page" : undefined}
                onClick={() => setView("changes")}>Changes &amp; impact</button>
            </nav>
            {view === "explore" ? (
              <Explorer key={selected.id} project={selected} />
            ) : (
              <ChangeImpactPanel key={selected.id} project={selected} onExplore={() => setView("explore")} />
            )}
          </>
        ) : (
          <RepositoryDashboard onOpen={setSelected} />
        )}
      </main>
    </>
  );
}
