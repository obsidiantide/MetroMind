"use client";
import { useId, useState, type KeyboardEvent } from "react";

export interface Series {
  label: string;
  color: string;
  values: number[];
  /** Drawn dashed, for secondary series such as a peak next to its mean. */
  dashed?: boolean;
}

const W = 420;
const H = 160;
const PAD = { top: 10, right: 10, bottom: 22, left: 44 };

/** Rounds up to 1, 2 or 5 times a power of ten so the axis reads in round numbers. */
export function niceCeiling(value: number): number {
  if (!(value > 0)) return 1;
  const p = 10 ** Math.floor(Math.log10(value));
  const m = value / p;
  return (m <= 1 ? 1 : m <= 2 ? 2 : m <= 5 ? 5 : 10) * p;
}

/**
 * Minimal SVG line chart: shared x labels (one per sample), any number of series on a y axis starting at zero.
 * <p>
 * Pointing at a column, tapping it, or focusing the chart and stepping with the arrow keys (Home and End jump to the
 * first and last sample, Escape clears) puts a cursor on that sample and writes every series' value at it in a
 * readout under the chart, as plain text, so it also shows on touch screens, where hover titles never do. For
 * assistive technology the chart is a slider over its samples whose value text is that same readout.
 * <p>
 * The cursor remembers the sample's label, not its index: the KPI charts drop their oldest minute on every refresh,
 * and the cursor should stay on the minute the user is reading rather than slide to the next one. Labels are expected
 * to be unique within a chart (they are clock times); if the sample scrolls out of the window the cursor is cleared.
 */
export function LineChart({ title, labels, series, unit }: {
  title: string; labels: string[]; series: Series[]; unit: string;
}) {
  const n = labels.length;
  const top = niceCeiling(Math.max(0, ...series.flatMap((s) => s.values)));
  const innerW = W - PAD.left - PAD.right;
  const innerH = H - PAD.top - PAD.bottom;
  const x = (i: number) => PAD.left + (n <= 1 ? innerW : (i / (n - 1)) * innerW);
  const y = (v: number) => PAD.top + innerH - (v / top) * innerH;
  const ticks = [0, 0.25, 0.5, 0.75, 1].map((f) => f * top);
  const xTicks = n === 0 ? [] : [...new Set([0, Math.floor((n - 1) / 2), n - 1])];
  const fmt = (v: number) => (top >= 10 ? Math.round(v).toString() : String(Number(v.toFixed(2))));
  const valuesAt = (i: number, sep: string) =>
    series.map((s) => `${s.label}${sep} ${fmt(s.values[i])}${unit ? ` ${unit}` : ""}`);

  const summaryId = useId();
  const [cursorLabel, setCursorLabel] = useState<string | null>(null);
  const found = cursorLabel == null ? -1 : labels.indexOf(cursorLabel);
  const cursor = found >= 0 ? found : null;
  if (cursorLabel != null && found < 0) {
    // The sample scrolled out of the window. Forget it, or the same clock time would bring the cursor back a
    // simulated day later.
    setCursorLabel(null);
  }
  const moveTo = (i: number) => setCursorLabel(labels[Math.max(0, Math.min(n - 1, i))]);

  const onKeyDown = (e: KeyboardEvent<SVGSVGElement>) => {
    if (n === 0) return;
    // Without a cursor the slider rests on the newest sample, the one the legend already shows.
    const at = cursor ?? n - 1;
    const step: Record<string, number> = { ArrowLeft: at - 1, ArrowRight: at + 1, Home: 0, End: n - 1 };
    if (e.key in step) {
      moveTo(step[e.key]);
    } else if (e.key === "Escape" && cursor != null) {
      // Only this chart's cursor: the detail drawer also closes on Escape, and must not close with it.
      e.stopPropagation();
      setCursorLabel(null);
    } else {
      return;
    }
    e.preventDefault();
  };

  const reading = (i: number) => [labels[i], ...valuesAt(i, "")].join(" · ");
  // A slider, not an image: screen readers in browse mode keep the arrow keys for themselves on an image, but pass
  // them to a focused slider and speak its value text as it changes.
  const slider = n > 0 ? {
    role: "slider", tabIndex: 0, "aria-valuemin": 0, "aria-valuemax": n - 1, "aria-valuenow": cursor ?? n - 1,
    "aria-valuetext": reading(cursor ?? n - 1), "aria-orientation": "horizontal" as const,
  } : { role: "img" };

  return (
    <figure className="chart">
      <figcaption>
        <span>{title}</span>
        <span className="chart-legend">
          {series.map((s) => (
            <span key={s.label}>
              <i style={{ background: s.color }} /> {s.label}
              {n > 0 && <b> {fmt(s.values[n - 1])} {unit}</b>}
            </span>
          ))}
        </span>
      </figcaption>
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" {...slider} aria-label={title} aria-describedby={summaryId}
           onKeyDown={onKeyDown} onBlur={() => setCursorLabel(null)} onMouseLeave={() => setCursorLabel(null)}>
        {ticks.map((t) => (
          <g key={t}>
            <line x1={PAD.left} x2={W - PAD.right} y1={y(t)} y2={y(t)} stroke="var(--border)" />
            <text x={PAD.left - 6} y={y(t) + 3} textAnchor="end">{fmt(t)}</text>
          </g>
        ))}
        {xTicks.map((i) => (
          <text key={i} x={x(i)} y={H - 6} textAnchor={i === 0 ? "start" : i === n - 1 ? "end" : "middle"}>
            {labels[i]}
          </text>
        ))}
        {series.map((s) => (
          <polyline key={s.label} fill="none" stroke={s.color} strokeWidth={2} strokeLinejoin="round"
                    strokeDasharray={s.dashed ? "4 3" : undefined}
                    points={s.values.map((v, i) => `${x(i)},${y(v)}`).join(" ")} />
        ))}
        {cursor != null && (
          <line className="chart-cursor" x1={x(cursor)} x2={x(cursor)} y1={PAD.top} y2={PAD.top + innerH} />
        )}
        {labels.map((label, i) => (
          <rect key={label + i} className="chart-hover" x={x(i) - innerW / Math.max(1, n - 1) / 2} y={PAD.top}
                width={innerW / Math.max(1, n - 1)} height={innerH}
                onMouseEnter={() => setCursorLabel(label)} onClick={() => setCursorLabel(label)}>
            <title>{[label, ...valuesAt(i, ":")].join("\n")}</title>
          </rect>
        ))}
      </svg>
      <p id={summaryId} className="sr-only">{summarise(labels, series, fmt, unit)}</p>
      {/* Shown for sighted keyboard and touch users; screen readers already hear it as the slider's value. */}
      <p className="chart-readout muted" aria-hidden="true">{cursor != null && reading(cursor)}</p>
    </figure>
  );
}

/**
 * What a sighted reader takes in at a glance, in words for a screen reader: the span of the samples and each series'
 * range and latest value, then how to step through the samples one by one.
 */
export function summarise(labels: string[], series: Series[], fmt: (v: number) => string, unit: string): string {
  const n = labels.length;
  if (n === 0) return "No samples yet.";
  const u = unit ? ` ${unit}` : "";
  const span = n === 1 ? `1 sample at ${labels[0]}.` : `${n} samples from ${labels[0]} to ${labels[n - 1]}.`;
  const ranges = series.map((s) => {
    const low = Math.min(...s.values);
    const high = Math.max(...s.values);
    const range = low === high ? `${fmt(low)}${u}` : `${fmt(low)} to ${fmt(high)}${u}`;
    return `${s.label} ${range}, latest ${fmt(s.values[n - 1])}${u}.`;
  });
  return [span, ...ranges, "Use the arrow keys to read each sample."].join(" ");
}
