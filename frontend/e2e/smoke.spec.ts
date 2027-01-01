import { expect, test } from "@playwright/test";
import type { MetroNetwork } from "../lib/types";

const API_URL = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:8080";

test("dashboard draws the live network and opens a station drawer", async ({ page, request }) => {
  const res = await request.get(`${API_URL}/api/network`);
  expect(res.ok()).toBeTruthy();
  const network = (await res.json()) as MetroNetwork;
  const station = network.stations[0];

  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1 })).toContainText(network.city);
  const map = page.getByRole("img", { name: "Metro network map" });
  await expect(map).toBeVisible();
  // One track per line, and the simulation feed has placed its trains on the map.
  await expect(map.locator("polyline[data-track]")).toHaveCount(
    network.lines.reduce((n, l) => n + 1 + (l.branches?.length ?? 0), 0));
  await expect(page.locator("header").getByText(/· live ·/)).toBeVisible();
  await expect(map.locator("rect")).not.toHaveCount(0);

  await map.getByText(station.name, { exact: true }).click();
  const drawer = page.getByRole("complementary", { name: "Details" });
  await expect(drawer).toBeVisible();
  await expect(drawer.getByRole("heading", { name: station.name })).toBeVisible();
  await expect(drawer.getByRole("heading", { name: "Departures" })).toBeVisible();
  await expect(drawer.getByRole("table").last()).toBeVisible();

  await page.keyboard.press("Escape");
  await expect(drawer).toBeHidden();
});

test("fleet chart sets each line's planned trains against those running", async ({ page, request }) => {
  const network = (await (await request.get(`${API_URL}/api/network`)).json()) as MetroNetwork;

  await page.goto("/");
  const fleet = page.getByRole("region", { name: "Planned and running trains" });
  await expect(fleet).toBeVisible();
  // The first simulated minute closes a few seconds in at the default speed; until then the chart looks every 6 s.
  for (const line of network.lines) {
    await expect(fleet.getByRole("slider", { name: line.name })).toBeVisible({ timeout: 30_000 });
  }
  await expect(fleet.locator(".chart-legend").first()).toContainText("planned");
});
