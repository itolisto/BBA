import {
  afterNextRender,
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  signal,
  viewChild
} from '@angular/core';
import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';
import { barPath, ChartColor, chartColor, labelStride, niceAxis, placeLabels, px, scaleLinear } from './chart-scale';
import { EmptyStateComponent } from './empty-state';
import { formatAmount, formatAxisMoney } from './format';
import { TableComponent } from './table';

/** One series of a column chart: its values, one per category, are integer cents (or plain integers with a `format`). */
export interface ColumnChartSeries {
  readonly key: string;
  readonly label: string;
  readonly values: readonly number[];
  readonly kind: 'column' | 'line';
  /** One chart token for the series, or one per category (the `single` variant's ordinal steps, `chart-seq-1` … `chart-seq-5`). */
  readonly color: ChartColor | readonly ChartColor[];
}

// Pixel geometry of the drawing (SVG user units, drawn 1:1 with the measured width): the plot, the axis band under it, the marks.
const PLOT_TOP = 10;
const PLOT_BOTTOM = 210;
const HEIGHT = 236;
const LABEL_BASELINE = 228;
const RIGHT = 8;
const CHAR = 7;
const COLUMN_MAX = 24;
const GAP = 2;
const DEFAULT_WIDTH = 640;
/** The width drawn for paper: about a letter page's text width, so the printed chart scales near 1:1 and its labels stay legible. */
const PRINT_WIDTH = 680;

/**
 * Columns for ordered categories, with at most one line on the same axis (components.md, "Charts"; the `dataviz` method). One SVG
 * (`role="img"`) drawn at the container's width; its categories are one tab stop (Left, Right, Home, End) whose bands carry the
 * figures as their names and show the tooltip on hover and focus; "Ver tabla" swaps the drawing for a table of the same figures.
 * Every value 0, or no category: an empty state. Loading and errors are the card's.
 */
@Component({
  selector: 'bba-column-chart',
  imports: [ButtonComponent, EmptyStateComponent, NgTemplateOutlet, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (empty()) {
      <bba-empty-state icon="inbox" [title]="emptyTitle() || ('ui.chart.empty' | translate)" />
    } @else {
      <div class="head">
        <span class="text-caption">{{ caption() }}</span>
        <bba-button
          class="no-print"
          variant="text"
          size="sm"
          [label]="(table() ? 'ui.chart.hideTable' : 'ui.chart.showTable') | translate"
          (clicked)="table.set(!table())"
        />
      </div>
      @if (table()) {
        <bba-table [label]="accessibleName()">
          <thead>
            <tr>
              @for (heading of headings(); track $index) {
                <th scope="col" [class.num]="$index > 0">{{ heading }}</th>
              }
            </tr>
          </thead>
          <tbody>
            @for (category of categories(); track $index; let i = $index) {
              <tr>
                <th scope="row">{{ category }}</th>
                @for (s of series(); track s.key) {
                  <td class="num">{{ format()(value(s, i)) }}</td>
                }
              </tr>
            }
          </tbody>
          @if (totalRow()) {
            <tfoot>
              <tr>
                <th scope="row">{{ 'ui.chart.total' | translate }}</th>
                @for (total of totals(); track $index) {
                  <td class="num">{{ format()(total) }}</td>
                }
              </tr>
            </tfoot>
          }
        </bba-table>
      } @else {
        @if (series().length > 1) {
          <ul class="legend" [attr.aria-label]="'ui.chart.legend' | translate">
            @for (s of series(); track s.key) {
              <li>
                <ng-container *ngTemplateOutlet="key; context: { $implicit: s }" />
                {{ s.label }}
              </li>
            }
          </ul>
        }
        <div #plot class="plot">
          @let v = drawing();
          <svg role="img" [attr.aria-label]="accessibleName()" [attr.viewBox]="'0 0 ' + v.width + ' ' + v.height">
            @if (active() !== null) {
              <rect
                class="hover no-print"
                [attr.x]="v.bands[active()!].x"
                [attr.y]="v.top"
                [attr.width]="v.band"
                [attr.height]="v.plotHeight"
              />
            }
            @for (tick of v.ticks; track $index) {
              <line [class]="tick.zero ? 'zero' : 'grid'" [attr.x1]="v.left" [attr.x2]="v.right" [attr.y1]="tick.y" [attr.y2]="tick.y" />
              <text class="tick" text-anchor="end" dy="0.32em" [attr.x]="v.left - 8" [attr.y]="tick.y">{{ tick.label }}</text>
            }
            @for (column of v.columns; track $index) {
              <path [attr.d]="column.d" [style.fill]="column.color" />
            }
            @if (v.line; as line) {
              <path class="line" stroke-width="2" [attr.d]="line.d" [style.stroke]="line.color" />
              @for (dot of line.dots; track $index) {
                <circle class="dot" r="4" stroke-width="2" [attr.cx]="dot.x" [attr.cy]="dot.y" [style.fill]="line.color" />
              }
            }
            @for (label of v.labels; track $index) {
              <text class="tick" text-anchor="middle" [attr.x]="label.x" [attr.y]="labelBaseline">{{ label.text }}</text>
            }
          </svg>
          <div class="bands" role="list" (keydown)="onKey($event)" (pointerleave)="hovered.set(null)" (focusout)="onFocusOut($event)">
            @for (band of v.bands; track $index; let i = $index) {
              <div
                class="band"
                role="listitem"
                [attr.tabindex]="i === tabStop() ? 0 : -1"
                [attr.aria-label]="bandLabel(i)"
                [style.left.%]="band.startPct"
                [style.width.%]="band.widthPct"
                (pointerenter)="hover(i)"
                (focus)="focusBand(i)"
              ></div>
            }
          </div>
          @if (active() !== null) {
            @let band = v.bands[active()!];
            <div
              class="tip no-print"
              aria-hidden="true"
              [style.left.%]="band.flip ? null : band.startPct + band.widthPct"
              [style.right.%]="band.flip ? 100 - band.startPct : null"
              [style.max-width.%]="band.flip ? band.startPct : 100 - band.startPct - band.widthPct"
            >
              <strong>{{ categories()[active()!] }}</strong>
              @for (s of series(); track s.key) {
                <span class="row">
                  <strong>
                    <ng-container *ngTemplateOutlet="key; context: { $implicit: s, index: active() }" />
                    {{ format()(value(s, active()!)) }}
                  </strong>
                  {{ s.label }}
                </span>
              }
            </div>
          }
        </div>
      }
    }
    <ng-template #key let-s let-index="index">
      <svg class="key" viewBox="0 0 16 12" aria-hidden="true">
        @if (s.kind === 'line') {
          <line x1="0" x2="16" y1="6" y2="6" stroke-width="2" [style.stroke]="colorOf(s, index ?? 0)" />
        } @else {
          <rect x="3" y="1" width="10" height="10" rx="2" [style.fill]="colorOf(s, index ?? 0)" />
        }
      </svg>
    </ng-template>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      min-width: 0;
    }
    @media print {
      :host {
        break-inside: avoid;
      }
    }
    .head,
    .legend {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-4);
    }
    .head > bba-button {
      margin-inline-start: auto;
    }
    .legend {
      margin: 0;
      padding: 0;
      list-style: none;
      font-size: var(--font-size-small);
      color: var(--text-secondary);
    }
    .legend li,
    .row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0 var(--space-2);
    }
    .row strong {
      display: inline-flex;
      align-items: center;
      gap: var(--space-2);
      white-space: nowrap;
    }
    .key {
      flex-shrink: 0;
      width: var(--space-4);
      height: var(--space-3);
    }
    .plot {
      position: relative;
    }
    .plot > svg {
      display: block;
      width: 100%;
      height: auto;
    }
    .tick {
      fill: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-variant-numeric: tabular-nums;
    }
    .grid {
      stroke: var(--border);
    }
    .zero {
      stroke: var(--border-strong);
    }
    line {
      shape-rendering: crispEdges;
    }
    .hover {
      fill: var(--bg-sunken);
    }
    .line {
      fill: none;
      stroke-linejoin: round;
      stroke-linecap: round;
    }
    .dot {
      stroke: var(--bg-surface);
    }
    .band {
      position: absolute;
      inset-block: 0;
      outline: none;
    }
    .band:focus-visible {
      outline: 2px solid var(--focus-ring);
      outline-offset: -2px;
      border-radius: var(--radius-sm);
    }
    .tip {
      position: absolute;
      top: 0;
      box-sizing: border-box;
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding: var(--space-2) var(--space-3);
      border-radius: var(--radius-md);
      background: var(--tooltip-bg);
      color: var(--tooltip-text);
      box-shadow: var(--shadow-lg);
      font-size: var(--font-size-small);
      font-variant-numeric: tabular-nums;
      pointer-events: none;
    }
    /* The total row reads as content, as the reports' totals rows: not as the column headers the table's header cells look like. */
    tfoot :is(th, td) {
      font-size: inherit;
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      background: var(--bg-sunken);
    }
  `
})
export class ColumnChartComponent {
  /** The ordered categories' labels (months, years, buckets). */
  readonly categories = input.required<readonly string[]>();
  /** One or two column series, grouped, and at most one line, all on the same axis. */
  readonly series = input.required<readonly ColumnChartSeries[]>();
  /** The SVG's and the table's name: the card's heading and the cut. */
  readonly accessibleName = input.required<string>();
  /** The cut ("Del 01/01/2026 al 17/11/2026"), shown beside "Ver tabla". */
  readonly caption = input('');
  /** The table view's column headings: the categories' first, then one per series (a series without one shows its label). */
  readonly tableHeadings = input<readonly string[]>([]);
  /** Whether the table view adds a "Total" row: only where the series add up (months, buckets). */
  readonly totalRow = input(false);
  /** A value in full, for the tooltip, the names and the table: `Q 1,234.56` / `-Q 1,234.56` by default (integer cents). */
  readonly format = input<(value: number) => string>(formatAmount);
  /** The empty state's title, naming what has no figures ("Sin ventas ni resultados registrados en 2026."); a generic one by default. */
  readonly emptyTitle = input('');
  /** The axis labels from its ticks; by default compact money with the default `format`, else `format` on each tick. */
  readonly axisFormat = input<((ticks: readonly number[]) => string[]) | null>(null);

  protected readonly labelBaseline = LABEL_BASELINE;
  protected readonly table = signal(false);
  protected readonly hovered = signal<number | null>(null);
  protected readonly focused = signal<number | null>(null);
  protected readonly dismissed = signal(false);
  protected readonly roving = signal(0);
  /** The band that takes the tab stop, kept inside the categories when they change (a refetch with fewer months). */
  protected readonly tabStop = computed(() => Math.max(0, Math.min(this.roving(), this.categories().length - 1)));
  /** The band whose tooltip shows: hovered, else focused; none once dismissed or when it no longer exists. */
  protected readonly active = computed(() => {
    const index = this.dismissed() ? null : (this.hovered() ?? this.focused());
    return index !== null && index < this.categories().length ? index : null;
  });
  private readonly width = signal(DEFAULT_WIDTH);
  /** While the page prints: the browser lays out the paper without telling the `ResizeObserver` first, so the drawing would be the
   * screen's, scaled down to the sheet with tiny labels; it is redrawn at `PRINT_WIDTH` instead. */
  private readonly printing = signal(false);
  private readonly plot = viewChild<ElementRef<HTMLElement>>('plot');
  private readonly host: HTMLElement = inject(ElementRef).nativeElement;

  protected readonly empty = computed(
    () => this.categories().length === 0 || this.series().every((s) => this.categories().every((_, i) => this.value(s, i) === 0))
  );

  protected readonly headings = computed(() => [
    this.tableHeadings()[0] ?? '',
    ...this.series().map((s, i) => this.tableHeadings()[i + 1] ?? s.label)
  ]);

  protected readonly totals = computed(() => this.series().map((s) => this.categories().reduce((sum, _, i) => sum + this.value(s, i), 0)));

  /** Everything the SVG draws, in pixels, at the measured width. */
  protected readonly drawing = computed(() => {
    const categories = this.categories();
    const series = this.series();
    const count = Math.max(categories.length, 1);
    const width = this.printing() ? PRINT_WIDTH : Math.max(this.width(), 200);
    const axis = niceAxis(series.flatMap((s) => categories.map((_, i) => this.value(s, i))));
    const tickLabels =
      this.axisFormat()?.(axis.ticks) ?? (this.format() === formatAmount ? formatAxisMoney(axis.ticks) : axis.ticks.map(this.format()));
    const left = Math.max(...tickLabels.map((label) => label.length)) * CHAR + 12;
    const right = width - RIGHT;
    const band = (right - left) / count;
    const y = scaleLinear(axis.min, axis.max, PLOT_BOTTOM, PLOT_TOP);
    const zero = y(0);

    const columnSeries = series.filter((s) => s.kind === 'column');
    const perGroup = columnSeries.length;
    const columnWidth = perGroup ? Math.max(1, Math.min(COLUMN_MAX, (band * 0.7 - GAP * (perGroup - 1)) / perGroup)) : 0;
    const groupWidth = perGroup * columnWidth + GAP * Math.max(perGroup - 1, 0);
    const columns = categories
      .flatMap((_, i) =>
        columnSeries.map((s, k) => {
          const value = this.value(s, i);
          const x = left + i * band + (band - groupWidth) / 2 + k * (columnWidth + GAP);
          const top = Math.min(y(value), zero);
          const d = barPath(x, top, columnWidth, Math.abs(y(value) - zero), value < 0 ? 'bottom' : 'top');
          return { d, color: this.colorOf(s, i) };
        })
      )
      .filter((column) => column.d);

    const lineSeries = series.find((s) => s.kind === 'line');
    const dots = lineSeries ? categories.map((_, i) => ({ x: px(left + (i + 0.5) * band), y: px(y(this.value(lineSeries, i))) })) : [];
    const line = lineSeries
      ? { color: this.colorOf(lineSeries, 0), dots, d: dots.map((dot, i) => `${i ? 'L' : 'M'}${dot.x},${dot.y}`).join('') }
      : null;

    // The stride leaves room for every label but the last, which is always written (a cut month's is the longest, "dic (al 1)").
    const stride = labelStride(band, Math.max(...categories.slice(0, -1).map((c) => c.length), 1), CHAR);
    // A label is centred under its band, the last one pulled in so the drawing's right edge never cuts it.
    const centers = categories.map((text, i) => Math.min(left + (i + 0.5) * band, width - (text.length * CHAR) / 2));
    const written = placeLabels(
      centers,
      categories.map((text) => text.length * CHAR),
      stride
    );
    return {
      width: px(width),
      height: HEIGHT,
      left: px(left),
      right: px(right),
      top: PLOT_TOP,
      plotHeight: PLOT_BOTTOM - PLOT_TOP,
      band: px(band),
      ticks: axis.ticks.map((tick, i) => ({ y: px(y(tick)) + 0.5, label: tickLabels[i], zero: tick === 0 })),
      columns,
      line,
      labels: written.map((i) => ({ text: categories[i], x: px(centers[i]) })),
      bands: categories.map((_, i) => ({
        x: px(left + i * band),
        startPct: ((left + i * band) / width) * 100,
        widthPct: (band / width) * 100,
        flip: left + (i + 0.5) * band > width / 2
      })),
      stride
    };
  });

  constructor() {
    const destroyRef = inject(DestroyRef);
    afterNextRender(() => {
      if (typeof ResizeObserver === 'undefined') return;
      const observer = new ResizeObserver(([entry]) => {
        const width = Math.round(entry.contentRect.width);
        if (width > 0) this.width.set(width);
      });
      observer.observe(this.host);
      destroyRef.onDestroy(() => observer.disconnect());
    });
    // Redrawn for paper inside `beforeprint` itself (the change detection is run there, not scheduled), so the sheet gets it.
    const view = inject(DOCUMENT).defaultView;
    const changes = inject(ChangeDetectorRef);
    const print = (printing: boolean) => () => {
      this.printing.set(printing);
      changes.detectChanges();
    };
    const before = print(true);
    const after = print(false);
    view?.addEventListener('beforeprint', before);
    view?.addEventListener('afterprint', after);
    destroyRef.onDestroy(() => {
      view?.removeEventListener('beforeprint', before);
      view?.removeEventListener('afterprint', after);
    });
  }

  /** A series' value at a category; a missing one is 0. */
  protected value(series: ColumnChartSeries, index: number): number {
    return series.values[index] ?? 0;
  }

  protected colorOf(series: ColumnChartSeries, index: number): string {
    const color = series.color;
    return chartColor(typeof color === 'string' ? color : color[index % color.length]);
  }

  /** The focusable band's name: "<category>: <series> <value>, …", the tooltip's text. */
  protected bandLabel(index: number): string {
    const figures = this.series().map((s) => `${s.label} ${this.format()(this.value(s, index))}`);
    return `${this.categories()[index]}: ${figures.join(', ')}`;
  }

  protected hover(index: number): void {
    this.dismissed.set(false);
    this.hovered.set(index);
  }

  protected focusBand(index: number): void {
    // The latest gesture wins: a band reached by the keyboard shows its own tooltip, not the one the pointer left behind.
    this.dismissed.set(false);
    this.hovered.set(null);
    this.roving.set(index);
    this.focused.set(index);
  }

  protected onFocusOut(event: FocusEvent): void {
    if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) this.focused.set(null);
  }

  protected onKey(event: KeyboardEvent): void {
    const last = this.categories().length - 1;
    const current = this.tabStop();
    const next =
      event.key === 'ArrowRight'
        ? Math.min(last, current + 1)
        : event.key === 'ArrowLeft'
          ? Math.max(0, current - 1)
          : event.key === 'Home'
            ? 0
            : event.key === 'End'
              ? last
              : null;
    if (event.key === 'Escape') {
      this.dismissed.set(true);
      return;
    }
    if (next === null) return;
    event.preventDefault();
    this.roving.set(next);
    this.plot()?.nativeElement.querySelectorAll<HTMLElement>('.band')[next]?.focus();
  }
}
