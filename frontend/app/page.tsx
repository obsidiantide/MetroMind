"use client";
import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { ControlPanel, type WhatIfRequest } from "@/components/ControlPanel";
import { DetailDrawer, type Selection, type TrainWhatIf } from "@/components/DetailDrawer";
import { IncidentTimeline } from "@/components/IncidentTimeline";
import { FleetChart } from "@/components/FleetChart";
import { KpiCharts } from "@/components/KpiCharts";
import { MetroMap, type WaitHeat } from "@/components/MetroMap";
import { api } from "@/lib/api";
import { DEMO } from "@/lib/demo";
import { fleetBesidesService } from "@/lib/format";
import type { MetroNetwork } from "@/lib/types";
import { useSimulation } from "@/lib/useSimulation";

export default function Home() {
  const [network, setNetwork] = useState<MetroNetwork | null>(null);
  const [error, setError] = useState<string | null>(null);
  const { snapshot, connected } = useSimulation();
  const [selection, setSelection] = useState<Selection | null>(null);
  const closeDrawer = useCallback(() => setSelection(null), []);
  const [heat, setHeat] = useState<WaitHeat | null>(null);
  const [whatIf, setWhatIf] = useState<WhatIfRequest | null>(null);
  const requestWhatIf = useCallback<TrainWhatIf>((kind, trainId, seconds) => {
    setWhatIf((prev) => ({ id: (prev?.id ?? 0) + 1, kind, trainId, seconds }));
  }, []);

  useEffect(() => {
    api.network().then(setNetwork).catch((e) => setError(String(e)));
  }, []);

  const m = snapshot?.metrics;
  return (
    <main className="layout">
      <div className="stack">
        <header className="panel row" style={{ justifyContent: "space-between" }}>
          <h1>MetroMind · {network?.city ?? "…"}</h1>
          <span className="muted">
            {snapshot?.clock ?? "--:--:--"} · {connected ? (DEMO ? "replay" : "live") : "connecting…"} · <Link href="/benchmark">Benchmark</Link>
          </span>
        </header>
        {DEMO && (
          <p className="panel muted" role="note">
            Static demo: a recorded morning peak on the Baku network replays in a loop, with a 4-minute delay on
            train M1-3 spreading along the line. What-ifs with the default settings and the benchmarks were recorded
            too; to inject incidents or switch strategies live,{" "}
            <a href="https://github.com/obsidiantide/MetroMind#running">run it locally</a>.
          </p>
        )}
        {m && (
          <section className="panel kpis">
            <div className="kpi"><b>{Math.round(m.averageDelaySeconds)} s</b><span>avg delay</span></div>
            <div className="kpi"><b>{Math.round(m.totalWaiting)}</b><span>waiting now</span></div>
            <div className="kpi"><b>{Math.round(m.passengersDelivered)}</b><span>journeys completed</span></div>
            <div className="kpi">
              <b>{(m.passengersDelivered > 0 ? m.transfers / m.passengersDelivered : 0).toFixed(2)}</b>
              <span>transfers per journey</span>
            </div>
            <div className="kpi"><b>{Math.round(m.passengersHeldAtEntrance)}</b><span>held at entrances</span></div>
            <div className="kpi"><b>{Math.round(m.passengersLeftBehind)}</b><span>left behind by full trains</span></div>
            <div className="kpi"><b>{m.headwayCoefficientOfVariation.toFixed(2)}</b><span>headway CV (bunching)</span></div>
            {Object.entries(m.trunkHeadwayCv).map(([lineId, cv]) => (
              <div className="kpi" key={lineId}
                   title="Headway CV of all the line's service patterns together where they share the trunk">
                <b>{cv.toFixed(2)}</b>
                <span>trunk CV · {network?.lines.find((l) => l.id === lineId)?.name ?? lineId}</span>
              </div>
            ))}
            {m.stopsSkipped > 0 && (
              <div className="kpi">
                <b>{m.stopsSkipped}</b>
                <span>stops skipped · {Math.round(m.passengersCarriedPast)} carried past</span>
              </div>
            )}
            {(m.reliefOverruns ?? 0) > 0 && (
              <div className="kpi" title="Crew changes that took longer than planned because the relief driver was late">
                <b>{m.reliefOverruns}</b>
                <span>late reliefs</span>
              </div>
            )}
            {(m.passengersDetrained ?? 0) > 0 && (
              <div className="kpi"
                   title="Passengers led off trains stuck between stations, walking along the tunnel to the nearer platform">
                <b>{Math.round(m.passengersDetrained ?? 0)}</b>
                <span>detrained · {Math.round(m.passengersWalking ?? 0)} still walking</span>
              </div>
            )}
            <div className="kpi">
              <b>{m.trainsInService}</b>
              <span>trains in service{fleetBesidesService(m)}</span>
            </div>
          </section>
        )}
        {snapshot && <IncidentTimeline snapshot={snapshot} />}
        <KpiCharts />
        {network && <FleetChart network={network} />}
        <section className="panel">
          {error && <p style={{ color: "var(--bad)" }}>Backend unreachable: {error}</p>}
          {network && (
            <MetroMap network={network} snapshot={snapshot} selected={selection} onSelect={setSelection} heat={heat} />
          )}
        </section>
      </div>
      <ControlPanel snapshot={snapshot} network={network} onHeat={setHeat} whatIf={whatIf} />
      {selection && network && (
        <DetailDrawer selection={selection} network={network} snapshot={snapshot} onClose={closeDrawer}
                      onWhatIf={requestWhatIf} />
      )}
    </main>
  );
}
