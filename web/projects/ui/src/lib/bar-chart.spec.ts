import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { BarChartComponent, BarChartRow, rankRows } from './bar-chart';

const REGIONS: BarChartRow[] = [
  { label: 'Región Sur', value: 20000, note: '20.0 %' },
  { label: 'Región Metropolitana', value: 80000, note: '80.0 %' },
  { label: 'Sin asignar', value: 0, note: '0.0 %' }
];
const RESULTS: BarChartRow[] = [
  { label: 'Occidente', value: -15000 },
  { label: 'Metropolitana', value: 50000 },
  { label: 'Sur', value: 0 },
  { label: 'Sin asignar', value: 7500 }
];

/** A bar's outline as numbers: its start (on the zero line) and its far end along the axis, from `barPath`'s "M x,y H x …". */
function extent(path: SVGPathElement): { start: number; end: number } {
  const [, start, end] = /^M([\d.]+),[\d.]+H([\d.]+)/.exec(path.getAttribute('d')!)!.map(Number);
  return { start, end };
}

/** The zero line is drawn on the pixel's middle (`round + 0.5`, crisp), so a bar's start lies within a pixel of it. */
const near = (a: number, b: number): boolean => Math.abs(a - b) <= 1;

describe('rankRows', () => {
  it('ranks from the highest value to the lowest, ties in the given order, or keeps the given order', () => {
    const rows: BarChartRow[] = [
      { label: 'a', value: 1 },
      { label: 'b', value: 5 },
      { label: 'c', value: 1 },
      { label: 'd', value: -3 }
    ];
    expect(rankRows(rows).map((row) => row.label)).toEqual(['b', 'a', 'c', 'd']);
    expect(rankRows(rows, 'given').map((row) => row.label)).toEqual(['a', 'b', 'c', 'd']);
  });
});

describe('bba-bar-chart', () => {
  const create = (rows: BarChartRow[], extra: Record<string, unknown> = {}) => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(BarChartComponent);
    fixture.componentRef.setInput('rows', rows);
    fixture.componentRef.setInput('accessibleName', 'Ingresos por región');
    for (const [name, value] of Object.entries(extra)) fixture.componentRef.setInput(name, value);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    const bars = () => [...host.querySelectorAll<SVGPathElement>('.plot > svg > path')];
    const zero = () => Number(host.querySelector('line.zero')!.getAttribute('x1'));
    return { fixture, host, bars, zero };
  };

  it('is one named image; ranked draws the largest first in one colour, its note at the end and a row at 0 with no bar', () => {
    const { host, bars } = create(REGIONS, { tableHeadings: ['Región', 'Ingresos', '% participación'] });
    const svg = host.querySelector('.plot > svg')!;
    expect(svg.getAttribute('role')).toBe('img');
    expect(svg.getAttribute('aria-label')).toBe('Ingresos por región');
    expect([...host.querySelectorAll('.names span')].map((name) => name.textContent)).toEqual([
      'Región Metropolitana',
      'Región Sur',
      'Sin asignar'
    ]);
    expect(bars().map((bar) => bar.style.fill)).toEqual(['var(--chart-series-1)', 'var(--chart-series-1)']);
    expect([...host.querySelectorAll('text.end')].map((text) => text.textContent)).toEqual(['80.0 %', '20.0 %', '0.0 %']);
    // The largest bar is the longest, both from the same zero line.
    const [metro, sur] = bars().map(extent);
    expect(metro.start).toBe(sur.start);
    // `H` runs to the start of the 4 px rounded end, so the lengths are compared with it.
    expect(metro.end + 4 - metro.start).toBeCloseTo(4 * (sur.end + 4 - sur.start), 1);
  });

  it('diverges around the zero line: a profit to the right in chart-positive, a loss to the left in chart-negative', () => {
    const { host, bars, zero } = create(RESULTS, { variant: 'diverging' });
    expect([...host.querySelectorAll('.names span')].map((name) => name.textContent)).toEqual([
      'Metropolitana',
      'Sin asignar',
      'Sur',
      'Occidente'
    ]);
    const paths = bars();
    expect(paths.map((bar) => bar.style.fill)).toEqual(['var(--chart-positive)', 'var(--chart-positive)', 'var(--chart-negative)']);
    const [profit, small, loss] = paths.map(extent);
    // The profit starts on the zero line and runs right; the loss's outline starts at its rounded end, left of zero, and runs to it.
    expect(near(profit.start, zero())).toBe(true);
    expect(profit.end).toBeGreaterThan(small.end);
    expect(near(loss.start, zero())).toBe(true);
    expect(loss.end).toBeLessThan(zero());
    // The sign is written, not only drawn: the loss's amount ends left of its bar.
    const ends = [...host.querySelectorAll<SVGTextElement>('text.end')];
    expect(ends.map((text) => text.textContent)).toEqual(['Q 500.00', 'Q 75.00', 'Q 0.00', '-Q 150.00']);
    expect(ends[3].getAttribute('text-anchor')).toBe('end');
  });

  it('puts the zero line at the left edge of the bars when every value is positive, and draws every bar to its right', () => {
    const { bars, zero } = create([
      { label: 'a', value: 300 },
      { label: 'b', value: 100 }
    ]);
    for (const bar of bars().map(extent)) {
      expect(near(bar.start, zero())).toBe(true);
      expect(bar.end).toBeGreaterThan(zero());
    }
  });

  it('puts the zero line at the right edge of the bars when every value is negative, each bar and its amount left of it', () => {
    const { host, bars, zero } = create(
      [
        { label: 'a', value: -100 },
        { label: 'b', value: -300 }
      ],
      { variant: 'diverging' }
    );
    // Ranked from the highest: -Q 1.00, then -Q 3.00, the longer bar.
    expect([...host.querySelectorAll('.names span')].map((name) => name.textContent)).toEqual(['a', 'b']);
    const [small, large] = bars().map(extent);
    for (const bar of [small, large]) {
      expect(near(bar.start, zero())).toBe(true);
      expect(bar.end).toBeLessThan(zero());
    }
    expect(large.end).toBeLessThan(small.end);
    expect(bars().map((bar) => bar.style.fill)).toEqual(['var(--chart-negative)', 'var(--chart-negative)']);
    const ends = [...host.querySelectorAll<SVGTextElement>('text.end')];
    expect(ends.map((text) => text.textContent)).toEqual(['-Q 1.00', '-Q 3.00']);
    expect(ends.map((text) => text.getAttribute('text-anchor'))).toEqual(['end', 'end']);
  });

  it('shows the empty state with no rows or every value 0', () => {
    const { fixture, host } = create(
      [
        { label: 'a', value: 0 },
        { label: 'b', value: 0 }
      ],
      { emptyTitle: 'Sin ingresos en el año.' }
    );
    expect(host.querySelector('bba-empty-state')!.textContent).toContain('Sin ingresos en el año.');
    expect(host.querySelector('svg[role="img"]')).toBeNull();
    fixture.componentRef.setInput('rows', []);
    fixture.detectChanges();
    expect(host.querySelector('bba-empty-state')).not.toBeNull();
  });

  it('names each row band with its figures, one tab stop moved by Up, Down, Home and End', () => {
    const { fixture, host } = create(REGIONS, { tableHeadings: ['Región', 'Ingresos', '% participación'] });
    const bands = () => [...host.querySelectorAll<HTMLElement>('.band')];
    expect(bands().map((band) => band.getAttribute('aria-label'))).toEqual([
      'Región Metropolitana: Ingresos Q 800.00, % participación 80.0 %',
      'Región Sur: Ingresos Q 200.00, % participación 20.0 %',
      'Sin asignar: Ingresos Q 0.00, % participación 0.0 %'
    ]);
    expect(bands().map((band) => band.tabIndex)).toEqual([0, -1, -1]);
    const list = host.querySelector('.bands')!;
    const press = (key: string) => {
      const event = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true });
      list.dispatchEvent(event);
      fixture.detectChanges();
      return event;
    };
    expect(press('ArrowDown').defaultPrevented).toBe(true);
    expect(bands().map((band) => band.tabIndex)).toEqual([-1, 0, -1]);
    press('End');
    expect(bands().map((band) => band.tabIndex)).toEqual([-1, -1, 0]);
    press('ArrowUp');
    press('Home');
    expect(bands().map((band) => band.tabIndex)).toEqual([0, -1, -1]);
  });

  it('shows the tooltip with the whole name and the signed value on focus, and hides it on Escape', () => {
    const { fixture, host } = create(RESULTS, { variant: 'diverging', tableHeadings: ['Región', 'Resultado'] });
    host.querySelectorAll<HTMLElement>('.band')[3].dispatchEvent(new FocusEvent('focus'));
    fixture.detectChanges();
    const tip = host.querySelector('.tip')!;
    expect(tip.textContent).toContain('Occidente');
    expect(tip.textContent).toContain('-Q 150.00');
    expect(tip.textContent).toContain('Resultado');
    host.querySelector('.bands')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    expect(host.querySelector('.tip')).toBeNull();
  });

  it('gives the bars the room when the value labels would leave them too little, the names and the table still carrying them', async () => {
    const { fixture, host } = create(RESULTS, { variant: 'diverging' });
    expect(host.querySelectorAll('text.end')).toHaveLength(4);
    await fixture.whenStable();
    // At the narrowest drawing (200 px) the names and two value gutters leave no room for the bars.
    (fixture.componentInstance as unknown as { width: () => number }).width = () => 200;
    fixture.componentRef.setInput('rows', [...RESULTS]);
    fixture.detectChanges();
    expect(host.querySelectorAll('text.end')).toHaveLength(0);
    expect(host.querySelectorAll('.plot > svg > path')).toHaveLength(3);
  });

  it('swaps the drawing for a table of the same figures in the drawn order, with the note column, and back', () => {
    const { fixture, host } = create(REGIONS, { tableHeadings: ['Región', 'Ingresos', '% participación'] });
    const toggle = () => host.querySelector<HTMLButtonElement>('.head button')!;
    toggle().click();
    fixture.detectChanges();
    expect(host.querySelector('.plot')).toBeNull();
    expect([...host.querySelectorAll('thead th')].map((th) => th.textContent!.trim())).toEqual(['Región', 'Ingresos', '% participación']);
    expect([...host.querySelectorAll('tbody tr')].map((tr) => [...tr.children].map((cell) => cell.textContent!.trim()))).toEqual([
      ['Región Metropolitana', 'Q 800.00', '80.0 %'],
      ['Región Sur', 'Q 200.00', '20.0 %'],
      ['Sin asignar', 'Q 0.00', '0.0 %']
    ]);
    toggle().click();
    fixture.detectChanges();
    expect(host.querySelector('.plot > svg')).not.toBeNull();
  });

  it('has no note column without notes', () => {
    const { fixture, host } = create(RESULTS, { variant: 'diverging', tableHeadings: ['Región', 'Resultado'] });
    host.querySelector<HTMLButtonElement>('.head button')!.click();
    fixture.detectChanges();
    expect([...host.querySelectorAll('thead th')].map((th) => th.textContent!.trim())).toEqual(['Región', 'Resultado']);
    expect(host.querySelector('tbody tr')!.children).toHaveLength(2);
  });

  it('redraws at the paper width while the page prints, and back after', async () => {
    const { fixture, host } = create(RESULTS, { variant: 'diverging' });
    await fixture.whenStable();
    const viewBox = () => host.querySelector('.plot > svg')!.getAttribute('viewBox');
    const screen = viewBox();
    window.dispatchEvent(new Event('beforeprint'));
    expect(viewBox()).toMatch(/^0 0 680 /);
    window.dispatchEvent(new Event('afterprint'));
    expect(viewBox()).toBe(screen);
  });
});
