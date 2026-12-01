import { ChangeDetectionStrategy, Component, computed, ElementRef, input, signal, viewChild } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';
import { barPath, ChartColor, chartColor, px, scaleLinear } from './chart-scale';
import { ChartBands, chartWidth } from './chart-view';
import { EmptyStateComponent } from './empty-state';
import { formatAmount } from './format';
import { TableComponent } from './table';

/** One row of a bar chart: its name, its value (integer cents, or a plain integer with a `format`) and an optional text at its end. */
export interface BarChartRow {
  readonly label: string;
  readonly value: number;
  /** Written at the bar's end instead of the value (the share "80.0 %"), and as the table's third column. */
  readonly note?: string;
}

/**
 * The rows in the order they are drawn: from the highest value to the lowest, ties in the order given (a stable sort), unless the
 * caller keeps its own order.
 */
export function rankRows(rows: readonly BarChartRow[], order: 'value' | 'given' = 'value'): BarChartRow[] {
  return order === 'given' ? [...rows] : [...rows].sort((a, b) => b.value - a.value);
}

// Pixel geometry (SVG user units, drawn 1:1 with the measured width): a row's pitch and its bar, the gaps around the value labels.
const ROW = 32;
const BAR = 20;
const PAD = 4;
const RIGHT = 8;
/** An estimate of a caption-size character (the value labels) and of a small-size one (the names), for the gutters. */
const CHAR = 7;
const NAME_CHAR = 7.5;
const LABEL_GAP = 6;
/** Under this width for the bars, the value labels give way to the bars: the names, the tooltip and the table still carry them. */
const MIN_PLOT = 96;
const DEFAULT_WIDTH = 640;
const PRINT_WIDTH = 680;

/**
 * Horizontal bars, one row per category (components.md, "Charts"; the `dataviz` method): `ranked` in one colour, or `diverging`
 * around the zero line, a positive value to the right in `chart-positive` and a negative one to the left in `chart-negative`, the
 * sign also written. Names on the left (cut with an ellipsis, whole in the tooltip and the table), the value or the note at each
 * bar's end. One SVG (`role="img"`) drawn at the container's width, its rows one tab stop (Up, Down, Home, End) whose bands carry
 * the figures as their names and show the tooltip on hover and focus; "Ver tabla" swaps the drawing for a table of the same
 * figures. No row, or every value 0: an empty state. Loading and errors are the card's.
 */
@Component({
  selector: 'bba-bar-chart',
  imports: [ButtonComponent, EmptyStateComponent, TableComponent, TranslatePipe],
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
            @for (row of ranked(); track $index) {
              <tr>
                <th scope="row">{{ row.label }}</th>
                <td class="num">{{ format()(row.value) }}</td>
                @if (headings().length > 2) {
                  <td class="num">{{ row.note ?? '' }}</td>
                }
              </tr>
            }
          </tbody>
        </bba-table>
      } @else {
        <div #plot class="plot">
          @let v = drawing();
          <svg role="img" [attr.aria-label]="accessibleName()" [attr.viewBox]="'0 0 ' + v.width + ' ' + v.height">
            @if (nav.active() !== null) {
              <rect class="hover no-print" x="0" [attr.y]="v.rows[nav.active()!].top" [attr.width]="v.width" [attr.height]="rowHeight" />
            }
            @for (bar of v.rows; track $index) {
              @if (bar.d) {
                <path [attr.d]="bar.d" [style.fill]="bar.color" />
              }
              @if (v.endLabels) {
                <!-- Bound as textContent: an interpolation the formatter moves onto its own line adds a leading space to SVG text. -->
                <text
                  class="end"
                  dy="0.32em"
                  [attr.x]="bar.labelX"
                  [attr.y]="bar.middle"
                  [attr.text-anchor]="bar.anchor"
                  [textContent]="bar.end"
                ></text>
              }
            }
            <line class="zero" [attr.x1]="v.zero" [attr.x2]="v.zero" [attr.y1]="pad" [attr.y2]="v.height - pad" />
          </svg>
          <div class="names" aria-hidden="true">
            @for (bar of v.rows; track $index) {
              <div [style.top.%]="bar.topPct" [style.height.%]="bar.heightPct" [style.width.%]="v.namesPct">
                <span>{{ bar.label }}</span>
              </div>
            }
          </div>
          <div
            class="bands"
            role="list"
            (keydown)="nav.key($event)"
            (pointerleave)="nav.hovered.set(null)"
            (focusout)="nav.focusOut($event)"
          >
            @for (bar of v.rows; track $index; let i = $index) {
              <div
                class="band"
                role="listitem"
                [attr.tabindex]="i === nav.tabStop() ? 0 : -1"
                [attr.aria-label]="bandLabel(i)"
                [style.top.%]="bar.topPct"
                [style.height.%]="bar.heightPct"
                (pointerenter)="nav.hover(i)"
                (focus)="nav.focus(i)"
              ></div>
            }
          </div>
          @if (nav.active() !== null) {
            @let index = nav.active()!;
            @let bar = v.rows[index];
            <div
              class="tip no-print"
              aria-hidden="true"
              [style.left.%]="v.namesPct"
              [style.max-width.%]="100 - v.namesPct"
              [style.top.%]="bar.flip ? null : bar.topPct + bar.heightPct"
              [style.bottom.%]="bar.flip ? 100 - bar.topPct : null"
            >
              <strong>{{ bar.label }}</strong>
              <span class="row">
                <strong>
                  <svg class="key" viewBox="0 0 16 12" aria-hidden="true">
                    <rect x="3" y="1" width="10" height="10" rx="2" [style.fill]="bar.color" />
                  </svg>
                  {{ format()(ranked()[index].value) }}
                </strong>
                {{ headings()[1] }}
              </span>
              @if (ranked()[index].note; as note) {
                <span class="row"
                  ><strong>{{ note }}</strong> {{ headings()[2] }}</span
                >
              }
            </div>
          }
        </div>
      }
    }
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
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-4);
    }
    .head > bba-button {
      margin-inline-start: auto;
    }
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
    .end {
      fill: var(--text-secondary);
      font-size: var(--font-size-caption);
      font-variant-numeric: tabular-nums;
    }
    .zero {
      stroke: var(--border-strong);
      shape-rendering: crispEdges;
    }
    .hover {
      fill: var(--bg-sunken);
    }
    .names > div {
      position: absolute;
      left: 0;
      box-sizing: border-box;
      display: flex;
      align-items: center;
      padding-inline: var(--space-2);
      font-size: var(--font-size-small);
      color: var(--text-primary);
    }
    .names span {
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .names,
    .tip {
      pointer-events: none;
    }
    .band {
      position: absolute;
      inset-inline: 0;
      outline: none;
    }
    .band:focus-visible {
      outline: 2px solid var(--focus-ring);
      outline-offset: -2px;
      border-radius: var(--radius-sm);
    }
    .tip rect {
      stroke: var(--tooltip-text);
    }
    .tip {
      position: absolute;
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
    }
  `
})
export class BarChartComponent {
  /** One row per category: its name, its value and an optional note at the bar's end. */
  readonly rows = input.required<readonly BarChartRow[]>();
  /** `ranked`: one colour, the parts of a whole or a ranking. `diverging`: around the zero line, the sign by side and colour. */
  readonly variant = input<'ranked' | 'diverging'>('ranked');
  /** The bars' colour in the `ranked` variant (the regions' income: `chart-series-1`). */
  readonly color = input<ChartColor>('chart-series-1');
  /** `value`: from the highest to the lowest, ties as given. `given`: the caller's order. */
  readonly order = input<'value' | 'given'>('value');
  /** The SVG's and the table's name: the card's heading and the cut. */
  readonly accessibleName = input.required<string>();
  /** The cut ("Enero a noviembre de 2026"), shown beside "Ver tabla". */
  readonly caption = input('');
  /** The table view's column headings: the rows', the value's (also its name in the tooltip), then the note's when there is one. */
  readonly tableHeadings = input<readonly string[]>([]);
  /** A value in full: `Q 1,234.56` / `-Q 1,234.56` by default (integer cents). */
  readonly format = input<(value: number) => string>(formatAmount);
  /** The empty state's title, naming what has no figures; a generic one by default. */
  readonly emptyTitle = input('');

  protected readonly rowHeight = ROW;
  protected readonly pad = PAD;
  protected readonly table = signal(false);
  protected readonly nav = new ChartBands(
    () => this.ranked().length,
    { previous: 'ArrowUp', next: 'ArrowDown' },
    (index) => this.plot()?.nativeElement.querySelectorAll<HTMLElement>('.band')[index]?.focus()
  );
  private readonly width = chartWidth(DEFAULT_WIDTH, PRINT_WIDTH);
  private readonly plot = viewChild<ElementRef<HTMLElement>>('plot');

  protected readonly ranked = computed(() => rankRows(this.rows(), this.order()));
  protected readonly empty = computed(() => this.rows().every((row) => row.value === 0));
  protected readonly headings = computed(() => {
    const given = this.tableHeadings();
    const noted = given.length > 2 || this.rows().some((row) => row.note !== undefined);
    return noted ? [given[0] ?? '', given[1] ?? '', given[2] ?? ''] : [given[0] ?? '', given[1] ?? ''];
  });

  /** Everything the SVG draws, in pixels, at the measured width. */
  protected readonly drawing = computed(() => {
    const rows = this.ranked();
    const width = this.width();
    const height = PAD * 2 + rows.length * ROW;
    const ends = rows.map((row) => row.note ?? this.format()(row.value));
    const longestName = Math.max(...rows.map((row) => row.label.length), 1);
    const names = Math.min(Math.max(longestName * NAME_CHAR + 20, 72), Math.round(width * 0.45));
    const room = (negative: boolean) =>
      Math.max(0, ...rows.map((row, i) => (row.value < 0 === negative ? ends[i].length * CHAR + LABEL_GAP + 2 : 0)));
    let [before, after] = [room(true), room(false)];
    const plotRight = width - RIGHT;
    const endLabels = plotRight - names - before - after >= MIN_PLOT;
    if (!endLabels) [before, after] = [0, 0];
    const low = Math.min(0, ...rows.map((row) => row.value));
    const high = Math.max(0, ...rows.map((row) => row.value));
    const x = scaleLinear(low, high, names + before, plotRight - after);
    const zero = x(0);
    const positive: ChartColor = this.variant() === 'diverging' ? 'chart-positive' : this.color();
    const negative: ChartColor = this.variant() === 'diverging' ? 'chart-negative' : this.color();
    return {
      width: px(width),
      height,
      zero: px(Math.round(zero) + 0.5),
      namesPct: (names / width) * 100,
      endLabels,
      rows: rows.map((row, i) => {
        const top = PAD + i * ROW;
        const barTop = top + (ROW - BAR) / 2;
        const end = x(row.value);
        const d =
          row.value > 0
            ? barPath(zero, barTop, end - zero, BAR, 'right')
            : row.value < 0
              ? barPath(end, barTop, zero - end, BAR, 'left')
              : '';
        return {
          label: row.label,
          d,
          color: chartColor(row.value < 0 ? negative : positive),
          end: ends[i],
          labelX: px(row.value < 0 ? end - LABEL_GAP : end + LABEL_GAP),
          anchor: row.value < 0 ? 'end' : 'start',
          top,
          middle: px(top + ROW / 2),
          topPct: (top / height) * 100,
          heightPct: (ROW / height) * 100,
          flip: top + ROW / 2 > height / 2 && rows.length > 2
        };
      })
    };
  });

  /** The focusable row's name: "<name>: <value's heading> <value>, <note's heading> <note>", the tooltip's text. */
  protected bandLabel(index: number): string {
    const row = this.ranked()[index];
    const [, valueName, noteName] = this.headings();
    const figures = [`${valueName ? valueName + ' ' : ''}${this.format()(row.value)}`];
    if (row.note !== undefined) figures.push(`${noteName ? noteName + ' ' : ''}${row.note}`);
    return `${row.label}: ${figures.join(', ')}`;
  }
}
