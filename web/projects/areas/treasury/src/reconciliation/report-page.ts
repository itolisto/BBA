import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { BankReconciliationReport, ReconciliationGroup } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { type ApiError, FileDownload, OriginNav, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PrintHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Period, comparePeriods, idFilterOf, importablePeriods } from '../reconciliation-rules';
import { loadAllBankAccounts, periodText } from './shared';

type Load =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'missing' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; report: BankReconciliationReport };

/** The groups in the order of the reconciliation, each with the sign it takes from the bank's balance to the books'. */
const GROUP_SIGN: Readonly<Record<ReconciliationGroup['code'], '+' | '−'>> = {
  DEPOSITOS_EN_TRANSITO: '+',
  CHEQUES_EN_CIRCULACION: '−',
  CREDITOS_BANCO_NO_REGISTRADOS: '−',
  DEBITOS_BANCO_NO_REGISTRADOS: '+'
};

/**
 * "Estado de conciliación bancaria" (UC-TRE-014): for a bank account and a month (in the URL, `?cuenta=&anio=&mes=`), the bank's
 * final balance, plus the deposits in transit, less the cheques and payments not yet cleared, less the bank's credits the books
 * lack, plus the bank's debits the books lack, equals the book balance at the month end; each group with its items. A closed month
 * shows its frozen close; an open one its live figures as a draft ("Borrador"). "Imprimir" prints this layout (patterns.md, "Print")
 * and "Descargar CSV" asks the API for the file (`report.export`). The layout follows the groups until the accountant answers a-35.
 */
@Component({
  selector: 'bba-reconciliation-report-page',
  imports: [
    RouterLink,
    MatIcon,
    PrintHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <a class="link back no-print" data-testid="page-back" [routerLink]="backTree">
      <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: back.label } }}
    </a>
    <bba-print-header
      [title]="'treasury.report.title' | translate"
      [subtitle]="subtitle()"
      [cut]="subtitle() ?? ''"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'treasury.report.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
    </bba-print-header>
    <p class="text-secondary lead no-print" data-testid="report-lead">{{ 'treasury.report.lead' | translate }}</p>

    <bba-filters-bar class="no-print" [active]="false">
      <bba-select
        class="account"
        data-testid="report-account"
        [label]="'treasury.statement.bankAccount' | translate"
        [control]="account"
        [options]="accountOptions()"
      />
      <bba-select
        class="narrow"
        data-testid="report-period"
        [label]="'treasury.statement.month' | translate"
        [control]="period"
        [options]="periodOptions"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('idle') {
        <bba-empty-state icon="rule" [title]="'treasury.report.pick' | translate" />
      }
      @case ('loading') {
        <bba-spinner [label]="'treasury.report.loading' | translate" />
      }
      @case ('missing') {
        <bba-empty-state icon="rule" [title]="'treasury.report.missing' | translate" [body]="'treasury.report.missingBody' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (report(); as r) {
          <div class="report" data-testid="reconciliation-report">
            <div class="state">
              @if (r.final) {
                <bba-status-tag tone="success" [label]="'treasury.statementStatus.CERRADO' | translate" />
                <span class="text-secondary">{{
                  'treasury.report.closedBy' | translate: { when: instant(r.closedAt), who: r.closedByName ?? '—' }
                }}</span>
              } @else {
                <bba-status-tag tone="warning" data-testid="report-draft" [label]="'treasury.report.draft' | translate" />
                <span class="text-secondary">{{ 'treasury.report.draftNote' | translate }}</span>
              }
              <a class="link no-print" [routerLink]="['/tesoreria/conciliacion', r.statementId]" [state]="origin.from()">{{
                'treasury.report.openStatement' | translate
              }}</a>
            </div>

            <table class="summary" data-testid="report-summary">
              <caption class="sr-only">
                {{
                  'treasury.report.summary' | translate
                }}
              </caption>
              <tbody>
                <tr class="strong">
                  <th scope="row">{{ 'treasury.report.bankBalance' | translate }}</th>
                  <td class="num" data-testid="report-bank-balance">{{ money(r.closingBalance) }}</td>
                </tr>
                @for (group of r.groups; track group.code) {
                  <tr>
                    <th scope="row">{{ sign(group) }} {{ 'treasury.reportGroup.' + group.code | translate }}</th>
                    <td class="num" [attr.data-group]="group.code">{{ money(group.total) }}</td>
                  </tr>
                }
                <tr class="strong total">
                  <th scope="row">= {{ 'treasury.report.bookBalance' | translate }}</th>
                  <td class="num" data-testid="report-book-balance">{{ money(r.bookBalance) }}</td>
                </tr>
                @if (r.difference !== null && r.difference !== undefined && r.difference !== 0) {
                  <tr>
                    <th scope="row">{{ 'treasury.report.difference' | translate }}</th>
                    <td class="num">{{ money(r.difference) }}</td>
                  </tr>
                }
              </tbody>
            </table>

            @for (group of r.groups; track group.code) {
              <section class="group" [attr.data-testid]="'group-' + group.code">
                <h2 class="heading">{{ sign(group) }} {{ 'treasury.reportGroup.' + group.code | translate }}</h2>
                @if (group.items.length === 0) {
                  <p class="text-secondary note">{{ 'treasury.report.none' | translate }}</p>
                } @else {
                  <bba-table [label]="'treasury.reportGroup.' + group.code | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'treasury.statement.date' | translate }}</th>
                        <th scope="col">{{ 'treasury.report.number' | translate }}</th>
                        <th scope="col" class="hide-xs">{{ 'treasury.statement.reference' | translate }}</th>
                        <th scope="col">{{ 'treasury.statement.description' | translate }}</th>
                        <th scope="col" class="num">{{ 'treasury.statement.amount' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (item of group.items; track $index) {
                        <tr>
                          <td class="cell-nowrap">{{ date(item.date) }}</td>
                          <td class="mono cell-nowrap">{{ item.number ?? ('treasury.report.bankLine' | translate) }}</td>
                          <td class="mono hide-xs">{{ item.reference ?? '' }}</td>
                          <td>{{ item.description ?? '' }}</td>
                          <td class="num cell-nowrap">{{ money(item.amount) }}</td>
                        </tr>
                      }
                    </tbody>
                    <tfoot>
                      <tr class="totals">
                        <th scope="row" colspan="4">{{ 'treasury.report.groupTotal' | translate }}</th>
                        <td class="num cell-nowrap">{{ money(group.total) }}</td>
                      </tr>
                    </tfoot>
                  </bba-table>
                }
              </section>
            }
            <!-- UC-TRE-011 A5, UC-TRE-014 (the user's decision of 2026-11-27): the matches of book items alone, listed apart, signed. -->
            <section class="group" data-testid="group-offset">
              <h2 class="heading">{{ 'treasury.report.offset' | translate }}</h2>
              <p class="text-secondary text-caption note">{{ 'treasury.report.offsetNote' | translate }}</p>
              @if (r.offsetMatches.length === 0) {
                <p class="text-secondary note">{{ 'treasury.report.none' | translate }}</p>
              } @else {
                <bba-table [label]="'treasury.report.offset' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'treasury.statement.date' | translate }}</th>
                      <th scope="col">{{ 'treasury.report.number' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'treasury.statement.reference' | translate }}</th>
                      <th scope="col">{{ 'treasury.statement.description' | translate }}</th>
                      <th scope="col" class="num">{{ 'treasury.statement.amount' | translate }}</th>
                    </tr>
                  </thead>
                  @for (match of r.offsetMatches; track match.matchId; let i = $index) {
                    <tbody [attr.data-offset-match]="match.matchId">
                      <tr class="match-head">
                        <th scope="rowgroup" colspan="5">
                          {{ 'treasury.report.offsetMatch' | translate: { n: i + 1 } }}
                        </th>
                      </tr>
                      @for (item of match.items; track item.entryId + ':' + item.lineNo) {
                        <tr>
                          <td class="cell-nowrap">{{ date(item.date) }}</td>
                          <td class="mono cell-nowrap">{{ item.number }}</td>
                          <td class="mono hide-xs">{{ item.reference ?? '' }}</td>
                          <td>{{ item.description ?? '' }}</td>
                          <td class="num cell-nowrap">{{ money(item.amount) }}</td>
                        </tr>
                      }
                    </tbody>
                  }
                </bba-table>
              }
            </section>
            <p class="text-secondary text-caption note">{{ 'treasury.report.formatNote' | translate }}</p>
          </div>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .account {
      flex: 1 1 16rem;
    }
    .narrow {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .report {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .state {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-3);
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      align-self: flex-start;
      font-size: var(--font-size-small);
    }
    .back mat-icon {
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    .lead {
      margin: 0;
    }
    .summary {
      width: 100%;
      max-width: 40rem;
      border-collapse: collapse;
    }
    .summary th,
    .summary td {
      padding: var(--space-2) var(--space-3);
      border-bottom: 1px solid var(--border);
      text-align: left;
      font-weight: var(--font-weight-regular);
    }
    .summary .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
      white-space: nowrap;
    }
    .summary .strong th,
    .summary .strong td {
      font-weight: var(--font-weight-semibold);
    }
    .summary .total th,
    .summary .total td {
      border-bottom: 2px solid var(--text-primary);
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      break-inside: avoid;
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .match-head th {
      text-align: left;
      font-weight: var(--font-weight-semibold);
      color: var(--text-secondary);
    }
  `
})
export class ReconciliationReportPage implements OnInit {
  readonly cuenta = input<string | undefined>();
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the reconciliation list on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/tesoreria/conciliacion',
    label: this.translate.instant('treasury.statements.title') as string
  });
  protected readonly backTree = this.router.parseUrl(this.back.url);

  private readonly today = todayInGuatemala();
  private readonly periods = importablePeriods(this.today);
  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly downloading = signal(false);
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly period = new FormControl<string | null>(null);
  protected readonly periodOptions: SelectOption[] = this.periods.map((p) => ({
    value: this.periodValue(p),
    label: periodText(this.translate, p)
  }));
  private generation = 0;

  protected readonly accountFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly periodFilter = computed<Period | null>(() => {
    const period = { year: Number(this.anio()), month: Number(this.mes()) };
    return this.periods.some((p) => comparePeriods(p, period) === 0) ? period : null;
  });
  protected readonly report = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.report : null;
  });
  protected readonly subtitle = computed(() => {
    const r = this.report();
    return r ? `${r.bankAccount.name} · ${r.bankAccount.bankName} · ${periodText(this.translate, r)}` : null;
  });

  constructor() {
    effect(() => {
      this.accountFilter();
      this.periodFilter();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    const period = this.periodFilter() ?? this.periods[0];
    this.period.setValue(this.periodValue(period), { emitEvent: false });
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value }));
    this.period.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) =>
        this.navigate(value ? { anio: value.slice(0, 4), mes: String(Number(value.slice(5, 7))) } : { anio: null, mes: null })
      );
    if (!this.periodFilter()) this.navigate({ anio: String(period.year), mes: String(period.month) });
    void this.loadAccounts();
  }

  protected periodValue(period: Period): string {
    return `${period.year}-${String(period.month).padStart(2, '0')}`;
  }

  protected sign(group: ReconciliationGroup): string {
    return GROUP_SIGN[group.code] ?? '';
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private async loadAccounts(): Promise<void> {
    try {
      const accounts = await loadAllBankAccounts(this.api);
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` })));
      // Opened on its own (no account in the link) the report starts on the first account instead of asking for one.
      const first = accounts[0];
      if (!this.accountFilter() && first) this.navigate({ cuenta: first.id });
    } catch {
      this.accountOptions.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const account = this.accountFilter();
    const period = this.periodFilter();
    const generation = ++this.generation;
    if (!account || !period) {
      this.load.set({ state: 'idle' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const report = await firstValueFrom(
        this.api.getBankReconciliationReport({ query: { bankAccountId: account, year: period.year, month: period.month } })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', report });
    } catch (error) {
      if (generation !== this.generation) return;
      const failure = toApiError(error);
      // E3: no statement of that month for the account is a state of the screen, not a failure.
      this.load.set(failure.code === 'RESOURCE_NOT_FOUND' ? { state: 'missing' } : { state: 'error', error: failure });
    }
  }

  /** A1: the same request as text/csv; the API names the file and writes `report.export`. */
  protected async download(): Promise<void> {
    const r = this.report();
    if (this.downloading() || !r) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/reports/bank-reconciliation',
        { bankAccountId: r.bankAccount.id, year: r.year, month: r.month },
        'text/csv',
        `conciliacion-${r.year}-${String(r.month).padStart(2, '0')}.csv`
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
