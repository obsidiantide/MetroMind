import { fireEvent, render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { LineChart, niceCeiling, summarise } from "@/components/LineChart";

describe("niceCeiling", () => {
  it("rounds up to 1, 2 or 5 times a power of ten", () => {
    expect(niceCeiling(0.7)).toBe(1);
    expect(niceCeiling(13)).toBe(20);
    expect(niceCeiling(420)).toBe(500);
    expect(niceCeiling(501)).toBe(1000);
    expect(niceCeiling(0)).toBe(1);
    expect(niceCeiling(Number.NaN)).toBe(1);
  });
});

describe("LineChart", () => {
  const series = [
    { label: "average", color: "orange", values: [10, 40, 25] },
    { label: "worst", color: "red", values: [30, 130, 60], dashed: true },
  ];

  it("labels the chart and shows each series' latest value in the legend", () => {
    render(<LineChart title="Train delay" unit="s" labels={["08:00", "08:01", "08:02"]} series={series} />);

    const figure = screen.getByRole("figure");
    expect(within(figure).getByText("Train delay")).toBeTruthy();
    expect(figure.querySelector(".chart-legend")?.textContent).toContain("average 25 s");
    expect(figure.querySelector(".chart-legend")?.textContent).toContain("worst 60 s");
    expect(screen.getByRole("slider", { name: "Train delay" })).toBeTruthy();
  });

  it("scales the y axis to a round ceiling and labels first, middle and last samples", () => {
    const { container } = render(
      <LineChart title="Delay" unit="s" labels={["08:00", "08:01", "08:02"]} series={series} />);
    const texts = [...container.querySelectorAll("svg text")].map((t) => t.textContent);

    expect(texts).toEqual(expect.arrayContaining(["0", "50", "100", "150", "200", "08:00", "08:01", "08:02"]));
    const dashed = container.querySelectorAll("polyline[stroke-dasharray]");
    expect(dashed).toHaveLength(1);
    expect(dashed[0].getAttribute("stroke")).toBe("red");
  });

  it("lists every series' value at a sample in its hover title", () => {
    const { container } = render(
      <LineChart title="Delay" unit="s" labels={["08:00", "08:01", "08:02"]} series={series} />);
    const titles = [...container.querySelectorAll("rect.chart-hover title")].map((t) => t.textContent);

    expect(titles).toHaveLength(3);
    expect(titles[1]).toBe("08:01\naverage: 40 s\nworst: 130 s");
  });

  it("renders an empty chart without samples", () => {
    const { container } = render(<LineChart title="Empty" unit="" labels={[]} series={[]} />);
    expect(container.querySelectorAll("rect.chart-hover")).toHaveLength(0);
    expect(container.querySelector(".chart-legend")?.textContent).toBe("");
  });
});

describe("LineChart cursor", () => {
  const series = [
    { label: "average", color: "orange", values: [10, 40, 25] },
    { label: "worst", color: "red", values: [30, 130, 60], dashed: true },
  ];
  const labels = ["08:00", "08:01", "08:02"];
  const readout = (container: HTMLElement) => container.querySelector(".chart-readout")?.textContent;

  it("steps through the samples with the arrow keys, starting from the newest", () => {
    const { container } = render(<LineChart title="Delay" unit="s" labels={labels} series={series} />);
    const chart = screen.getByRole("slider", { name: "Delay" });
    expect(chart.getAttribute("tabindex")).toBe("0");
    expect(readout(container)).toBe("");
    expect(chart.getAttribute("aria-valuenow")).toBe("2");

    fireEvent.keyDown(chart, { key: "ArrowLeft" });
    expect(readout(container)).toBe("08:01 · average 40 s · worst 130 s");
    fireEvent.keyDown(chart, { key: "Home" });
    fireEvent.keyDown(chart, { key: "ArrowLeft" });
    expect(readout(container)).toBe("08:00 · average 10 s · worst 30 s");
    fireEvent.keyDown(chart, { key: "End" });
    fireEvent.keyDown(chart, { key: "ArrowRight" });
    expect(readout(container)).toBe("08:02 · average 25 s · worst 60 s");
    expect(container.querySelector("line.chart-cursor")).not.toBeNull();

    fireEvent.keyDown(chart, { key: "Escape" });
    expect(readout(container)).toBe("");
    expect(container.querySelector("line.chart-cursor")).toBeNull();
  });

  it("exposes the sample under the cursor as the slider's value", () => {
    render(<LineChart title="Delay" unit="s" labels={labels} series={series} />);
    const chart = screen.getByRole("slider", { name: "Delay" });
    expect(chart.getAttribute("aria-valuemin")).toBe("0");
    expect(chart.getAttribute("aria-valuemax")).toBe("2");
    expect(chart.getAttribute("aria-valuetext")).toBe("08:02 · average 25 s · worst 60 s");

    fireEvent.keyDown(chart, { key: "Home" });
    expect(chart.getAttribute("aria-valuenow")).toBe("0");
    expect(chart.getAttribute("aria-valuetext")).toBe("08:00 · average 10 s · worst 30 s");
  });

  it("lets Escape through to the page unless it clears a cursor", () => {
    const onEscape = vi.fn();
    window.addEventListener("keydown", onEscape);
    try {
      render(<LineChart title="Delay" unit="s" labels={labels} series={series} />);
      const chart = screen.getByRole("slider", { name: "Delay" });

      fireEvent.keyDown(chart, { key: "Escape" });
      expect(onEscape).toHaveBeenCalledTimes(1);

      fireEvent.keyDown(chart, { key: "Home" });
      onEscape.mockClear();
      fireEvent.keyDown(chart, { key: "Escape" });
      expect(onEscape).not.toHaveBeenCalled();
    } finally {
      window.removeEventListener("keydown", onEscape);
    }
  });

  it("clears the cursor when focus leaves the chart", () => {
    const { container } = render(<LineChart title="Delay" unit="s" labels={labels} series={series} />);
    const chart = screen.getByRole("slider", { name: "Delay" });
    fireEvent.keyDown(chart, { key: "Home" });
    fireEvent.blur(chart);
    expect(readout(container)).toBe("");
  });

  it("shows a tapped or pointed-at column's values as text", () => {
    const { container } = render(<LineChart title="Delay" unit="" labels={labels} series={series} />);
    const columns = container.querySelectorAll("rect.chart-hover");

    fireEvent.click(columns[1]);
    expect(readout(container)).toBe("08:01 · average 40 · worst 130");
    fireEvent.mouseEnter(columns[0]);
    expect(readout(container)).toBe("08:00 · average 10 · worst 30");
    fireEvent.mouseLeave(screen.getByRole("slider", { name: "Delay" }));
    expect(readout(container)).toBe("");
  });

  it("keeps the cursor on the same sample when the window slides, and clears it once the sample is gone", () => {
    const { container, rerender } = render(<LineChart title="Delay" unit="s" labels={labels} series={series} />);
    fireEvent.click(container.querySelectorAll("rect.chart-hover")[1]);

    const slid = series.map((s) => ({ ...s, values: [...s.values.slice(1), 5] }));
    rerender(<LineChart title="Delay" unit="s" labels={["08:01", "08:02", "08:03"]} series={slid} />);
    expect(readout(container)).toBe("08:01 · average 40 s · worst 130 s");

    rerender(<LineChart title="Delay" unit="s" labels={["08:02", "08:03", "08:04"]} series={series} />);
    expect(readout(container)).toBe("");

    // A day later the same clock time is back in the window; the forgotten cursor must not come back with it.
    rerender(<LineChart title="Delay" unit="s" labels={["08:00", "08:01", "08:02"]} series={series} />);
    expect(readout(container)).toBe("");
  });

  it("is a plain, unfocusable image without samples", () => {
    render(<LineChart title="Empty" unit="" labels={[]} series={[]} />);
    expect(screen.getByRole("img", { name: "Empty" }).hasAttribute("tabindex")).toBe(false);
    expect(screen.queryByRole("slider")).toBeNull();
  });
});

describe("chart summary", () => {
  const fmt = (v: number) => String(v);

  it("describes the span, each series' range and latest value, and how to step through", () => {
    expect(summarise(["08:00", "08:01", "08:02"], [
      { label: "average", color: "orange", values: [10, 40, 25] },
      { label: "worst", color: "red", values: [30, 130, 60] },
    ], fmt, "s")).toBe("3 samples from 08:00 to 08:02. average 10 to 40 s, latest 25 s. "
      + "worst 30 to 130 s, latest 60 s. Use the arrow keys to read each sample.");
  });

  it("says a flat series once and handles one sample, no unit and no samples", () => {
    expect(summarise(["08:00"], [{ label: "planned", color: "grey", values: [6] }], fmt, ""))
      .toBe("1 sample at 08:00. planned 6, latest 6. Use the arrow keys to read each sample.");
    expect(summarise([], [], fmt, "s")).toBe("No samples yet.");
  });

  it("describes the chart to screen readers", () => {
    const { container } = render(<LineChart title="Delay" unit="s" labels={["08:00", "08:01"]}
                                            series={[{ label: "average", color: "orange", values: [10, 40] }]} />);
    const id = screen.getByRole("slider", { name: "Delay" }).getAttribute("aria-describedby");
    expect(container.querySelector(`[id="${id}"]`)?.textContent)
      .toBe("2 samples from 08:00 to 08:01. average 10 to 40 s, latest 40 s. Use the arrow keys to read each sample.");
  });
});
