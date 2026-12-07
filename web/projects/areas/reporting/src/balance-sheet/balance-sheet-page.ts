import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BalanceSheetResponse, StatementSection } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  ErrorStateComponent,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEFAULT_LEVEL, levelOf, levelOptions } from '../shared/levels';
import { Loader } from '../shared/loader';
import { type MonthRange, monthRange, yearMonth } from '../shared/months';
import { MonthsFilterComponent } from '../shared/months-filter';
import { asOfText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

const ASSETS = new Set(['CURRENT_ASSETS', 'NON_CURRENT_ASSETS']);

/**
 * The balance sheet (UC-FIN-005) at the end of a month: assets on one side, liabilities and equity on the other, with the result of
 * the year to date and of the years before as equity lines (BR-FIN-007), and a warning when the two sides differ. Preliminary. The
 * detail rows are the accounts of the chosen level. The month and the level are in the URL (`?anio=2026&mes=11&nivel=4`).
 */
@Component({
  selector: 'bba-balance-sheet-page',
  imports: [
    ReportHeaderComponent,
    MonthsFilterComponent,
    SelectComponent,
    TableComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './balance-sheet-page.html',
  styleUrl: './balance-sheet-page.scss'
})
export class BalanceSheetPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly nivel = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly range = computed<MonthRange>(() => monthRange(this.anio(), undefined, this.mes(), todayInGuatemala()), {
    equal: (one, other) => one.year === other.year && one.to === other.to
  });
  protected readonly asOf = computed(() => yearMonth(this.range().year, this.range().to));
  protected readonly level = computed(() => levelOf(this.nivel()));
  protected readonly levelControl = new FormControl<string | null>(String(DEFAULT_LEVEL));
  protected readonly levels = levelOptions(this.translate);
  protected readonly loader = new Loader<BalanceSheetResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly assets = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => ASSETS.has(group.key)));
  protected readonly others = computed<StatementSection[]>(() => (this.report()?.groups ?? []).filter((group) => !ASSETS.has(group.key)));
  protected readonly rangeText = computed(() => asOfText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'balance-sheet', query: { asOf: this.asOf(), level: this.level() } }));
  protected formatMoney = formatMoney;

  constructor() {
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
    effect(() => this.levelControl.setValue(String(this.level()), { emitEvent: false }));
  }

  ngOnInit(): void {
    this.levelControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const nivel = Number(value) === DEFAULT_LEVEL ? null : value;
      void this.router.navigate([], { queryParams: { nivel }, queryParamsHandling: 'merge' });
    });
  }

  protected reload(): Promise<void> {
    const query = { asOf: this.asOf(), level: this.level() };
    return this.loader.run(() => firstValueFrom(this.api.getBalanceSheet({ query })));
  }

  protected setRange(range: MonthRange): void {
    void this.router.navigate([], { queryParams: { anio: range.year, mes: range.to }, queryParamsHandling: 'merge' });
  }
}
