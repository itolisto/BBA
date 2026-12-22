import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { EmployeeAdvanceResponse, ExpenseReportResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  type StatusTone,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVANCE_TONE } from '../advance-rules';
import { EXPENSE_REPORT_TONE, employeeAdvanceActionsOf, liveReportsOf } from './expense-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; advance: EmployeeAdvanceResponse; reports: ExpenseReportResponse[] };

/**
 * An employee advance's page (UC-PAY-047, UC-PAY-042): its facts, its balance and the reports that settle it. "Registrar pago"
 * (UC-PAY-060) while it waits for payment, for who holds `payment.prepare`; "Liquidar" (UC-PAY-043) once paid and with no live
 * report, for who holds `expense_report.create`.
 */
@Component({
  selector: 'bba-employee-advance-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.employeeAdvancePage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.employeeAdvances.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (advance(); as a) {
          <bba-page-header
            [back]="backTo"
            [title]="a.number"
            [subtitle]="'purchasing.employeeAdvancePage.subtitle' | translate: { employee: a.employee.name }"
          >
            <div meta>
              <bba-status-tag data-testid="employee-advance-status" [tone]="tone()" [label]="statusLabel()" />
            </div>
          </bba-page-header>

          @if (actions().pay || actions().report) {
            <div class="actions" data-testid="employee-advance-actions">
              @if (actions().pay) {
                <bba-button
                  variant="filled"
                  icon="payments"
                  data-testid="pay-employee-advance"
                  [label]="'purchasing.employeeAdvancePage.pay' | translate"
                  (clicked)="pay(a)"
                />
              }
              @if (actions().report) {
                <bba-button
                  variant="filled"
                  icon="receipt_long"
                  data-testid="settle-employee-advance"
                  [label]="'purchasing.employeeAdvancePage.settle' | translate"
                  (clicked)="settle(a)"
                />
              }
            </div>
          }

          <bba-card [heading]="'purchasing.employeeAdvancePage.data' | translate">
            <bba-key-value data-testid="employee-advance-data" [items]="data()" />
            @if (canEmployee) {
              <p class="partner-link no-print">
                <a
                  class="link"
                  data-testid="employee-page-link"
                  [routerLink]="['/socios/empleados', a.employee.id]"
                  [state]="origin.from()"
                  >{{ 'purchasing.links.employee' | translate }}</a
                >
              </p>
            }
          </bba-card>

          @if (reports().length > 0) {
            <bba-card [heading]="'purchasing.employeeAdvancePage.reports' | translate">
              <bba-table data-testid="employee-advance-reports" [label]="'purchasing.employeeAdvancePage.reports' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'purchasing.expenseReport.number' | translate }}</th>
                    <th scope="col">{{ 'purchasing.expenseReport.date' | translate }}</th>
                    <th scope="col" class="num">{{ 'purchasing.expenseReport.total' | translate }}</th>
                    <th scope="col">{{ 'purchasing.expenseReport.statusColumn' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (report of reports(); track report.id) {
                    <tr>
                      <th scope="row" class="cell-nowrap">
                        <a class="mono link" [routerLink]="['/compras/liquidaciones', report.id]" [state]="origin.from()">{{
                          report.number
                        }}</a>
                      </th>
                      <td>{{ date(report.reportDate) }}</td>
                      <td class="num cell-nowrap">{{ money(report.total) }}</td>
                      <td><bba-status-tag [tone]="reportTone(report.status)" [label]="reportStatus(report.status)" /></td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </bba-card>
          }
        }
      }
    }
  `,
  styles: `
    .partner-link {
      margin: var(--space-2) 0 0;
    }
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class EmployeeAdvancePage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/anticipos-empleados',
    label: this.translate.instant('purchasing.employeeAdvances.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly canEmployee = this.session.can('employee.read');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly advance = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.advance : null;
  });
  protected readonly reports = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.reports : [];
  });
  protected readonly tone = computed<StatusTone>(() => {
    const a = this.advance();
    return a ? (ADVANCE_TONE[a.status] ?? 'neutral') : 'neutral';
  });
  protected readonly actions = computed(() =>
    employeeAdvanceActionsOf(this.advance() ?? { status: 'CANCELADO' }, liveReportsOf(this.reports()), (code) => this.session.can(code))
  );
  protected readonly data = computed<KeyValueItem[]>(() => {
    const a = this.advance()!;
    return [
      { label: this.t('employeeAdvance.employee'), value: `${a.employee.code} ${a.employee.name}` },
      { label: this.t('employeeAdvance.date'), value: formatDate(a.advanceDate) },
      { label: this.t('employeeAdvance.amount'), value: `Q ${formatMoney(a.amount)}` },
      {
        label: this.t('employeeAdvance.balance'),
        value: a.status === 'PENDIENTE_PAGO' ? this.t('employeeAdvance.toPay') : `Q ${formatMoney(a.balance)}`
      },
      { label: this.t('employeeAdvance.purpose'), value: a.purpose }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusLabel(): string {
    const status = this.advance()?.status ?? '';
    const full = `purchasing.advanceStatus.${status}`;
    const text = this.translate.instant(full) as string;
    return text === full ? status : text;
  }

  protected reportStatus(status: string): string {
    const full = `purchasing.expenseReportStatus.${status}`;
    const text = this.translate.instant(full) as string;
    return text === full ? status : text;
  }

  protected reportTone(status: ExpenseReportResponse['status']): StatusTone {
    return EXPENSE_REPORT_TONE[status] ?? 'neutral';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pay(a: EmployeeAdvanceResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos-empleados/nuevo'], { queryParams: { anticipo: a.id } }));
  }

  protected settle(a: EmployeeAdvanceResponse): void {
    void this.origin.open(this.router.createUrlTree(['/compras/liquidaciones/nueva'], { queryParams: { anticipo: a.id } }));
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const advance = await firstValueFrom(this.api.getEmployeeAdvance({ path: { id: this.id() } }));
      const reports = this.session.can('advance.read')
        ? (await firstValueFrom(this.api.listExpenseReports({ query: { advanceId: advance.id, size: 50 } }))).items
        : [];
      this.load.set({ state: 'ready', advance, reports });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
