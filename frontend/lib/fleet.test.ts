import { describe, expect, it } from "vitest";
import { fleetSeries, minuteOfDay, plannedTrains } from "./fleet";
import { minuteKpi, network } from "@/test/fixtures";
import type { Line } from "./types";

const red = network.lines[0];
/** Red with a fleet plan: 2 trains from 06:00, 5 in the 07:30 peak, 3 from 10:00 to 23:00, 1 overnight. */
const planned: Line = {
  ...red,
  fleetPlan: [
    { from: "06:00", trains: 2 }, { from: "07:30", trains: 5 }, { from: "10:00", trains: 3 },
    { from: "23:00", trains: 1 },
  ],
};

describe("plannedTrains", () => {
  it("is the train count all day for a line without a plan", () => {
    expect(plannedTrains(red, 3 * 60)).toBe(2);
    expect(plannedTrains(red, 8 * 60)).toBe(2);
  });

  it("follows the period in force", () => {
    expect(plannedTrains(planned, 6 * 60)).toBe(2);
    expect(plannedTrains(planned, 7 * 60 + 29)).toBe(2);
    expect(plannedTrains(planned, 7 * 60 + 30)).toBe(5);
    expect(plannedTrains(planned, 12 * 60)).toBe(3);
    expect(plannedTrains(planned, 23 * 60 + 30)).toBe(1);
  });

  it("carries the last period on past midnight and repeats the plan the next day", () => {
    expect(plannedTrains(planned, 2 * 60)).toBe(1);
    expect(plannedTrains(planned, 24 * 60 + 8 * 60)).toBe(5);
  });

  it("reads HH:mm as minutes after midnight", () => {
    expect(minuteOfDay("07:30")).toBe(450);
    expect(minuteOfDay("00:00")).toBe(0);
  });
});

describe("fleetSeries", () => {
  it("pairs the plan with the running trains of each minute", () => {
    const kpis = [
      minuteKpi(449, { averageTrainsByLine: { RED: 2, BLUE: 1 } }),
      minuteKpi(450, { averageTrainsByLine: { RED: 2.5, BLUE: 1 } }),
      minuteKpi(451, { averageTrainsByLine: { RED: 3, BLUE: 1 } }),
    ];
    expect(fleetSeries(planned, kpis)).toEqual({
      labels: ["07:29", "07:30", "07:31"], planned: [2, 5, 5], running: [2, 2.5, 3],
    });
  });

  it("averages buckets of minutes, labelled with their first minute", () => {
    const kpis = [448, 449, 450, 451].map((m, i) => minuteKpi(m, { averageTrainsByLine: { RED: 2 + i } }));
    // Buckets 445–449 (only 07:28 and 07:29 reported) and 450–454.
    expect(fleetSeries(planned, kpis, 5)).toEqual({
      labels: ["07:28", "07:30"], planned: [2, 5], running: [2.5, 4.5],
    });
  });

  it("leaves out minutes that did not report the line instead of reading them as zero", () => {
    const kpis = [
      minuteKpi(480),
      minuteKpi(481, { averageTrainsByLine: {} }),
      minuteKpi(482, { averageTrainsByLine: { RED: 4 } }),
    ];
    expect(fleetSeries(planned, kpis).labels).toEqual(["08:02"]);
    expect(fleetSeries(network.lines[1], kpis).labels).toEqual([]);
  });
});
