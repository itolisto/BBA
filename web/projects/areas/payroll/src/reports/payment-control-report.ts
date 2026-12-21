import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import type { PaymentControlEmployee, PaymentControlResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, toApiError } from '@bba/core';
import {
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type KeyValueItem,
  KeyValueComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { EMPLOYEE_MARK_TONE, PAYMENT_STATE_TONE, type PaymentState, employeeMark, runChoice } from './reports-rules';

type Runs = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready' };
type Load =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: PaymentControlResponse };

/**
 * "Control de pagos de Gerencia" (UC-PRL-094, BR-PRL-063; RUN-5): for one run, each employee's net authorised, in the payment lots,
 * posted to the books and the difference, the lots with their transfer references and entries, the held cases and the people who
 * acted, under a state tag. A read for the holders of `payroll.payment_control`; nothing is changed and there is no download.
 */
@Component({
  selector: 'bba-payment-control-report',
  imports: [
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    KeyValueComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar>
      <bba-select
        data-testid="control-run"
        [label]="'payroll.reports.control.run' | translate"
        [control]="runControl"
        [options]="runOptions()"
      />
    </bba-filters-bar>

    @if (runs().state === 'error') {
      <bba-error-state [error]="$any(runs()).error" (retry)="loadRuns()" />
    } @else if (runs().state === 'loading') {
      <bba-spinner [label]="'payroll.reports.loading' | translate" />
    } @else {
      @switch (load().state) {
        @case ('idle') {
          <bba-empty-state
            icon="fact_check"
            data-testid="control-idle"
            [title]="'payroll.reports.control.pickTitle' | translate"
            [body]="'payroll.reports.control.pickBody' | translate"
          />
        }
        @case ('loading') {
          <bba-spinner [label]="'payroll.reports.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
        }
        @default {
          @let report = $any(load()).report;
          <div class="head">
            <bba-status-tag
              data-testid="control-state"
              [attr.data-state]="report.state"
              [tone]="stateTone(report.state)"
              [label]="'payroll.reports.control.state.' + report.state | translate"
            />
            <span class="mono" data-testid="control-run-number">{{ report.run.number }}</span>
            <span class="text-secondary">
              {{ 'payroll.runs.kind.' + report.run.kind | translate }} · {{ date(report.run.periodStart) }} -
              {{ date(report.run.periodEnd) }} · {{ 'payroll.runs.status.' + report.run.status | translate }}
            </span>
          </div>
          @if (report.state === 'PENDING_AUTHORISATION') {
            <p class="text-secondary" data-testid="control-pending-note">{{ 'payroll.reports.control.pendingNote' | translate }}</p>
          }

          <bba-card [heading]="'payroll.reports.control.people' | translate">
            <bba-key-value data-testid="control-people" [items]="people(report)" />
          </bba-card>

          <section class="section">
            <h2 class="heading">{{ 'payroll.reports.control.lots' | translate }}</h2>
            @if (report.lots.length === 0) {
              <p class="text-secondary" data-testid="control-no-lots">{{ 'payroll.reports.control.noLots' | translate }}</p>
            } @else {
              <bba-table data-testid="control-lots" [label]="'payroll.reports.control.lots' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.runs.columns.number' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.reports.control.bank' | translate }}</th>
                    <th scope="col">{{ 'payroll.reports.control.reference' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.reports.control.paidOn' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.reports.control.entries' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (lot of report.lots; track lot.id) {
                    <tr data-testid="control-lot" [attr.data-number]="lot.number" [attr.data-status]="lot.status">
                      <td class="cell-nowrap mono">{{ lot.number }}</td>
                      <td>{{ 'payroll.lots.status.' + lot.status | translate }}</td>
                      <td class="num">{{ money(lot.amount) }}</td>
                      <td class="hide-sm">{{ lot.bankAccount?.name ?? '—' }}</td>
                      <td class="mono" data-testid="control-lot-reference">{{ lot.transferReference ?? '—' }}</td>
                      <td class="hide-sm cell-nowrap">{{ lot.paidOn ? date(lot.paidOn) : '—' }}</td>
                      <td class="hide-sm mono">
                        {{ lot.entryNumber ?? '—' }}
                        @if (lot.provisionEntryNumber) {
                          <span class="text-secondary"> · {{ lot.provisionEntryNumber }}</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </section>

          <section class="section">
            <h2 class="heading">{{ 'payroll.reports.control.employees' | translate }}</h2>
            @if (report.employees.length === 0) {
              <bba-empty-state
                icon="fact_check"
                data-testid="control-empty"
                [title]="'payroll.reports.emptyTitle' | translate"
                [body]="'payroll.reports.control.emptyBody' | translate"
              />
            } @else {
              <bba-table data-testid="control-employees" [label]="'payroll.reports.control.employees' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.control.authorised' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.control.batched' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.control.posted' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.control.difference' | translate }}</th>
                    <th scope="col">{{ 'payroll.reports.control.markHeader' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of report.employees; track row.employeeId) {
                    <tr data-testid="control-employee" [attr.data-code]="row.code">
                      <th scope="row">
                        <span class="mono code">{{ row.code }}</span>
                        <span class="text-secondary name">{{ row.name ?? '—' }}</span>
                        @if (row.lots.length > 1) {
                          @for (lot of row.lots; track lot.lotId) {
                            <span class="text-secondary name" data-testid="control-employee-lot" [attr.data-number]="lot.number">
                              {{
                                'payroll.reports.control.inLot'
                                  | translate: { number: lot.number, batched: money(lot.batched), posted: money(lot.posted) }
                              }}
                            </span>
                          }
                        }
                      </th>
                      <td class="num" data-testid="control-authorised">{{ money(row.authorised) }}</td>
                      <td class="num" data-testid="control-batched">{{ row.batched === null ? '—' : money(row.batched) }}</td>
                      <td class="num" data-testid="control-posted">{{ money(row.posted) }}</td>
                      <td class="num" data-testid="control-difference">{{ money(row.difference) }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag
                          data-testid="control-mark"
                          [tone]="markTone(row, report)"
                          [label]="'payroll.reports.control.mark.' + mark(row, report) | translate"
                        />
                      </td>
                    </tr>
                  }
                  <tr class="total" data-testid="control-total">
                    <th scope="row">{{ 'payroll.reports.total' | translate }}</th>
                    <td class="num" data-testid="control-total-authorised">{{ money(report.totals.authorised) }}</td>
                    <td class="num">{{ report.totals.batched === null ? '—' : money(report.totals.batched) }}</td>
                    <td class="num" data-testid="control-total-posted">{{ money(report.totals.posted) }}</td>
                    <td class="num" data-testid="control-total-difference">{{ money(report.totals.difference) }}</td>
                    <td></td>
                  </tr>
                </tbody>
              </bba-table>
            }
          </section>

          @if (report.heldCases.length > 0) {
            <section class="section" data-testid="control-cases-section">
              <h2 class="heading">{{ 'payroll.reports.control.cases' | translate }}</h2>
              <bba-table data-testid="control-cases" [label]="'payroll.reports.control.cases' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                    <th scope="col">{{ 'payroll.cases.columns.stage' | translate }}</th>
                    <th scope="col">{{ 'payroll.cases.columns.outcome' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.cases.columns.net' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (held of report.heldCases; track held.id) {
                    <tr data-testid="control-case" [attr.data-code]="held.code" [attr.data-stage]="held.stage">
                      <td class="mono">{{ held.code }}</td>
                      <td>{{ 'payroll.cases.stage.' + held.stage | translate }}</td>
                      <td>{{ held.outcome ? ('payroll.cases.outcome.' + held.outcome | translate) : '—' }}</td>
                      <td class="num">{{ held.finalNet === null || held.finalNet === undefined ? '—' : money(held.finalNet) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </section>
          }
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
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: var(--font-weight-semibold);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PaymentControlReportComponent implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroy = inject(DestroyRef);

  protected readonly runs = signal<Runs>({ state: 'loading' });
  protected readonly runOptions = signal<SelectOption[]>([]);
  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly runControl = new FormControl<string | null>(null);

  ngOnInit(): void {
    // `?planilla=` opens the report of a run (a link from the run's page).
    const wanted = this.route.snapshot.queryParamMap.get('planilla');
    if (wanted) this.runControl.setValue(wanted, { emitEvent: false });
    this.runControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch());
    void this.loadRuns();
    if (wanted) void this.fetch();
  }

  protected async loadRuns(): Promise<void> {
    this.runs.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listPayrollRuns({ query: { size: 100 } }));
      this.runOptions.set(answer.items.map((run) => ({ value: run.id, label: runChoice(run, formatDate) })));
      this.runs.set({ state: 'ready' });
    } catch (error) {
      this.runs.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async fetch(): Promise<void> {
    const runId = this.runControl.value;
    if (!runId) {
      this.load.set({ state: 'idle' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', report: await firstValueFrom(this.api.getPayrollPaymentControl({ query: { runId } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected stateTone(state: string) {
    return PAYMENT_STATE_TONE[state as PaymentState];
  }

  protected mark(row: PaymentControlEmployee, report: PaymentControlResponse) {
    // Held while the case is open: once Gerencia released it (RESUELTA) the employee is in a lot like the others and is read by her figures.
    return employeeMark(
      row,
      report.heldCases.some((held) => held.employeeId === row.employeeId && held.stage !== 'RESUELTA')
    );
  }

  protected markTone(row: PaymentControlEmployee, report: PaymentControlResponse) {
    return EMPLOYEE_MARK_TONE[this.mark(row, report)];
  }

  /** The people who acted, each with the time (V338 L39206): the preparer, the reviewer, the approver and each lot's payer. */
  protected people(report: PaymentControlResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`payroll.reports.control.${key}`);
    const person = (who: { name?: string | null; at?: string | null } | null | undefined) =>
      who ? `${who.name ?? '—'}${who.at ? ` · ${formatInstant(who.at)}` : ''}` : '—';
    const items: KeyValueItem[] = [
      { label: t('preparedBy'), value: person(report.people.preparedBy) },
      { label: t('reviewedBy'), value: person(report.people.reviewedBy) },
      { label: t('approvedBy'), value: person(report.people.approvedBy) }
    ];
    for (const payer of report.people.payers)
      items.push({
        label: this.translate.instant('payroll.reports.control.paidBy', { lot: payer.lotNumber ?? '—' }),
        value: person(payer)
      });
    return items;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
