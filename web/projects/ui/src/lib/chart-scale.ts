/**
 * The pure arithmetic of the charts (components.md, "Charts"): the value axis and its ticks, chosen on integers (cents or counts,
 * ADR-0005), and the pixel geometry of the marks, which alone uses floating point. Shared by `bba-column-chart` and `bba-bar-chart`.
 */

/** The chart colours (foundations.md, "Chart colours"): data marks only, never text, never a status. */
export type ChartColor =
  | 'chart-series-1'
  | 'chart-series-2'
  | 'chart-positive'
  | 'chart-negative'
  | 'chart-seq-1'
  | 'chart-seq-2'
  | 'chart-seq-3'
  | 'chart-seq-4'
  | 'chart-seq-5';

/** A chart colour as the CSS value a mark's `fill` or `stroke` style takes (an SVG attribute cannot read a variable). */
export function chartColor(token: ChartColor): string {
  return `var(--${token})`;
}

/** The value axis: from `min` to `max` (both ticks), one tick every `step`; zero is always a tick. */
export interface ValueAxis {
  readonly min: number;
  readonly max: number;
  readonly step: number;
  readonly ticks: readonly number[];
}

/** Floor of `a / b` for integers, by the exact remainder (no float rounding near a multiple). */
function floorDiv(a: number, b: number): number {
  const remainder = ((a % b) + b) % b;
  return (a - remainder) / b;
}

function ceilDiv(a: number, b: number): number {
  return -floorDiv(-a, b);
}

/**
 * Round ticks for integer values: the axis spans zero and every value, the step is 1, 2, 2.5 or 5 times a power of ten (2.5 only
 * from 10 up, so the step stays an integer), the smallest such step that needs at most `intervals` intervals. Every value 0, or
 * no value: the axis is the single tick 0.
 */
export function niceAxis(values: readonly number[], intervals = 5): ValueAxis {
  let low = 0;
  let high = 0;
  for (const value of values) {
    if (value < low) low = value;
    if (value > high) high = value;
  }
  if (low === high) return { min: 0, max: 0, step: 0, ticks: [0] };
  for (let power = 1; ; power *= 10) {
    const steps = power >= 10 ? [power, 2 * power, (25 * power) / 10, 5 * power] : [power, 2 * power, 5 * power];
    for (const step of steps) {
      const first = floorDiv(low, step);
      const last = ceilDiv(high, step);
      if (last - first <= intervals) {
        const ticks: number[] = [];
        for (let k = first; k <= last; k++) ticks.push(k * step);
        return { min: first * step, max: last * step, step, ticks };
      }
    }
  }
}

/** A linear map from the axis to pixels: `min` lands on `from`, `max` on `to` (either may be the larger). A flat axis maps to `from`. */
export function scaleLinear(min: number, max: number, from: number, to: number): (value: number) => number {
  const span = max - min;
  return (value) => (span === 0 ? from : from + ((value - min) / span) * (to - from));
}

/** Pixel geometry kept to two decimals, so the SVG's attributes stay short. */
export function px(value: number): number {
  return Math.round(value * 100) / 100;
}

/** Which end of a bar carries the value: the rounded one. The opposite end sits on the baseline and stays square. */
export type BarEnd = 'top' | 'bottom' | 'left' | 'right';

/**
 * The outline of a bar, square at the baseline and rounded at its data end (radius `radius`, at most half the thickness and at
 * most the length). The rectangle is `x`, `y`, `width`, `height` in pixels; a bar of no length has no outline (`''`).
 */
export function barPath(x: number, y: number, width: number, height: number, end: BarEnd, radius = 4): string {
  if (width <= 0 || height <= 0) return '';
  const thickness = end === 'top' || end === 'bottom' ? width : height;
  const length = end === 'top' || end === 'bottom' ? height : width;
  const r = px(Math.max(0, Math.min(radius, thickness / 2, length)));
  const [x0, y0, x1, y1] = [px(x), px(y), px(x + width), px(y + height)];
  const arc = `A${r},${r} 0 0 1`;
  switch (end) {
    case 'top':
      return `M${x0},${y1}V${px(y0 + r)}${arc} ${px(x0 + r)},${y0}H${px(x1 - r)}${arc} ${x1},${px(y0 + r)}V${y1}Z`;
    case 'bottom':
      return `M${x1},${y0}V${px(y1 - r)}${arc} ${px(x1 - r)},${y1}H${px(x0 + r)}${arc} ${x0},${px(y1 - r)}V${y0}Z`;
    case 'right':
      return `M${x0},${y0}H${px(x1 - r)}${arc} ${x1},${px(y0 + r)}V${px(y1 - r)}${arc} ${px(x1 - r)},${y1}H${x0}Z`;
    case 'left':
      return `M${x1},${y1}H${px(x0 + r)}${arc} ${x0},${px(y1 - r)}V${px(y0 + r)}${arc} ${px(x0 + r)},${y0}H${x1}Z`;
  }
}

/**
 * Every how many categories a label is written so that none overlaps the next: 1 when each label fits its band, else the
 * smallest stride that leaves the longest label (estimated at `charWidth` pixels a character) its room plus `gap`. Labels are
 * thinned, never rotated.
 */
export function labelStride(bandWidth: number, longestLabel: number, charWidth = 7, gap = 8): number {
  if (bandWidth <= 0) return 1;
  return Math.max(1, Math.ceil((longestLabel * charWidth + gap) / bandWidth));
}

/**
 * The categories whose labels are written, given each label's centre and estimated width: every `stride`th from the first, and the
 * last always (the newest category, often a cut month, "dic (al 1)"), dropping a written label it would overlap. Walks from the last
 * to the first and keeps a label only when it ends `gap` before the one kept to its right.
 */
export function placeLabels(centers: readonly number[], widths: readonly number[], stride: number, gap = 8): number[] {
  const last = centers.length - 1;
  const kept: number[] = [];
  let edge = Infinity;
  for (let i = last; i >= 0; i--) {
    if (i !== last && i % stride !== 0) continue;
    if (centers[i] + widths[i] / 2 + gap > edge) continue;
    kept.unshift(i);
    edge = centers[i] - widths[i] / 2;
  }
  return kept;
}
