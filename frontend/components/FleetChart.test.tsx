import { render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { FleetChart } from "@/components/FleetChart";
import { api } from "@/lib/api";
import { minuteKpi, network } from "@/test/fixtures";
import type { MetroNetwork } from "@/lib/types";

/** The fixture network with a peak on the Red line from 08:00. */
const withPlan: MetroNetwork = {
  ...network,
  lines: [
    { ...network.lines[0], fleetPlan: [{ from: "06:00", trains: 2 }, { from: "08:00", trains: 4 }] },
    network.lines[1],
  ],
};

describe("FleetChart", () => {
  afterEach(() => vi.restoreAllMocks());

  it("asks for a whole day of minutes and waits for one with trains per line", async () => {
    const kpis = vi.spyOn(api, "kpis").mockResolvedValue([minuteKpi(480)]);
    render(<FleetChart network={withPlan} />);

    expect(await screen.findByText(/No minute with trains per line has closed yet/)).toBeTruthy();
    expect(kpis).toHaveBeenCalledWith(1440);
  });

  it("draws planned against running trains for each line", async () => {
    vi.spyOn(api, "kpis").mockResolvedValue([
      minuteKpi(475, { averageTrainsByLine: { RED: 2, BLUE: 1 } }),
      minuteKpi(480, { averageTrainsByLine: { RED: 3, BLUE: 1 } }),
    ]);
    render(<FleetChart network={withPlan} />);

    expect(await screen.findByRole("slider", { name: "Red Line" })).toBeTruthy();
    expect(screen.getByRole("slider", { name: "Blue Line" })).toBeTruthy();
    const legends = [...document.querySelectorAll(".chart-legend")].map((l) => l.textContent);
    // At 08:00 the plan asks for 4 trains while only 3 have come out of the depot.
    expect(legends[0]).toContain("running 3");
    expect(legends[0]).toContain("planned 4");
    expect(legends[1]).toContain("planned 1");
  });

  it("reports a failing KPI endpoint instead of charts", async () => {
    vi.spyOn(api, "kpis").mockRejectedValue(new Error("503 unavailable"));
    render(<FleetChart network={withPlan} />);

    expect(await screen.findByText(/KPIs unavailable: Error: 503 unavailable/)).toBeTruthy();
    expect(screen.queryByRole("slider")).toBeNull();
  });
});
