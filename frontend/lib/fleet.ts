import type { Line, MinuteKpi } from "./types";

const MINUTES_PER_DAY = 24 * 60;

/** Minutes after midnight of an `HH:mm` time of day. */
export function minuteOfDay(clock: string): number {
  const [h, m] = clock.split(":").map(Number);
  return h * 60 + m;
}

/**
 * Trains the line should run at `minute` (minutes since midnight of the first simulated day): the fleet plan's period
 * in force then, or `trainCount` when the line has no plan. The last period carries on past midnight until the first
 * one starts, as in the backend's `Line.plannedTrains`.
 */
export function plannedTrains(line: Line, minute: number): number {
  const plan = line.fleetPlan ?? [];
  if (plan.length === 0) return line.trainCount;
  const time = ((minute % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY;
  let current = plan[plan.length - 1];
  for (const period of plan) {
    if (minuteOfDay(period.from) <= time) current = period;
  }
  return current.trains;
}

/** Planned and running trains of one line, one point per bucket of minutes. */
export interface FleetSeries { labels: string[]; planned: number[]; running: number[] }

/**
 * Planned against running trains of `line` over the given minutes, averaged over buckets of `bucketMinutes` so a whole
 * day stays readable (a bucket is labelled with the clock of its first minute). Minutes that did not report the line,
 * such as ones aggregated before the per-line count existed, are left out rather than read as zero trains.
 */
export function fleetSeries(line: Line, kpis: MinuteKpi[], bucketMinutes = 1): FleetSeries {
  const buckets = new Map<number, { label: string; planned: number; running: number; n: number }>();
  for (const k of kpis) {
    const running = k.averageTrainsByLine?.[line.id];
    if (running === undefined) continue;
    const key = Math.floor(k.minute / bucketMinutes);
    const b = buckets.get(key) ?? { label: k.clock, planned: 0, running: 0, n: 0 };
    b.planned += plannedTrains(line, k.minute);
    b.running += running;
    b.n++;
    buckets.set(key, b);
  }
  const ordered = [...buckets.entries()].sort(([a], [b]) => a - b).map(([, b]) => b);
  return {
    labels: ordered.map((b) => b.label),
    planned: ordered.map((b) => b.planned / b.n),
    running: ordered.map((b) => b.running / b.n),
  };
}
