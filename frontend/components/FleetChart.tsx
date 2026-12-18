"use client";
import { useEffect, useState } from "react";
import { LineChart } from "@/components/LineChart";
import { api } from "@/lib/api";
import { fleetSeries } from "@/lib/fleet";
import type { MetroNetwork, MinuteKpi } from "@/lib/types";

/** A whole simulated day of minutes, the most the KPI endpoint returns. */
const MINUTES = 24 * 60;
/** Five-minute points keep a day to under 300 per line. */
const BUCKET_MINUTES = 5;
/** At the default speed (10x) five simulated minutes pass every 30 s, so a point is added on every refresh. */
const REFRESH_MS = 30_000;
/** Until the first minute with trains per line has closed, look again as often as the KPI charts do. */
const FIRST_MINUTE_REFRESH_MS = 6000;

const reportsLines = (kpis: MinuteKpi[]) =>
  kpis.some((k) => Object.keys(k.averageTrainsByLine ?? {}).length > 0);

/**
 * Planned against running trains per line over the last simulated day: the plan comes from each line's fleet plan in
 * the network, the running count from the per-minute KPIs aggregated from telemetry.
 */
export function FleetChart({ network }: { network: MetroNetwork }) {
  const [kpis, setKpis] = useState<MinuteKpi[]>([]);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const load = () =>
      api.kpis(MINUTES)
        .then((k) => {
          if (cancelled) return;
          setKpis(k);
          setError(null);
          timer = setTimeout(load, reportsLines(k) ? REFRESH_MS : FIRST_MINUTE_REFRESH_MS);
        })
        .catch((e) => {
          if (cancelled) return;
          setError(String(e));
          timer = setTimeout(load, REFRESH_MS);
        });
    void load();
    return () => { cancelled = true; clearTimeout(timer); };
  }, []);

  const charts = network.lines
    .map((line) => ({ line, series: fleetSeries(line, kpis, BUCKET_MINUTES) }))
    .filter(({ series }) => series.labels.length > 0);
  return (
    <section className="panel" aria-label="Planned and running trains">
      <h2>Fleet plan · planned vs running trains</h2>
      {error && <p className="muted">KPIs unavailable: {error}</p>}
      {!error && charts.length === 0 && <p className="muted">No minute with trains per line has closed yet…</p>}
      {charts.length > 0 && (
        <div className="charts">
          {charts.map(({ line, series }) => (
            <LineChart key={line.id} title={line.name} unit="" labels={series.labels} series={[
              { label: "running", color: line.color, values: series.running },
              { label: "planned", color: "var(--muted)", values: series.planned, dashed: true },
            ]} />
          ))}
        </div>
      )}
    </section>
  );
}
