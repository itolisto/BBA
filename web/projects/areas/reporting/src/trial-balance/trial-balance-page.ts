import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { FinApi, type TrialBalanceResponse } from '@bba/api';
import {
  BannerComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  type SelectOption,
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
import { monthsText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

const LEVELS = [1, 2, 3, 4, 5, 6];
const DEFAULT_LEVEL = 4;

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
  protected readonly level = computed(() => {
    const level = Number(this.nivel());
    return LEVELS.includes(level) ? level : DEFAULT_LEVEL;
  });
  protected readonly levelControl = new FormControl<string | null>(String(DEFAULT_LEVEL));
  protected readonly levels: SelectOption[] = LEVELS.map((level) => ({
    value: String(level),
    label: this.translate.instant('reporting.trialBalance.levelN', { level }) as string
  }));
  protected readonly rangeText = computed(() => monthsText(this.translate, this.range()));
  protected readonly csv = computed<CsvRequest>(() => ({
    path: 'trial-balance',
    query: { from: this.from(), to: this.to(), level: this.level() }
  }));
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
    const query = { from: this.from(), to: this.to(), level: this.level() };
    return this.loader.run(() => firstValueFrom(this.api.getTrialBalance({ query })));
  }
}
