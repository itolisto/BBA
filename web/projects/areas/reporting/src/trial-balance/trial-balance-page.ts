import { OriginNav } from '@bba/core';
import { RouterLink } from '@angular/router';
import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { TrialBalanceResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatMoney,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { DateRangePage } from '../shared/date-range-page';
import { type DimensionParams, DimensionFilterComponent, dimensionQuery } from '../shared/dimension-filter';
import { DEFAULT_LEVEL, levelOf, levelOptions } from '../shared/levels';
import { Loader } from '../shared/loader';
import { type DateRange, QUICK_CHOICES, type QuickChoice, firstOfYear, monthLinkDates, quickChoiceOf, quickDates } from '../shared/months';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

/** The quick choice's value when the range is none of them. */
const CUSTOM = 'custom';

/**
 * The trial balance (UC-FIN-001): for any dates of one fiscal year (BR-FIN-003), every account's opening balance, movements and
 * closing balance at the chosen level, the totals, and a warning when the books do not balance. The range and the level are in the
 * URL (`?desde=2026-01-01&hasta=2026-11-19&nivel=4`, and `&detalle=todas` for every account, V338); a link in the month form of before slice 18a (`?anio=2026&de=3&a=4`) reads as
 * the days of those months. Quick choices: this month, the year to date, or a month of the range's year. The four dimension filters
 * (BR-FIN-016) are in the URL too (`?region=&sucursal=&centro=&linea=`): the answer then says it is `filtered` and, with only the lines
 * that carry the value, the books are not expected to balance, so the warning gives way to a notice.
 */
@Component({
  selector: 'bba-trial-balance-page',
  imports: [
    RouterLink,
    InfoTipComponent,
    ReportHeaderComponent,
    DateInputComponent,
    SelectComponent,
    DimensionFilterComponent,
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
export class TrialBalancePage extends DateRangePage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly nivel = input<string | undefined>();
  /** "Detalle" (`?detalle=todas`): every account, idle ones with zeros (BR-FIN-003); absent for "Con saldo o movimiento". */
  readonly detalle = input<string | undefined>();
  /** The month form of the links made before slice 18a. */
  readonly anio = input<string | undefined>();
  readonly de = input<string | undefined>();
  readonly a = input<string | undefined>();
  /** The dimension filters of BR-FIN-016. */
  readonly region = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(FinApi);

  protected readonly oneYear = true;
  protected readonly loader = new Loader<TrialBalanceResponse>();
  protected readonly report = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly level = computed(() => levelOf(this.nivel()));
  protected readonly levelControl = new FormControl<string | null>(String(DEFAULT_LEVEL));
  protected readonly levels = levelOptions(this.translate);
  protected readonly allAccounts = computed(() => this.detalle() === 'todas');
  protected readonly detailControl = new FormControl<string | null>('activity');
  protected readonly details = computed<SelectOption[]>(() => [
    { value: 'activity', label: this.translate.instant('reporting.trialBalance.detail.activity') as string },
    { value: 'all', label: this.translate.instant('reporting.trialBalance.detail.all') as string }
  ]);
  protected readonly quickControl = new FormControl<string | null>(null);
  protected readonly quickChoices = computed<SelectOption[]>(() => {
    const year = this.from().slice(0, 4);
    const label = (choice: QuickChoice): string =>
      choice.startsWith('m')
        ? `${this.translate.instant(`reporting.month.${choice.slice(1)}`) as string} ${year}`
        : (this.translate.instant(`reporting.trialBalance.quick.${choice}`) as string);
    return [
      ...QUICK_CHOICES.map((choice) => ({ value: choice, label: label(choice) })),
      { value: CUSTOM, label: this.translate.instant('reporting.trialBalance.quick.custom') as string }
    ];
  });
  protected readonly dimensions = computed<DimensionParams>(() => ({
    region: this.region() ?? null,
    sucursal: this.sucursal() ?? null,
    centro: this.centro() ?? null,
    linea: this.linea() ?? null
  }));
  private readonly query = computed(() => ({
    from: this.from(),
    to: this.to(),
    level: this.level(),
    ...(this.allAccounts() ? { accounts: 'ALL' as const } : {}),
    ...dimensionQuery(this.dimensions())
  }));
  protected readonly csv = computed<CsvRequest | null>(() => (this.problem() ? null : { path: 'trial-balance', query: this.query() }));
  protected readonly unbalanced = computed(() => {
    const report = this.report();
    const checks = report?.balanced;
    return !report?.filtered && !!checks && !(checks.opening && checks.period && checks.closing);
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
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => this.levelControl.setValue(String(this.level()), { emitEvent: false }));
    effect(() => this.detailControl.setValue(this.allAccounts() ? 'all' : 'activity', { emitEvent: false }));
    effect(() =>
      this.quickControl.setValue(quickChoiceOf({ from: this.from(), to: this.to() }, this.today) ?? CUSTOM, { emitEvent: false })
    );
  }

  override ngOnInit(): void {
    super.ngOnInit();
    this.levelControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ nivel: Number(value) === DEFAULT_LEVEL ? null : value }));
    this.detailControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ detalle: value === 'all' ? 'todas' : null }));
    this.quickControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (!value || value === CUSTOM) return;
      const dates = quickDates(value as QuickChoice, this.today, Number(this.from().slice(0, 4)));
      this.navigate({ desde: dates.from, hasta: dates.to, anio: null, de: null, a: null });
    });
  }

  protected setDimensions(params: DimensionParams): void {
    this.navigate({ ...params });
  }

  /** January 1 of this year, or the first day of an old month link. */
  protected defaultFrom(): string {
    return this.monthLink()?.from ?? firstOfYear(this.today);
  }

  /** Today, or the last day of an old month link. */
  protected defaultTo(): string {
    return this.monthLink()?.to ?? this.today;
  }

  private monthLink(): DateRange | null {
    return monthLinkDates(this.anio(), this.de(), this.a(), this.today);
  }

  protected async reload(): Promise<void> {
    if (this.problem()) return this.loader.idle();
    const query = this.query();
    await this.loader.run(() => firstValueFrom(this.api.getTrialBalance({ query })));
  }
}
