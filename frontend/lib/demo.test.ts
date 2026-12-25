import { afterEach, describe, expect, it, vi } from "vitest";
import { demoKey } from "./demo";

describe("demoKey", () => {
  it("keys a request by method, path and body as the client sends it", () => {
    expect(demoKey("GET", "/api/network")).toBe("GET /api/network");
    expect(demoKey("POST", "/api/analysis/delay-impact", JSON.stringify({ trainId: "M1-3", seconds: 240 })))
      .toBe('POST /api/analysis/delay-impact {"trainId":"M1-3","seconds":240}');
  });
});

describe("demoCall", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.resetModules();
  });

  const serve = (files: Record<string, unknown>) =>
    vi.stubGlobal("fetch", vi.fn(async (url: string) => {
      const name = url.replace(/^.*\/demo\//, "");
      return name in files ? new Response(JSON.stringify(files[name])) : new Response("", { status: 404 });
    }));

  it("answers a recorded request from its file", async () => {
    serve({ "index.json": { "GET /api/strategies": "r/1.json" }, "r/1.json": ["NO_CONTROL"] });
    const { demoCall } = await import("./demo");
    await expect(demoCall("/api/strategies")).resolves.toEqual(["NO_CONTROL"]);
  });

  it("refuses what would change the run, and says which what-ifs were recorded", async () => {
    serve({ "index.json": {} });
    const { demoCall } = await import("./demo");
    await expect(demoCall("/api/incidents/delay", { method: "POST", body: "{}" })).rejects.toThrow(/static demo/);
    await expect(demoCall("/api/analysis/delay-impact", { method: "POST", body: "{}" })).rejects.toThrow(/240 s/);
  });
});
