import { barPath, labelStride, niceAxis, placeLabels, scaleLinear } from './chart-scale';

describe('niceAxis (ticks chosen on integer cents)', () => {
  it('spans zero and the largest value with round steps when every value is positive', () => {
    expect(niceAxis([0, 120000, 340000, 560000])).toEqual({ min: 0, max: 600000, step: 200000, ticks: [0, 200000, 400000, 600000] });
  });

  it('spans below zero when a value is negative, zero being a tick', () => {
    const axis = niceAxis([-150000, 400000]);
    expect(axis.ticks).toEqual([-200000, 0, 200000, 400000]);
    expect(niceAxis([-5, -2]).ticks).toEqual([-5, -4, -3, -2, -1, 0]);
  });

  it('is the single tick 0 when every value is 0, or there is none', () => {
    expect(niceAxis([0, 0, 0])).toEqual({ min: 0, max: 0, step: 0, ticks: [0] });
    expect(niceAxis([])).toEqual({ min: 0, max: 0, step: 0, ticks: [0] });
  });

  it('takes a 2.5 step for a single value when it fits better, and integer steps for small integers', () => {
    expect(niceAxis([123456]).ticks).toEqual([0, 25000, 50000, 75000, 100000, 125000]);
    expect(niceAxis([3]).ticks).toEqual([0, 1, 2, 3]);
  });

  it('keeps every tick a safe integer on large amounts, and covers the value', () => {
    const axis = niceAxis([987_654_321_098, -12_345_678_901]);
    expect(axis.ticks.every((tick) => Number.isSafeInteger(tick))).toBe(true);
    expect(axis.max).toBeGreaterThanOrEqual(987_654_321_098);
    expect(axis.min).toBeLessThanOrEqual(-12_345_678_901);
    expect(axis.ticks).toContain(0);
    expect(axis.ticks.length - 1).toBeLessThanOrEqual(5);
    expect(axis.step).toBe(250_000_000_000);
  });
});

describe('scaleLinear', () => {
  it('maps the axis onto pixels, upwards for a value axis', () => {
    const y = scaleLinear(-200, 400, 210, 10);
    expect(y(-200)).toBe(210);
    expect(y(400)).toBe(10);
    expect(y(0)).toBeCloseTo(143.33, 2);
  });
});

describe('barPath (rounded at the data end, square at the baseline)', () => {
  it('rounds the top of a positive column and starts on the baseline', () => {
    expect(barPath(10, 50, 20, 100, 'top')).toBe('M10,150V54A4,4 0 0 1 14,50H26A4,4 0 0 1 30,54V150Z');
  });

  it('rounds the bottom of a negative column, its square end on the zero line above it', () => {
    expect(barPath(10, 100, 20, 60, 'bottom')).toBe('M30,100V156A4,4 0 0 1 26,160H14A4,4 0 0 1 10,156V100Z');
  });

  it('clamps the radius to half the width and to the length, and draws nothing at zero length', () => {
    expect(barPath(0, 0, 4, 1, 'top')).toBe('M0,1V1A1,1 0 0 1 1,0H3A1,1 0 0 1 4,1V1Z');
    expect(barPath(0, 0, 20, 0, 'top')).toBe('');
  });

  it('rounds the right or left end of a horizontal bar', () => {
    expect(barPath(0, 0, 100, 20, 'right')).toBe('M0,0H96A4,4 0 0 1 100,4V16A4,4 0 0 1 96,20H0Z');
    expect(barPath(0, 0, 100, 20, 'left')).toBe('M100,20H4A4,4 0 0 1 0,16V4A4,4 0 0 1 4,0H100Z');
  });
});

describe('labelStride (thinned, never rotated)', () => {
  it('writes every label when the longest fits its band', () => {
    expect(labelStride(80, 3)).toBe(1);
  });

  it('writes every Nth label when the bands are narrow', () => {
    // "nov (al 17)" is 11 characters: 85 px with its gap, in bands of 25 px.
    expect(labelStride(25, 11)).toBe(4);
  });
});

describe('placeLabels', () => {
  const centers = (count: number, band: number) => Array.from({ length: count }, (_, i) => (i + 0.5) * band);

  it('writes every label that fits', () => {
    expect(placeLabels(centers(4, 40), [21, 21, 21, 21], 1)).toEqual([0, 1, 2, 3]);
  });

  it('writes every Nth and always the last', () => {
    expect(placeLabels(centers(12, 25), Array(12).fill(21), 2)).toEqual([0, 2, 4, 6, 8, 11]);
  });

  it('drops the written labels a long last label would overlap', () => {
    // Twelve months at 75 px, the last "dic (al 1)" 70 px wide: "nov" still fits beside it.
    const widths = [...Array(11).fill(21), 70];
    expect(placeLabels(centers(12, 75), widths, 1)).toEqual([0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]);
    // At 25 px a band, every second month, and the last label takes the room of "nov".
    expect(placeLabels(centers(12, 25), widths, 2)).toEqual([0, 2, 4, 6, 8, 11]);
  });

  it('writes nothing for no category', () => {
    expect(placeLabels([], [], 1)).toEqual([]);
  });
});
