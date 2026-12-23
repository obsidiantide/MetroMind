"use client";
import { clock, duration } from "@/lib/format";
import type { ActiveIncidentView, IncidentKind, Snapshot } from "@/lib/types";

const KIND_COLOR: Record<IncidentKind, string> = {
  TRAIN_DELAY: "var(--warn)",
  BREAKDOWN: "var(--bad)",
  SECTION_CLOSURE: "#a371f7",
  STATION_CLOSURE: "#58a6ff",
  DOOR_FAULT: "#db6d28",
  POWER_FAILURE: "#e3b341",
};
const KIND_LABEL: Record<IncidentKind, string> = {
  TRAIN_DELAY: "Delay",
  BREAKDOWN: "Breakdown",
  SECTION_CLOSURE: "Track closed",
  STATION_CLOSURE: "Station closed",
  DOOR_FAULT: "Door fault",
  POWER_FAILURE: "Power failure",
};

/**
 * Gantt-style view of the incidents in force: each bar runs from when the incident began to when it clears on its
 * own, on a shared time axis that starts at the oldest incident and ends at the last clearing time.
 *
 * <p>The incidents form an ordered list. Each row shows its clearing time as text under the countdown, so it can be
 * read on a touch screen where hover titles never show, and also tells screen readers, which skip the bars and the
 * axis, when the incident began.
 */
export function IncidentTimeline({ snapshot }: { snapshot: Snapshot }) {
  const incidents: ActiveIncidentView[] = snapshot.activeIncidents ?? [];
  if (incidents.length === 0) return null;
  const now = snapshot.simTime;
  const from = Math.min(...incidents.map((i) => i.startedAt));
  const to = Math.max(...incidents.map((i) => i.clearsAt));
  const span = Math.max(1, to - from);
  const pct = (t: number) => `${((t - from) / span) * 100}%`;
  const width = (a: number, b: number) => `${(Math.max(0, b - a) / span) * 100}%`;

  return (
    <section className="panel" aria-label="Incident clearing timeline">
      <h2>Incidents clearing</h2>
      {/* role="list" keeps the list for VoiceOver, which drops it from lists styled with list-style: none. */}
      <ol className="timeline" role="list">
        {incidents.map((i) => (
          <li key={`${i.kind}-${i.subjectId}-${i.startedAt}`} className="timeline-row">
            <span title={i.description}>
              <b style={{ color: KIND_COLOR[i.kind] }}>{KIND_LABEL[i.kind]}</b> {i.description}
            </span>
            {/* The bars repeat the times spoken below, so screen readers skip them. */}
            <div className="timeline-track" aria-hidden="true">
              <div className="timeline-bar timeline-elapsed"
                   style={{ left: pct(i.startedAt), width: width(i.startedAt, now), background: KIND_COLOR[i.kind] }} />
              <div className="timeline-bar"
                   style={{ left: pct(now), width: width(now, i.clearsAt), background: KIND_COLOR[i.kind] }} />
            </div>
            <span className="muted timeline-left">
              {duration(i.remainingSeconds)}
              <span className="sr-only"> left, began {clock(i.startedAt)}, </span>
              <small className="timeline-clears">clears {clock(i.clearsAt)}</small>
            </span>
          </li>
        ))}
      </ol>
      <div className="timeline-axis muted" aria-hidden="true">
        <span>{clock(from)}</span>
        <span>now {clock(now)}</span>
        <span>{clock(to)}</span>
      </div>
    </section>
  );
}
