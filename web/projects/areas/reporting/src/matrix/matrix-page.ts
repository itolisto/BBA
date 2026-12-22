import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BusinessLineMatrixResponse, MatrixAccount, MatrixFigures } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { OriginNav } from '@bba/core';
import {
  BarChartComponent,
  type BarChartRow,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BoardFilterComponent } from '../dashboards/board-filter';
import { periodOf, periodQuery } from '../dashboards/board-period';
import { marginText, moneyText } from '../dashboards/figures';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { Loader } from '../shared/loader';
import { MATRIX_ROWS, NO_LINE, chosenColumns, columnKey, contributions, isEmpty, tileFigures } from './matrix-view';

/** The most characters of a line's name a column header shows (REP-10). */
const HEADER_NAME_MAX = 14;

/**
 * "Rentabilidad por línea de negocio" (UC-REP-018), the last tab of the boards' frame and the rail's `business-line-profitability`:
 * for a year or one month (`?anio=`, `?mes=`) one column per business line, "Sin línea asignada" and "Total" over BR-REP-023's 13 rows;
 * "Ver cuentas contables" (`?cuentas=1`, which asks `accounts=true`) lists the accounts with movement; "Línea de negocio" (`?linea=`)
 * keeps one column over the same answer, and the bars "Aporte al resultado operativo" show only with every line. CSV and landscape
 * print. A line's name on another board opens it with `?linea=` and the period.
 */
@Component({
  selector: 'bba-matrix-page',
  imports: [
    ReportHeaderComponent,
    BoardFilterComponent,
    KpiTileComponent,
    CardComponent,
    TableComponent,
    BarChartComponent,
    ButtonComponent,
    SelectComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Every board prints landscape (BR-REP-024, V231 L28645-28653), its tables at 8 pt (shared/_dashboard.scss).
  host: { class: 'print-landscape' },
  templateUrl: './matrix-page.html',
  styleUrl: './matrix-page.scss'
})
export class MatrixPage {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly linea = input<string | undefined>();
  readonly cuentas = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly translate = inject(TranslateService);
  /** "Volver a <tablero>" after a drill-down from a board (REP-10); on a direct link, the board of the business lines. */
  protected readonly backOrigin = inject(OriginNav).back({
    url: '/tableros/junta-directiva',
    label: this.translate.instant('reporting.menu.board') as string
  });
  private readonly router = inject(Router);
  protected readonly today = todayInGuatemala();

  protected readonly period = computed(() => periodOf(this.anio(), this.mes(), this.today));
  protected readonly withAccounts = computed(() => this.cuentas() === '1');
  protected readonly loader = new Loader<BusinessLineMatrixResponse>();
  protected readonly answer = computed(() => this.loader.data);
  protected readonly lineControl = new FormControl<string | null>(null);
  protected readonly range = computed(() => {
    const a = this.answer();
    return a ? (this.translate.instant('reporting.common.dates', { from: formatDate(a.from), to: formatDate(a.to) }) as string) : '';
  });
  protected readonly csv = computed<CsvRequest>(() => {
    const period = this.period();
    return {
      path: 'business-line-matrix',
      query: { ...periodQuery(period), accounts: this.withAccounts() ? 'true' : 'false' },
      fileName: `rentabilidad-por-linea-${period.year}${period.month === null ? '' : '-' + String(period.month).padStart(2, '0')}`
    };
  });

  protected readonly shown = computed(() => {
    const a = this.answer();
    return a ? chosenColumns(a, this.linea()) : { columns: [], single: null };
  });
  protected readonly lineOptions = computed<SelectOption[]>(() =>
    (this.answer()?.columns ?? []).map((column) => ({
      value: columnKey(column),
      label: column.line ? `${column.line.code} ${column.line.name}` : this.t('reporting.matrix.unassigned')
    }))
  );
  protected readonly tiles = computed(() => {
    const a = this.answer();
    if (!a) return [];
    const f = tileFigures(a, this.shown().single);
    return [
      { key: 'netSales', label: this.t('reporting.figures.netSales'), value: moneyText(f.netSales) },
      { key: 'costOfSales', label: this.t('reporting.figures.costOfSales'), value: moneyText(f.costOfSales) },
      { key: 'operatingResult', label: this.t('reporting.figures.operatingResult'), value: moneyText(f.operatingResult) },
      { key: 'operatingMargin', label: this.t('reporting.figures.operatingMargin'), value: marginText(f.operatingMarginBp) }
    ];
  });
  protected readonly empty = computed(() => {
    const a = this.answer();
    return !!a && isEmpty(a);
  });
  protected readonly rows = MATRIX_ROWS;
  protected readonly accounts = computed<readonly MatrixAccount[]>(() => this.answer()?.accounts ?? []);
  /** The bars "Aporte al resultado operativo": every column's operating result, only while every line is shown. */
  protected readonly bars = computed(() => {
    const a = this.answer();
    const rows: BarChartRow[] = a && !this.shown().single ? contributions(a, this.t('reporting.matrix.unassigned')) : [];
    return {
      rows,
      name: this.translate.instant('reporting.matrix.barsName', { range: this.range() }) as string,
      headings: [this.t('reporting.matrix.line'), this.t('reporting.figures.operatingResult')]
    };
  });

  protected readonly money = formatMoney;
  protected readonly margin = marginText;

  constructor() {
    effect(() => {
      this.period();
      this.withAccounts();
      untracked(() => void this.reload());
    });
    effect(() => {
      // A line the answer does not have is "Todas las líneas".
      const linea = this.shown().single ? this.linea()! : null;
      this.lineControl.setValue(linea, { emitEvent: false });
    });
    this.lineControl.valueChanges.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((value) => {
      void this.router.navigate([], { queryParams: { linea: value }, queryParamsHandling: 'merge' });
    });
  }

  protected reload(): Promise<void> {
    const query = { ...periodQuery(this.period()), accounts: this.withAccounts() };
    return this.loader.run(() => firstValueFrom(this.api.getBusinessLineMatrix({ query })));
  }

  protected toggleAccounts(): void {
    void this.router.navigate([], { queryParams: { cuentas: this.withAccounts() ? null : '1' }, queryParamsHandling: 'merge' });
  }

  /** A column's header: "01 Transporte", or "Sin línea asignada". */
  protected columnLabel(line: { code: string; name: string } | null | undefined): string {
    return line ? `${line.code} ${line.name}` : this.t('reporting.matrix.unassigned');
  }

  /**
   * A column's header (REP-10): a long line name is cut so the header does not wrap onto five lines; `full` is the whole label,
   * shown in an ⓘ beside it (UX-1) when it was cut.
   */
  protected columnHead(line: { code: string; name: string } | null | undefined): { label: string; full: string; cut: boolean } {
    const full = this.columnLabel(line);
    if (!line || line.name.length <= HEADER_NAME_MAX) return { label: full, full, cut: false };
    return { label: `${line.code} ${line.name.slice(0, HEADER_NAME_MAX - 1).trimEnd()}…`, full, cut: true };
  }

  /** The cell of a row and a column; a percentage row writes "—" for null. */
  protected cell(figures: MatrixFigures, row: (typeof MATRIX_ROWS)[number]): string {
    const value = figures[row.key];
    return row.kind === 'percent' ? marginText(value) : formatMoney(value ?? 0);
  }

  protected figureOf(figures: MatrixFigures, key: keyof MatrixFigures): number {
    return figures[key] ?? 0;
  }

  /** The amounts of an account in the columns the screen shows (all, or the chosen line's) and its total. */
  protected accountAmounts(account: MatrixAccount): { amounts: number[]; total: number | null } {
    const a = this.answer();
    if (!a) return { amounts: [], total: null };
    const single = this.shown().single;
    if (!single) return { amounts: [...account.amounts], total: account.total };
    const index = a.columns.indexOf(single);
    return { amounts: [account.amounts[index]], total: null };
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
