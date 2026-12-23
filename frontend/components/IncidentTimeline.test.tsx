import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { IncidentTimeline } from "@/components/IncidentTimeline";
import { snapshot } from "@/test/fixtures";
import type { ActiveIncidentView } from "@/lib/types";

/** 08:00 in simulated seconds, the fixture snapshot's time. */
const NOW = 8 * 3600;

function incident(over: Partial<ActiveIncidentView> = {}): ActiveIncidentView {
  return {
    kind: "BREAKDOWN", subjectId: "RED-1", description: "RED-1 broken down",
    startedAt: NOW - 600, clearsAt: NOW + 600, remainingSeconds: 600, ...over,
  };
}

/** Left edge and width of each bar, in percent of the axis, rounded to one decimal. */
function bars(container: HTMLElement) {
  const pct = (v: string) => Math.round(parseFloat(v) * 10) / 10;
  return Array.from(container.querySelectorAll<HTMLElement>(".timeline-bar"))
    .map((b) => [pct(b.style.left), pct(b.style.width)]);
}

describe("IncidentTimeline", () => {
  it("renders nothing while no incident is in force", () => {
    const { container } = render(<IncidentTimeline snapshot={snapshot()} />);
    expect(container.innerHTML).toBe("");
  });

  it("names each incident by kind and description and shows the time left", () => {
    render(<IncidentTimeline snapshot={snapshot({ activeIncidents: [
      incident(),
      incident({ kind: "STATION_CLOSURE", subjectId: "S2", description: "Station S2 closed", remainingSeconds: 125 }),
    ] })} />);

    expect(screen.getByRole("region", { name: "Incident clearing timeline" })).toBeTruthy();
    expect(screen.getByText("Breakdown")).toBeTruthy();
    expect(screen.getByText("Station closed")).toBeTruthy();
    expect(screen.getByText("10m 00s")).toBeTruthy();
    expect(screen.getByText("2m 05s")).toBeTruthy();
  });

  it("splits each bar into elapsed and remaining parts on an axis from the oldest start to the last clearing", () => {
    // Axis 07:50 to 08:20: the first incident spans 07:50-08:10, the second 08:00-08:20.
    const { container } = render(<IncidentTimeline snapshot={snapshot({ activeIncidents: [
      incident(),
      incident({ subjectId: "RED-2", description: "RED-2 broken down", startedAt: NOW, clearsAt: NOW + 1200 }),
    ] })} />);

    // Elapsed then remaining part of each incident.
    expect(bars(container)).toEqual([[0, 33.3], [33.3, 33.3], [33.3, 0], [33.3, 66.7]]);
    expect(screen.getByText("07:50")).toBeTruthy();
    expect(screen.getByText("now 08:00")).toBeTruthy();
    expect(screen.getByText("08:20")).toBeTruthy();
  });

  it("lists the incidents and says when each began and clears, with the bars hidden from screen readers", () => {
    const { container } = render(<IncidentTimeline snapshot={snapshot({ activeIncidents: [
      incident(),
      incident({ kind: "POWER_FAILURE", subjectId: "S3-S4", description: "Power cut S3-S4", startedAt: NOW - 60,
                 clearsAt: NOW + 1500, remainingSeconds: 1500 }),
    ] })} />);

    const rows = within(screen.getByRole("list")).getAllByRole("listitem");
    expect(rows.map((r) => r.textContent)).toEqual([
      "Breakdown RED-1 broken down10m 00s left, began 07:50, clears 08:10",
      "Power failure Power cut S3-S425m 00s left, began 07:59, clears 08:25",
    ]);
    // The clearing time is drawn, not only spoken, because touch screens never show hover titles.
    const clears = Array.from(container.querySelectorAll(".timeline-clears"));
    expect(clears.map((c) => [c.textContent, c.closest(".sr-only")])).toEqual([["clears 08:10", null], ["clears 08:25", null]]);
    const hidden = Array.from(container.querySelectorAll('[aria-hidden="true"]'));
    expect(hidden.map((h) => h.className)).toEqual(["timeline-track", "timeline-track", "timeline-axis muted"]);
  });
});
