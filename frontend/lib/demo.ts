import type { Snapshot } from "./types";

/**
 * Static demo: the build made with NEXT_PUBLIC_DEMO=1 runs without a backend. It replays snapshots recorded from a
 * real run (scripts/record-demo.mjs) and answers API calls from the responses recorded alongside them; anything that
 * would change the live run, or a what-if that was not recorded, fails with a message saying so.
 */
export const DEMO = process.env.NEXT_PUBLIC_DEMO === "1";

const BASE = (process.env.NEXT_PUBLIC_BASE_PATH ?? "") + "/demo/";

export const DEMO_UNAVAILABLE =
  "Not available in the static demo, which replays a recorded run. Run MetroMind locally (docker compose up) to "
  + "inject incidents and change strategies.";

/** Fetches a recorded file, inflating it when the server hands over the gzip bytes as they are. */
async function load<T>(file: string): Promise<T> {
  const res = await fetch(BASE + file);
  if (!res.ok) throw new Error(`${res.status} ${file}`);
  const bytes = new Uint8Array(await res.arrayBuffer());
  const gzipped = bytes[0] === 0x1f && bytes[1] === 0x8b;
  const text = gzipped
    ? await new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"))).text()
    : new TextDecoder().decode(bytes);
  return JSON.parse(text) as T;
}

let index: Promise<Record<string, string>> | null = null;

/** Key of a recorded request: method, path and, for a body, its JSON as the client sends it. */
export function demoKey(method: string, path: string, body?: BodyInit | null): string {
  return `${method} ${path}${typeof body === "string" ? " " + body : ""}`;
}

/** Answers an API call from the recording, or fails as the static demo cannot run it. */
export async function demoCall<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? "GET").toUpperCase();
  index ??= load<Record<string, string>>("index.json").catch((e) => {
    index = null;
    throw e;
  });
  const file = (await index)[demoKey(method, path, init?.body)];
  if (file) return load<T>(file);
  if (method === "POST" && path.startsWith("/api/analysis/")) {
    throw new Error("This what-if was not recorded for the static demo: it has what-ifs of 240 s on each train and "
      + "10 min on each section, station and line. Run MetroMind locally for any other.");
  }
  throw new Error(DEMO_UNAVAILABLE);
}

/** The recorded snapshots, loaded once. */
let snapshots: Promise<Snapshot[]> | null = null;
export function demoSnapshots(): Promise<Snapshot[]> {
  snapshots ??= load<Snapshot[]>("snapshots.json.gz").catch((e) => {
    snapshots = null;
    throw e;
  });
  return snapshots;
}
