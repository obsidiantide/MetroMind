// Records a static demo from a running backend into public/demo/, for the backend-less build (NEXT_PUBLIC_DEMO=1).
//
//   METROMIND_NETWORK=classpath:network/baku.geojson \
//     java -jar backend/target/metromind-backend-*.jar --spring.profiles.active=standalone
//   node scripts/record-demo.mjs            # from frontend/, once the simulation has run for an hour or so
//
// It keeps a stretch of live snapshots (with a delay injected part-way so the replay shows an incident spreading),
// the KPI history, departure boards, the what-ifs the panels run with their default settings, and one finished
// strategy and times-of-day benchmark. Every recorded request is listed in demo/index.json by method, path and body.
import { Client } from "@stomp/stompjs";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { gzipSync } from "node:zlib";

const API = process.env.API_URL ?? "http://localhost:8080";
const OUT = new URL("../public/demo/", import.meta.url);
const SNAPSHOTS = Number(process.env.SNAPSHOTS ?? 600);
const INCIDENT_AT = Math.floor(SNAPSHOTS / 5);
const INCIDENT = { trainId: process.env.INCIDENT_TRAIN ?? "M1-3", seconds: 240 };

rmSync(OUT, { recursive: true, force: true });
mkdirSync(new URL("r/", OUT), { recursive: true });

/** Rounds floats so the snapshots stay small; four decimals is well under a metre on the map. */
const round = (_k, v) => (typeof v === "number" && !Number.isInteger(v) ? Math.round(v * 1e4) / 1e4 : v);
// Gzipped on disk (the browser inflates them, see lib/demo.ts) to keep the repository light.
const json = (v) => gzipSync(JSON.stringify(v, round), { level: 9 });

const index = {};
let n = 0;
async function record(method, path, body) {
  const res = await fetch(API + path, {
    method, headers: { "content-type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) throw new Error(`${method} ${path}: ${res.status} ${await res.text()}`);
  const value = await res.json();
  save(method, path, body, value);
  return value;
}
function save(method, path, body, value) {
  const file = `r/${n++}.json.gz`;
  writeFileSync(new URL(file, OUT), json(value));
  index[`${method} ${path}${body === undefined ? "" : " " + JSON.stringify(body)}`] = file;
}

// 1. Live snapshots.
const snapshots = await new Promise((resolve) => {
  const kept = [];
  const client = new Client({
    brokerURL: API.replace(/^http/, "ws") + "/ws",
    onConnect: () => client.subscribe("/topic/state", (msg) => {
      kept.push(JSON.parse(msg.body));
      if (kept.length === INCIDENT_AT) {
        void fetch(API + "/api/incidents/delay", {
          method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(INCIDENT),
        });
      }
      if (kept.length % 50 === 0) console.log(`snapshots: ${kept.length}/${SNAPSHOTS}`);
      if (kept.length === SNAPSHOTS) void client.deactivate().then(() => resolve(kept));
    }),
  });
  client.activate();
});
writeFileSync(new URL("snapshots.json.gz", OUT), json(snapshots));

// 2. Reference data and the KPI history the charts ask for.
const network = await record("GET", "/api/network");
await record("GET", "/api/strategies");
for (const limit of [60, 24 * 60]) await record("GET", `/api/kpis?limit=${limit}`);
for (const s of network.stations) {
  await record("GET", `/api/stations/${encodeURIComponent(s.id)}/departures?horizonSeconds=1800`);
}

// 3. What-ifs with the panels' default settings: 240 s on each train, 10 min on each section, station and line.
const last = snapshots[snapshots.length - 1];
for (const t of last.trains) {
  await record("POST", "/api/analysis/delay-impact", { trainId: t.id, seconds: 240 });
  await record("POST", "/api/analysis/door-fault-impact", { trainId: t.id, seconds: 240 });
}
for (const s of network.stations) {
  await record("POST", "/api/analysis/station-closure-impact", { stationId: s.id, seconds: 600 });
}
for (const l of network.lines) {
  await record("POST", "/api/analysis/power-failure-impact", { lineId: l.id, seconds: 600 });
  const ids = l.stationIds;
  for (let i = 0; i + 1 < ids.length; i++) {
    for (const response of ["TURN_BACK", "WAIT"]) {
      await record("POST", "/api/analysis/section-closure-impact",
        { lineId: l.id, fromStationId: ids[i], toStationId: ids[i + 1], seconds: 600, response });
    }
  }
}
console.log(`what-ifs recorded: ${n}`);

// 4. One strategy benchmark and one across times of day, with the benchmark page's defaults.
const q = new URLSearchParams({ scenarios: "10", seed: "1", horizonSeconds: "1800", metric: "WAIT_PER_BOARDING" });
q.set("kinds", "DELAY,BREAKDOWN,DOOR_FAULT,SECTION_CLOSURE,STATION_CLOSURE,POWER_FAILURE");
const dq = new URLSearchParams(q);
dq.set("startTimes", "08:00,13:00,18:00,22:30");
async function finished(submitPath, pollPath) {
  const res = await fetch(API + submitPath, { method: "POST" });
  let job = await res.json();
  while (job.status === "QUEUED" || job.status === "RUNNING") {
    await new Promise((r) => setTimeout(r, 1000));
    job = await (await fetch(`${API}${pollPath}/${job.id}`)).json();
  }
  console.log(`${pollPath}: ${job.status}`);
  return job;
}
const bench = await finished(`/api/analysis/benchmark/jobs?${q}`, "/api/analysis/benchmark/jobs");
save("POST", `/api/analysis/benchmark/jobs?${q}`, undefined, bench);
save("GET", `/api/analysis/benchmark/jobs/${bench.id}`, undefined, bench);
save("GET", "/api/analysis/benchmark/jobs", undefined, [bench]);
const day = await finished(`/api/analysis/benchmark/day/jobs?${dq}`, "/api/analysis/benchmark/day/jobs");
save("POST", `/api/analysis/benchmark/day/jobs?${dq}`, undefined, day);
save("GET", `/api/analysis/benchmark/day/jobs/${day.id}`, undefined, day);
save("GET", "/api/analysis/benchmark/day/jobs", undefined, [day]);

writeFileSync(new URL("index.json", OUT), JSON.stringify(index, null, 1));
console.log(`done: ${snapshots.length} snapshots, ${n} responses`);
