import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { ColumnChartComponent, ColumnChartSeries } from './column-chart';

const SALES: ColumnChartSeries = {
  key: 'sales',
  label: 'Ventas netas',
  kind: 'column',
  color: 'chart-series-1',
  values: [100000, 250000, 0]
};
const RESULT: ColumnChartSeries = {
  key: 'result',
  label: 'Resultado',
  kind: 'line',
  color: 'chart-series-2',
  values: [-25000, 40000, -5000]
};

describe('bba-column-chart', () => {
  const create = (categories: string[], series: ColumnChartSeries[], extra: Record<string, unknown> = {}) => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(ColumnChartComponent);
    fixture.componentRef.setInput('categories', categories);
    fixture.componentRef.setInput('series', series);
    fixture.componentRef.setInput('accessibleName', 'Ventas y resultado por mes');
    for (const [name, value] of Object.entries(extra)) fixture.componentRef.setInput(name, value);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    return { fixture, host };
  };

  it('is one named image, with a legend for two series', () => {
    const { host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    const svg = host.querySelector('.plot > svg')!;
    expect(svg.getAttribute('role')).toBe('img');
    expect(svg.getAttribute('aria-label')).toBe('Ventas y resultado por mes');
    expect([...host.querySelectorAll('.legend li')].map((li) => li.textContent!.trim())).toEqual(['Ventas netas', 'Resultado']);
  });

  it('draws a plan in its style: an outlined column and a dashed line with hollow points (slice 18d)', () => {
    const plannedSales: ColumnChartSeries = { ...SALES, key: 'plannedSales', label: 'Presupuesto ventas', style: 'outlined' };
    const plannedResult: ColumnChartSeries = { ...RESULT, key: 'plannedResult', label: 'Presupuesto resultado', style: 'dashed' };
    const { host } = create(['ene', 'feb', 'mar'], [SALES, plannedSales, RESULT, plannedResult]);
    const svg = host.querySelector('.plot > svg')!;
    // Two of the three categories have sales: a solid and an outlined column each, in the same colour.
    expect(svg.querySelectorAll(':scope > path.outlined')).toHaveLength(2);
    expect(svg.querySelector<SVGPathElement>(':scope > path.outlined')!.style.stroke).toBe('var(--chart-series-1)');
    const lines = [...svg.querySelectorAll('path.line')];
    expect(lines.map((line) => line.getAttribute('stroke-dasharray'))).toEqual([null, '6 4']);
    expect(svg.querySelectorAll('circle.dot.hollow')).toHaveLength(3);
    expect([...host.querySelectorAll('.legend li')].map((li) => li.textContent!.trim())).toEqual([
      'Ventas netas',
      'Presupuesto ventas',
      'Resultado',
      'Presupuesto resultado'
    ]);
    expect(host.querySelectorAll('.legend rect.outlined')).toHaveLength(1);
    expect(host.querySelector('.legend line[stroke-dasharray]')).not.toBeNull();
  });

  it('has no legend for one series, and one colour step per category when given', () => {
    const aging: ColumnChartSeries = {
      key: 'balance',
      label: 'Saldo',
      kind: 'column',
      color: ['chart-seq-1', 'chart-seq-2', 'chart-seq-3'],
      values: [500, 300, 200]
    };
    const { host } = create(['Corriente', '1–30', '31–60'], [aging]);
    expect(host.querySelector('.legend')).toBeNull();
    const fills = [...host.querySelectorAll<SVGPathElement>('.plot > svg > path')].map((path) => path.style.fill);
    expect(fills).toEqual(['var(--chart-seq-1)', 'var(--chart-seq-2)', 'var(--chart-seq-3)']);
  });

  it('names each category band with every series and its signed value, one tab stop moved by the arrows', () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    const bands = () => [...host.querySelectorAll<HTMLElement>('.band')];
    expect(bands().map((band) => band.getAttribute('aria-label'))).toEqual([
      'ene: Ventas netas Q 1,000.00, Resultado -Q 250.00',
      'feb: Ventas netas Q 2,500.00, Resultado Q 400.00',
      'mar: Ventas netas Q 0.00, Resultado -Q 50.00'
    ]);
    expect(bands().map((band) => band.tabIndex)).toEqual([0, -1, -1]);

    const list = host.querySelector('.bands')!;
    list.dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
    fixture.detectChanges();
    expect(bands().map((band) => band.tabIndex)).toEqual([-1, -1, 0]);
    list.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }));
    fixture.detectChanges();
    expect(bands().map((band) => band.tabIndex)).toEqual([-1, 0, -1]);
  });

  it('keeps one tab stop and no stale tooltip when the categories shrink under a focused band', () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    const last = host.querySelectorAll<HTMLElement>('.band')[2];
    last.dispatchEvent(new FocusEvent('focus'));
    fixture.detectChanges();
    expect(host.querySelector('.tip')).not.toBeNull();
    fixture.componentRef.setInput('categories', ['ene']);
    fixture.componentRef.setInput('series', [{ ...SALES, values: [100000] }]);
    expect(() => fixture.detectChanges()).not.toThrow();
    expect([...host.querySelectorAll<HTMLElement>('.band')].map((band) => band.tabIndex)).toEqual([0]);
    expect(host.querySelector('.tip')).toBeNull();
  });

  it('follows the keyboard after the pointer: a focused band shows its own tooltip, not the hovered one', () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    const bands = host.querySelectorAll<HTMLElement>('.band');
    bands[2].dispatchEvent(new PointerEvent('pointerenter'));
    fixture.detectChanges();
    expect(host.querySelector('.tip strong')!.textContent).toBe('mar');
    bands[0].dispatchEvent(new FocusEvent('focus'));
    fixture.detectChanges();
    expect(host.querySelector('.tip strong')!.textContent).toBe('ene');
  });

  it('shows the tooltip with every series on focus, and hides it on Escape', () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    const band = host.querySelectorAll<HTMLElement>('.band')[1];
    band.dispatchEvent(new FocusEvent('focus'));
    fixture.detectChanges();
    const tip = host.querySelector('.tip')!;
    expect(tip.textContent).toContain('feb');
    expect(tip.textContent).toContain('Q 2,500.00');
    expect(tip.textContent).toContain('Q 400.00');
    host.querySelector('.bands')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    expect(host.querySelector('.tip')).toBeNull();
  });

  it('spans the axis below zero for a negative value, the zero line drawn and the column hanging under it', () => {
    const loss: ColumnChartSeries = { key: 'r', label: 'Resultado', kind: 'column', color: 'chart-negative', values: [-30000, 60000] };
    const { host } = create(['2026', '2027'], [loss]);
    const labels = [...host.querySelectorAll('text.tick[text-anchor="end"]')].map((text) => text.textContent);
    expect(labels).toEqual(['-Q 400', '-Q 200', 'Q 0', 'Q 200', 'Q 400', 'Q 600']);
    const zeroY = Number(host.querySelector('line.zero')!.getAttribute('y1')) - 0.5;
    const [negative, positive] = [...host.querySelectorAll('.plot > svg > path')].map((path) =>
      /^M[\d.]+,([\d.]+)V([\d.]+)/.exec(path.getAttribute('d')!)!.slice(1).map(Number)
    );
    // Both start square on the zero line; the loss runs down from it to its rounded end, the profit up.
    expect(negative[0]).toBeCloseTo(zeroY, 1);
    expect(positive[0]).toBeCloseTo(zeroY, 1);
    expect(negative[1]).toBeGreaterThan(zeroY);
    expect(positive[1]).toBeLessThan(zeroY);
  });

  it('writes every Nth category label when the bands are too narrow for all of them', () => {
    const months = Array.from({ length: 12 }, (_, i) => `mes número ${i + 1}`);
    const { host } = create(months, [{ ...SALES, values: months.map((_, i) => (i + 1) * 1000) }]);
    const written = [...host.querySelectorAll('text.tick[text-anchor="middle"]')].map((text) => text.textContent);
    expect(written.length).toBeLessThan(12);
    expect(written[0]).toBe('mes número 1');
    expect(host.querySelectorAll('.band')).toHaveLength(12);
  });

  it('always writes the last label, a cut month, even when it is the longest', () => {
    const months = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic (al 1)'];
    const { host } = create(months, [{ ...SALES, values: months.map((_, i) => (i + 1) * 1000) }]);
    const written = [...host.querySelectorAll('text.tick[text-anchor="middle"]')].map((text) => text.textContent);
    expect(written[0]).toBe('ene');
    expect(written.at(-1)).toBe('dic (al 1)');
  });

  it('writes the shorter axis label under a column, the band, the tooltip and the table keeping the category', () => {
    const months = ['oct', 'nov', 'dic (al 1)'];
    const { host } = create(months, [{ ...SALES, values: [1000, 2000, 3000] }], { axisLabels: ['oct', 'nov', 'dic*'] });
    const written = [...host.querySelectorAll('text.tick[text-anchor="middle"]')].map((text) => text.textContent);
    expect(written).toEqual(['oct', 'nov', 'dic*']);
    expect(host.querySelectorAll('.band')[2].getAttribute('aria-label')).toBe('dic (al 1): Ventas netas Q 30.00');
  });

  it('redraws at the paper width while the page prints, and back after', async () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT]);
    await fixture.whenStable();
    const viewBox = () => host.querySelector('.plot > svg')!.getAttribute('viewBox');
    const screen = viewBox();
    window.dispatchEvent(new Event('beforeprint'));
    expect(viewBox()).toBe('0 0 680 236');
    window.dispatchEvent(new Event('afterprint'));
    expect(viewBox()).toBe(screen);
  });

  it('swaps the drawing for a table of the very same figures, with its total row, and back', () => {
    const { fixture, host } = create(['ene', 'feb', 'mar'], [SALES, RESULT], { tableHeadings: ['Mes'], totalRow: true });
    const toggle = () => host.querySelector<HTMLButtonElement>('.head bba-button button')!;
    expect(toggle().textContent!.trim()).toBe('ui.chart.showTable');
    toggle().click();
    fixture.detectChanges();
    expect(host.querySelector('.plot')).toBeNull();
    const cells = (selector: string) => [...host.querySelectorAll(selector)].map((cell) => cell.textContent!.trim());
    expect(cells('thead th')).toEqual(['Mes', 'Ventas netas', 'Resultado']);
    expect(cells('tbody tr:nth-child(1) > *')).toEqual(['ene', 'Q 1,000.00', '-Q 250.00']);
    expect(cells('tbody tr:nth-child(3) > *')).toEqual(['mar', 'Q 0.00', '-Q 50.00']);
    expect(cells('tfoot th, tfoot td')).toEqual(['ui.chart.total', 'Q 3,500.00', 'Q 100.00']);
    expect(toggle().textContent!.trim()).toBe('ui.chart.hideTable');
    toggle().click();
    fixture.detectChanges();
    expect(host.querySelector('.plot > svg')).not.toBeNull();
  });

  it('formats plain integers with the given formatter, on the axis too', () => {
    const counts: ColumnChartSeries = { key: 'n', label: 'Facturas', kind: 'column', color: 'chart-series-1', values: [3, 7] };
    const { host } = create(['ene', 'feb'], [counts], { format: (value: number) => `${value} fact.` });
    expect(host.querySelector('.band')!.getAttribute('aria-label')).toBe('ene: Facturas 3 fact.');
    expect(host.querySelector('text.tick[text-anchor="end"]')!.textContent).toBe('0 fact.');
  });

  it('shows the empty state when every value is 0 or there is no category', () => {
    const zero = create(['ene', 'feb'], [{ ...SALES, values: [0, 0] }]).host;
    expect(zero.querySelector('bba-empty-state')).not.toBeNull();
    expect(zero.querySelector('svg[role="img"]')).toBeNull();
    TestBed.resetTestingModule();
    const none = create([], [SALES]).host;
    expect(none.querySelector('bba-empty-state')).not.toBeNull();
  });
});
