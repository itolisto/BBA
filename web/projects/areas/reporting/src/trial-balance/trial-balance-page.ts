import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { TrialBalanceResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { Loader } from '../shared/loader';
import { MonthsFilterComponent } from '../shared/months-filter';
import { MonthsPage } from '../shared/months-page';
import { lastOfMonth } from '../shared/months';
import { monthsText } from '../shared/range-text';
import { DEFAULT_LEVEL, levelOf, levelOptions } from '../shared/levels';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

/**
 * The trial balance (UC-FIN-001): for a range of months of one year, every account's opening balance, movements and closing balance
 * at the chosen level, the totals, and a warning when the books do not balance. The range and the level are in the URL
 * (`?anio=2026&de=1&a=11&nivel=4`).
 */
@Component({
  selector: 'bba-trial-balance-page',
  imports: [
    ReportHeaderComponent,
    MonthsFilterComponent,
    SelectComponent,
    TableComponent,
    BannerComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './trial-balance-page.html',
  styleUrl: './trial-balance-page.scss'
})
export class TrialBalancePage extends MonthsPage implements OnInit {
  readonly nivel = input<string | undefined>();

  private readonly api = inject(FinApi);
  private readonly destroy = inject(DestroyRef);

  protected readonly loader = new Loader<TrialBalanceResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly level = computed(() => levelOf(this.nivel()));
  protected readonly levelControl = new FormControl<string | null>(String(DEFAULT_LEVEL));
  protected readonly levels = levelOptions(this.translate);
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  /** The API takes dates since slice 18a (BR-FIN-003): the first day of the first month to the last day of the last one. */
  private readonly query = computed(() => ({
    from: `${this.from()}-01`,
    to: lastOfMonth(`${this.to()}-01`),
    level: this.level()
  }));
  protected readonly csv = computed<CsvRequest>(() => ({ path: 'trial-balance', query: this.query() }));
  protected readonly unbalanced = computed(() => {
    const checks = this.report()?.balanced;
    return !!checks && !(checks.opening && checks.period && checks.closing);
  });
  protected readonly hasPriorYears = computed(() => {
    const prior = this.report()?.priorYearsResult;
    return !!prior && (prior.openingDebit !== 0 || prior.openingCredit !== 0);
  });
  protected formatMoney = formatMoney;
  protected amount = amountOrDash;

  constructor() {
    super();
    effect(() => {
      this.csv();
      untracked(() => void this.reload());
    });
    effect(() => this.levelControl.setValue(String(this.level()), { emitEvent: false }));
  }

  ngOnInit(): void {
    this.levelControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ nivel: Number(value) === DEFAULT_LEVEL ? null : value }));
  }

  protected reload(): Promise<void> {
    const query = this.query();
    return this.loader.run(() => firstValueFrom(this.api.getTrialBalance({ query })));
  }
}
