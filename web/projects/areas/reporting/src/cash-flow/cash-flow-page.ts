import { OriginNav } from '@bba/core';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { CashFlowResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  drawerSize,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { type FlowRow, buildRows, unbalancedMonths, unclassifiedAmount } from './cash-flow-rows';
import { CashFlowLinesPanel, type CashFlowLinesData } from './cash-flow-lines-panel';

/**
 * "Estado de flujo de efectivo" (UC-FIN-011): the direct method over a range of months of one fiscal year, a column per month and
 * one for the range. The opening cash, each activity with the rubros that had cash, the cash with no rubro and the cash of opening
 * entries apart (BR-FIN-013, BR-FIN-014), the net change and the closing cash, with the check that it agrees with "Caja y bancos".
 * A figure opens the entries behind it in a side panel (UC-FIN-012). Preliminary until the accountant reviews the map (a-67). The
 * range and the gross view (`?detalle=1`) are in the URL.
 */
@Component({
  selector: 'bba-cash-flow-page',
  imports: [
    RouterLink,
    ReportHeaderComponent,
    MonthsFilterComponent,
    SwitchComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BannerComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'print-landscape' },
  templateUrl: './cash-flow-page.html',
  styleUrl: './cash-flow-page.scss'
})
export class CashFlowPage extends MonthsPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly detalle = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly dialog = inject(MatDialog);
  private readonly destroy = inject(DestroyRef);

  protected readonly loader = new Loader<CashFlowResponse>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly gross = new FormControl(false, { nonNullable: true });
  protected readonly rows = computed(() => {
    const report = this.report();
    return report ? buildRows(report, this.detalle() === '1') : [];
  });
  protected readonly months = computed(() => this.report()?.months.map((month) => month.month) ?? []);
  protected readonly manyMonths = computed(() => this.months().length > 1);
  protected readonly unbalanced = computed(() => {
    const report = this.report();
    return report ? unbalancedMonths(report) : [];
  });
  protected readonly unclassified = computed(() => {
    const report = this.report();
    return report ? unclassifiedAmount(report) : 0;
  });
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({
    path: 'cash-flow',
    query: { year: this.range().year, fromMonth: this.range().from, toMonth: this.range().to },
    fileName: 'cash-flow'
  }));
  protected formatMoney = formatMoney;

  constructor() {
    super();
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
    effect(() => this.gross.setValue(this.detalle() === '1', { emitEvent: false }));
  }

  ngOnInit(): void {
    this.gross.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((on) => this.navigate({ detalle: on ? 1 : null }));
  }

  protected reload(): Promise<void> {
    const range = this.range();
    return this.loader.run(() =>
      firstValueFrom(this.api.getCashFlow({ query: { year: range.year, fromMonth: range.from, toMonth: range.to } }))
    );
  }

  /** "marzo, abril": the months the check names. */
  protected monthList(months: readonly number[]): string {
    return months.map((month) => this.translate.instant(`reporting.month.${month}`) as string).join(', ');
  }

  /** The label of a row the screen names itself, or the rubro's. */
  protected labelKey(row: FlowRow): string | null {
    switch (row.kind) {
      case 'opening':
        return 'reporting.cashFlow.opening';
      case 'activity':
        return `reporting.cashFlow.activity.${row.activity}`;
      case 'unclassified':
        return 'reporting.cashFlow.unclassified';
      case 'openingEntries':
        return 'reporting.cashFlow.openingEntries';
      case 'netChange':
        return 'reporting.cashFlow.netChange';
      case 'closing':
        return 'reporting.cashFlow.closing';
      case 'direction':
        return row.direction === 'IN' ? 'reporting.cashFlow.inflows' : 'reporting.cashFlow.outflows';
      default:
        return null;
    }
  }

  /** The name of the figure a click on [row] opens, for the panel's title. */
  private titleOf(row: FlowRow): string {
    const key = this.labelKey(row);
    const own = row.kind === 'rubro' ? row.label : key ? (this.translate.instant(key) as string) : '';
    if (row.kind !== 'direction') return own ?? '';
    const parent = this.rows().find((candidate) => candidate.key === row.key.slice(0, row.key.lastIndexOf(':')));
    return `${parent ? this.titleOf(parent) : ''} · ${own}`;
  }

  protected canOpen(row: FlowRow, index: number): boolean {
    return !!row.bucket && row.cells[index] !== 0;
  }

  /** UC-FIN-012: the entries of one month behind a figure. */
  protected open(row: FlowRow, index: number): void {
    const month = this.months()[index];
    if (!row.bucket || month === undefined) return;
    const data: CashFlowLinesData = {
      year: this.range().year,
      month,
      bucket: row.bucket,
      rubroId: row.rubroId,
      direction: row.direction,
      title: this.titleOf(row)
    };
    this.dialog.open(CashFlowLinesPanel, { ...drawerSize(), data, autoFocus: 'dialog' });
  }
}
