import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import type { OperatorReportResponse, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type KeyValueItem,
  KeyValueComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import type { DimensionOptions } from '@bba/widgets';
import { NO_DIMENSIONS } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { employeesText } from '../changes/changes-rules';
import { DimensionReadout } from './dimension-readout';
import {
  CARD_TONE,
  REPORT_TONE,
  canOperate,
  cardState,
  hasCards,
  hasReport,
  needsReport,
  reportBlockedByCards,
  reportState
} from './operator-rules';

type Detail =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: OperatorReportResponse };

/**
 * "Reporte del operador" (UC-PRL-092, UC-PRL-093, BR-PRL-062; RUN-5): the report the preparer reads before the run goes to the
 * accountant, and the accountant, Gerencia and the auditor read after. The preparer generates it from the draft's current figures (a new
 * revision `-OPn` when the figures moved); what is read is rebuilt from the run itself, so it shows what the run says now, tagged
 * "Vigente" while that is still what the report's stamp covers and "Desactualizado" when it is not. It holds the run's totals, each
 * employee with the state of their card, who the run leaves out, the annex's fingerprint and the four-dimension readout (a readout that
 * refuses nothing). "Imprimir reporte" prints this section alone (the run page marks the rest `no-print`). The submission's check of the
 * report is not here.
 */
@Component({
  selector: 'bba-operator-report-panel',
  imports: [
    BannerComponent,
    ButtonComponent,
    DimensionReadout,
    ErrorStateComponent,
    KeyValueComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown()) {
      <section class="report" data-testid="operator-report-panel">
        <header class="head">
          <h2 class="heading">{{ 'payroll.operator.report.title' | translate }}</h2>
          <div class="no-print buttons">
            @if (editing() && needs()) {
              <bba-button
                variant="filled"
                icon="description"
                data-testid="generate-report"
                [loading]="busy()"
                [disabled]="blocked()"
                [label]="(report() ? 'payroll.operator.report.regenerate' : 'payroll.operator.report.generate') | translate"
                (clicked)="generate()"
              />
            }
            @if (report()) {
              <bba-button
                variant="outlined"
                [icon]="open() ? 'expand_less' : 'expand_more'"
                data-testid="toggle-report"
                [label]="(open() ? 'payroll.operator.report.hideDetail' : 'payroll.operator.report.showDetail') | translate"
                (clicked)="open.set(!open())"
              />
              <bba-button
                variant="outlined"
                icon="print"
                data-testid="print-report"
                [label]="'payroll.operator.report.print' | translate"
                (clicked)="print()"
              />
            }
          </div>
        </header>

        @if (editing() && needs() && blocked()) {
          <p class="text-secondary no-print" data-testid="report-blocked">{{ 'payroll.operator.report.blocked' | translate }}</p>
        }

        @if (report(); as r) {
          <p class="print-only company">{{ session.me()?.tenant?.name }}</p>
          <div class="summary">
            <span class="mono number" data-testid="report-number">{{ r.number }}</span>
            <bba-status-tag
              data-testid="report-state"
              [attr.data-state]="state()"
              [tone]="tone()"
              [label]="'payroll.operator.report.states.' + state() | translate"
            />
          </div>
          <p class="text-secondary" data-testid="report-generated">
            {{ 'payroll.operator.report.generatedBy' | translate: { name: r.generatedByName ?? '—', at: instant(r.generatedAt) } }}
          </p>
          <p class="text-secondary" data-testid="report-checked">
            @if (r.checkedAt) {
              {{ 'payroll.operator.report.checkedBy' | translate: { name: r.checkedByName ?? '—', at: instant(r.checkedAt) } }}
            } @else {
              {{ 'payroll.operator.report.unchecked' | translate }}
            }
          </p>
          @if (state() === 'STALE') {
            <bba-banner class="no-print" tone="warning" data-testid="report-stale">{{
              'payroll.operator.report.staleNote' | translate
            }}</bba-banner>
          }

          @switch (open() ? detail().state : 'idle') {
            @case ('loading') {
              <bba-spinner class="no-print" [label]="'payroll.operator.report.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state class="no-print" [error]="$any(detail()).error" (retry)="reload()" />
            }
            @case ('ready') {
              @let d = $any(detail()).report;
              <bba-key-value data-testid="report-totals" [items]="totals(d)" />

              <h3 class="sub">{{ 'payroll.operator.report.employees' | translate }}</h3>
              <bba-table data-testid="report-employees" [label]="'payroll.operator.report.employees' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.gross' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.deductions' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                    @if (withCards()) {
                      <th scope="col">{{ 'payroll.operator.report.card' | translate }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (employee of d.employees; track employee.employeeId) {
                    <tr data-testid="report-employee" [attr.data-code]="employee.code">
                      <th scope="row">
                        <span class="mono">{{ employee.code }}</span>
                        <span class="text-secondary name">{{ employee.name ?? '—' }}</span>
                      </th>
                      <td class="num">{{ money(employee.gross) }}</td>
                      <td class="num">{{ money(employee.deductions) }}</td>
                      <td class="num">{{ money(employee.net) }}</td>
                      @if (withCards()) {
                        <td class="cell-nowrap">
                          <bba-status-tag
                            data-testid="report-card"
                            [attr.data-state]="cardOf(employee)"
                            [tone]="cardTone(employee)"
                            [label]="'payroll.operator.cards.states.' + cardOf(employee) | translate"
                          />
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </bba-table>

              <h3 class="sub">{{ 'payroll.operator.report.excluded' | translate }}</h3>
              @if (d.excluded.length === 0) {
                <p class="text-secondary" data-testid="report-no-excluded">{{ 'payroll.operator.report.noExcluded' | translate }}</p>
              } @else {
                <p class="text-secondary">{{ 'payroll.operator.report.excludedSource.' + d.excludedSource | translate }}</p>
                <bba-table data-testid="report-excluded" [label]="'payroll.operator.report.excluded' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                      <th scope="col">{{ 'payroll.operator.report.reason' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (person of d.excluded; track person.employeeId) {
                      <tr data-testid="report-excluded-row" [attr.data-code]="person.code" [attr.data-reason]="person.reason">
                        <th scope="row">
                          <span class="mono">{{ person.code }}</span>
                          <span class="text-secondary name">{{ person.name ?? '—' }}</span>
                        </th>
                        <td>{{ 'payroll.annex.out.' + person.reason | translate }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }

              @if (d.annexFingerprint) {
                <p class="text-secondary mono small" data-testid="report-fingerprint" [attr.title]="d.annexFingerprint">
                  {{ 'payroll.annex.fingerprint' | translate }} {{ d.annexFingerprint.slice(0, 16) }}
                </p>
              }

              <bba-dimension-readout [rows]="d.dimensionBalance" [options]="dimensions()" />
            }
          }
        } @else {
          <p class="text-secondary" data-testid="report-none">{{ 'payroll.operator.report.none' | translate }}</p>
        }
      </section>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .report {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .buttons {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .sub {
      margin: var(--space-2) 0 0;
      font-size: var(--font-size-body);
    }
    p {
      margin: 0;
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .number {
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .small {
      font-size: var(--font-size-small);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
  `
})
export class OperatorReportPanel {
  readonly run = input.required<PayrollRunResponse>();
  /** The names of the dimension values the readout shows. */
  readonly dimensions = input<DimensionOptions>(NO_DIMENSIONS);
  /** The page's read of the run, after a generation, made or refused: the button waits for it. */
  readonly reloadRun = input.required<() => Promise<unknown>>();
  /** "Imprimir reporte": the page marks the rest of its content `no-print`, prints and puts it back. */
  readonly printRequested = output<void>();

  private readonly api = inject(PrlApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  /** The report's detail (totals, employees, the people left out, the readout) is closed until asked for: the run page already shows those figures (PAY-04). */
  protected readonly open = signal(false);
  protected readonly busy = signal(false);
  protected readonly detail = signal<Detail>({ state: 'idle' });
  protected readonly shown = computed(() => hasReport(this.run()));
  protected readonly report = computed(() => this.run().operatorReport ?? null);
  protected readonly editing = computed(() => canOperate(this.run(), this.session.can('payroll.prepare')));
  protected readonly needs = computed(() => needsReport(this.report()));
  protected readonly blocked = computed(() => reportBlockedByCards(this.run()));
  protected readonly withCards = computed(() => hasCards(this.run()));
  protected readonly state = computed(() => {
    const report = this.report();
    return report ? reportState(report) : 'STALE';
  });
  protected readonly tone = computed(() => REPORT_TONE[this.state()]);
  /** What moves the report's reading: the run's version, the report it names and whether it is current. */
  private readonly watched = computed(() => `${this.run().version}:${this.report()?.id}:${this.report()?.current}`);

  constructor() {
    // Read the report again whenever the run moves or the report it names changes (a recomputation, a new revision, a submission).
    effect(() => {
      this.watched();
      const id = this.report()?.id ?? null;
      untracked(() => {
        if (id) void this.load(id);
        else this.detail.set({ state: 'idle' });
      });
    });
  }

  /** The printed report holds its detail: it opens before the page prints. */
  protected print(): void {
    this.open.set(true);
    this.printRequested.emit();
  }

  protected reload(): void {
    const id = this.report()?.id;
    if (id) void this.load(id);
  }

  private async load(id: string): Promise<void> {
    if (this.detail().state !== 'ready') this.detail.set({ state: 'loading' });
    try {
      this.detail.set({ state: 'ready', report: await firstValueFrom(this.api.getPayrollOperatorReport({ path: { id } })) });
    } catch (error) {
      this.detail.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-092: the report of the draft's figures; the same ones again return the existing report, a changed figure the next revision. */
  protected async generate(): Promise<void> {
    if (this.busy()) return;
    const run = this.run();
    this.busy.set(true);
    try {
      const made = await firstValueFrom(
        this.api.generatePayrollOperatorReport({
          path: { id: run.id },
          header: { 'If-Match': `"${run.version}"`, 'Idempotency-Key': this.key.current() }
        })
      );
      this.key.renew();
      this.toast.success(this.translate.instant('payroll.operator.report.generated', { number: made.number }));
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), { ...failure.params, employees: employeesText(failure.params['employees']) });
    } finally {
      await this.reloadRun()();
      this.busy.set(false);
    }
  }

  protected totals(report: OperatorReportResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`payroll.runs.${key}`);
    const run = report.run;
    return [
      { label: t('columns.gross'), value: formatMoney(run.gross) },
      { label: t('columns.deductions'), value: formatMoney(run.deductions) },
      { label: t('columns.net'), value: formatMoney(run.net) },
      { label: t('employerCost'), value: formatMoney(run.employerCost) },
      { label: t('provisions'), value: formatMoney(run.provisions) },
      { label: t('columns.employees'), value: String(run.employeeCount) },
      {
        label: this.translate.instant('payroll.operator.report.period'),
        value: `${formatDate(run.periodStart)} - ${formatDate(run.periodEnd)}`
      }
    ];
  }

  protected cardOf(employee: OperatorReportResponse['employees'][number]) {
    return cardState(employee.card);
  }

  protected cardTone(employee: OperatorReportResponse['employees'][number]) {
    return CARD_TONE[this.cardOf(employee)];
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
