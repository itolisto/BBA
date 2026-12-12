import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { PayrollRunResponse, RunEmployeeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, FileDownload, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  quantityText
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PayRunDialog } from './pay-dialog';
import { RUN_STATUS_TONE, type RunStatus, isDraft, quantityUnit, sideOf } from './runs-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; run: PayrollRunResponse };

/**
 * A payroll run (UC-PRL-019..025; slice 20d): its totals, flags (a stale draft, the legal parameters still pending review), its
 * approval, the employees with their concepts and the entry PL it posts or posted, grouped by role. The preparer recomputes, sends or
 * discards a draft (`payroll.prepare`); another person, who is neither the preparer nor the period's validator, approves or rejects it
 * (`payroll.approve`, BR-PRL-030; the API decides who may); an approved, unpaid run is voided by a third person (`payroll.void`). The
 * buttons follow the status and the codes; the API remains the control.
 */
@Component({
  selector: 'bba-payroll-run-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    KeyValueComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.runs.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'payroll.runs.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'payroll.page.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (run(); as r) {
          <bba-page-header [title]="r.number" [subtitle]="subtitle(r)">
            <div meta>
              <bba-status-tag data-testid="run-status" [tone]="tone(r.status)" [label]="'payroll.runs.status.' + r.status | translate" />
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'payroll.page.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (r.stale && isDraft(r.status)) {
            <bba-banner tone="warning" data-testid="run-stale">{{ 'payroll.runs.staleBanner' | translate }}</bba-banner>
          }
          @if (r.pendingKeys.length > 0) {
            <bba-banner tone="info" data-testid="run-pending-keys">{{
              'payroll.runs.pendingKeys' | translate: { keys: r.pendingKeys.join(', ') }
            }}</bba-banner>
          }
          @if (r.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="run-voided">{{
              'payroll.runs.voided' | translate: { reason: r.voidReason ?? '—', at: instant(r.voidedAt) }
            }}</bba-banner>
          }

          <div class="actions" data-testid="run-actions">
            @if (isDraft(r.status) && session.can('payroll.prepare') && r.preparedBy === session.me()?.user?.id) {
              <bba-button
                variant="outlined"
                icon="refresh"
                data-testid="recompute-run"
                [label]="'payroll.runs.actions.recompute' | translate"
                (clicked)="recompute(r)"
              />
              <bba-button
                variant="filled"
                icon="send"
                data-testid="submit-run"
                [disabled]="r.stale"
                [label]="'payroll.runs.actions.submit' | translate"
                (clicked)="submit(r)"
              />
              <bba-button
                variant="outlined"
                tone="warn"
                icon="close"
                data-testid="discard-run"
                [label]="'payroll.runs.actions.discard' | translate"
                (clicked)="discard(r)"
              />
            }
            @if (r.status === 'EN_APROBACION' && session.can('payroll.approve')) {
              <bba-button
                variant="filled"
                icon="task_alt"
                data-testid="approve-run"
                [label]="'payroll.runs.actions.approve' | translate"
                (clicked)="approve(r)"
              />
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="reject-run"
                [label]="'payroll.runs.actions.reject' | translate"
                (clicked)="reject(r)"
              />
            }
            @if (r.status === 'APROBADA' && session.can('payroll.pay')) {
              <bba-button
                variant="filled"
                icon="payments"
                data-testid="pay-run"
                [label]="'payroll.runs.actions.pay' | translate"
                (clicked)="pay(r)"
              />
            }
            @if (r.status === 'PAGADA' && session.can('payroll.pay')) {
              <bba-button
                variant="outlined"
                icon="download"
                data-testid="bank-file"
                [loading]="downloading()"
                [label]="'payroll.runs.actions.bankFile' | translate"
                (clicked)="bankFile(r)"
              />
            }
            @if ((r.status === 'APROBADA' || r.status === 'PAGADA') && session.can('payroll.read')) {
              <bba-button
                variant="outlined"
                icon="receipt_long"
                data-testid="payslips"
                [label]="'payroll.runs.actions.payslips' | translate"
                (clicked)="payslips(r)"
              />
            }
            @if (r.status === 'PAGADA' && session.can('payroll.void')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="undo"
                data-testid="void-payment"
                [label]="'payroll.runs.actions.voidPayment' | translate"
                (clicked)="voidPayment(r)"
              />
            }
            @if (r.status === 'APROBADA' && session.can('payroll.void')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="undo"
                data-testid="void-run"
                [label]="'payroll.runs.actions.void' | translate"
                (clicked)="voidRun(r)"
              />
            }
          </div>

          <div class="sections">
            <bba-card [heading]="'payroll.runs.totals' | translate">
              <bba-key-value data-testid="run-totals" [items]="totals()" />
            </bba-card>
            <bba-card [heading]="'payroll.runs.approval' | translate">
              <bba-key-value data-testid="run-approval" [items]="approval()" />
            </bba-card>
          </div>

          <section class="section">
            <h2 class="heading">{{ 'payroll.runs.employees' | translate }}</h2>
            <bba-table data-testid="run-employees" [label]="'payroll.runs.employees' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.gross' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.deductions' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                  <th scope="col">
                    <span class="visually-hidden">{{ 'payroll.attendance.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (employee of r.employees; track employee.fileId) {
                  <tr data-testid="run-employee" [attr.data-code]="employee.employeeCode">
                    <th scope="row">
                      <span class="mono code">{{ employee.employeeCode }}</span>
                      <span class="text-secondary name">{{ employee.name }}</span>
                      @if (employee.salaryChanged) {
                        <span class="text-secondary" data-testid="salary-changed">{{ 'payroll.runs.salaryChanged' | translate }}</span>
                      }
                    </th>
                    <td class="num">{{ money(employee.gross) }}</td>
                    <td class="num">{{ money(employee.deductions) }}</td>
                    <td class="num">{{ money(employee.net) }}</td>
                    <td class="cell-nowrap">
                      <bba-button
                        variant="text"
                        icon="expand_more"
                        data-testid="toggle-lines"
                        [label]="(isOpen(employee) ? 'payroll.runs.hideLines' : 'payroll.runs.showLines') | translate"
                        (clicked)="toggle(employee)"
                      />
                    </td>
                  </tr>
                  @if (isOpen(employee)) {
                    @for (line of employee.lines; track $index) {
                      <tr data-testid="run-line" [attr.data-concept]="line.concept">
                        <td colspan="2" class="line">
                          {{ 'payroll.runs.concept.' + line.concept | translate }}
                          @if (line.quantity !== null && line.quantity !== undefined) {
                            <span class="text-secondary">
                              ·
                              {{ 'payroll.runs.unit.' + unit(line.concept) | translate: { value: quantity(line.quantity) } }}
                            </span>
                          }
                          @if (line.adjustReason) {
                            <span class="text-secondary"> · {{ line.adjustReason }}</span>
                          }
                        </td>
                        <td class="num" colspan="2" [class.negative]="line.amount < 0">
                          {{ money(line.amount) }}
                          <span class="text-secondary side">{{ 'payroll.runs.side.' + side(line.concept) | translate }}</span>
                        </td>
                        <td></td>
                      </tr>
                    }
                  }
                }
              </tbody>
            </bba-table>
          </section>

          @if (r.payments.length > 0) {
            <section class="section">
              <h2 class="heading">{{ 'payroll.runs.payments' | translate }}</h2>
              <bba-table data-testid="run-payments" [label]="'payroll.runs.payments' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.runs.pay.date' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.pay.bank' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.runs.columns.net' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.pay.status' | translate }}</th>
                    <th scope="col">{{ 'payroll.runs.pay.recordedBy' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (payment of r.payments; track payment.id) {
                    <tr data-testid="run-payment" [attr.data-status]="payment.status">
                      <td>{{ date(payment.paymentDate) }}</td>
                      <td>{{ payment.bankAccountName }}</td>
                      <td class="num">{{ money(payment.amount) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="payment.status === 'PAGADO' ? 'success' : 'danger'"
                          [label]="'payroll.runs.pay.statuses.' + payment.status | translate"
                        />
                        @if (payment.voidReason) {
                          <span class="text-secondary"> · {{ payment.voidReason }}</span>
                        }
                      </td>
                      <td>
                        {{ payment.recordedByName ?? '—' }}
                        <span class="text-secondary mono"> {{ payment.entryNumber }}</span>
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            </section>
          }

          <section class="section">
            <h2 class="heading">{{ 'payroll.runs.entry' | translate }}</h2>
            <p class="text-secondary">
              {{ (r.entryNumber ? 'payroll.runs.entryPosted' : 'payroll.runs.entryPreview') | translate: { number: r.entryNumber } }}
            </p>
            <bba-table data-testid="run-entry" [label]="'payroll.runs.entry' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.runs.columns.role' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.debit' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.runs.columns.credit' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of r.entryPreview; track $index) {
                  <tr data-testid="entry-line" [attr.data-role]="line.role">
                    <td>
                      {{ 'payroll.runs.role.' + line.role | translate }}
                      @if (!line.accountId) {
                        <span class="text-secondary" data-testid="entry-no-account"> · {{ 'payroll.runs.noAccount' | translate }}</span>
                      }
                    </td>
                    <td class="num">{{ line.debit > 0 ? money(line.debit) : '' }}</td>
                    <td class="num">{{ line.credit > 0 ? money(line.credit) : '' }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </section>
        }
      }
    }
  `,
  styles: `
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
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(20rem, 1fr));
      gap: var(--space-4);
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
    .line {
      padding-inline-start: var(--space-6);
    }
    .side {
      margin-inline-start: var(--space-2);
    }
    .negative {
      color: var(--danger);
    }
  `
})
export class PayrollRunPage {
  readonly id = input.required<string>();

  private readonly api = inject(PrlApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly files = inject(FileDownload);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  private readonly opened = signal<ReadonlySet<string>>(new Set());
  protected readonly isDraft = isDraft;

  protected readonly run = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.run : null;
  });

  protected readonly totals = computed<KeyValueItem[]>(() => {
    const r = this.run();
    if (!r) return [];
    return [
      { label: this.t('columns.gross'), value: formatMoney(r.gross) },
      { label: this.t('columns.deductions'), value: formatMoney(r.deductions) },
      { label: this.t('columns.net'), value: formatMoney(r.net) },
      { label: this.t('employerCost'), value: formatMoney(r.employerCost) },
      { label: this.t('provisions'), value: formatMoney(r.provisions) },
      { label: this.t('columns.employees'), value: String(r.employeeCount) }
    ];
  });

  protected readonly approval = computed<KeyValueItem[]>(() => {
    const r = this.run();
    if (!r) return [];
    const items: KeyValueItem[] = [
      { label: this.t('preparedBy'), value: r.preparedByName ?? '—' },
      { label: this.t('validatedBy'), value: `${r.validatedByName ?? '—'} · ${formatInstant(r.validatedAt)}` }
    ];
    if (r.approval) {
      items.push({ label: this.t('round'), value: this.t(`roundStatus.${r.approval.status}`) });
      if (r.approval.reason) items.push({ label: this.t('rejectedReason'), value: r.approval.reason });
    }
    if (r.approvedAt) items.push({ label: this.t('approvedBy'), value: `${r.approvedByName ?? '—'} · ${formatInstant(r.approvedAt)}` });
    if (r.entryNumber) items.push({ label: this.t('entryNumber'), value: r.entryNumber, mono: true });
    return items;
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', run: await firstValueFrom(this.api.getPayrollRun({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected back(): void {
    void this.router.navigate(['/nomina/planillas']);
  }

  protected tone(status: string) {
    return RUN_STATUS_TONE[status as RunStatus];
  }

  protected subtitle(run: PayrollRunResponse): string {
    const part = run.aguinaldoPart && run.aguinaldoPart !== 'FULL' ? ` (${this.t(`aguinaldoPart.${run.aguinaldoPart}`)})` : '';
    return `${formatDate(run.periodStart)} - ${formatDate(run.periodEnd)} · ${this.t(`kind.${run.kind}`)}${part}`;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  protected quantity(thousandths: number): string {
    return quantityText(thousandths);
  }

  protected unit(concept: string): string {
    return quantityUnit(concept);
  }

  protected side(concept: string): string {
    return sideOf(concept);
  }

  protected isOpen(employee: RunEmployeeResponse): boolean {
    return this.opened().has(employee.fileId);
  }

  protected toggle(employee: RunEmployeeResponse): void {
    const next = new Set(this.opened());
    if (!next.delete(employee.fileId)) next.add(employee.fileId);
    this.opened.set(next);
  }

  private headers(run: PayrollRunResponse) {
    return { 'If-Match': `"${run.version}"` };
  }

  private done(message: string): void {
    this.toast.success(this.translate.instant(message));
    void this.reload();
  }

  /** UC-PRL-020. */
  protected recompute(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.recompute.title',
        message: 'payroll.runs.recompute.message',
        confirmLabel: 'payroll.runs.recompute.confirm',
        icon: 'refresh',
        action: () => this.api.recomputePayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.recomputed');
      });
  }

  /** UC-PRL-021. */
  protected submit(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.submit.title',
        message: 'payroll.runs.submit.message',
        params: { number: run.number },
        confirmLabel: 'payroll.runs.submit.confirm',
        icon: 'send',
        action: () => this.api.submitPayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.submitted');
      });
  }

  /** UC-PRL-022: the approval posts the entry PL. */
  protected approve(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.approve.title',
        message: 'payroll.runs.approve.message',
        params: { number: run.number },
        warning: 'payroll.runs.approve.warning',
        confirmLabel: 'payroll.runs.approve.confirm',
        icon: 'task_alt',
        action: () => this.api.approvePayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.approved');
      });
  }

  /** UC-PRL-023. */
  protected reject(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.reject.title',
        message: 'payroll.runs.reject.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.reject.confirm',
        icon: 'block',
        reason: { label: 'payroll.runs.reject.reason', maxLength: 200, singleLine: true },
        action: (reason) => this.api.rejectPayrollRun({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.rejected');
      });
  }

  /** UC-PRL-024. */
  protected discard(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.discard.title',
        message: 'payroll.runs.discard.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.discard.confirm',
        icon: 'close',
        action: () => this.api.discardPayrollRun({ path: { id: run.id }, header: this.headers(run) })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.discarded');
      });
  }

  /** UC-PRL-025: the entry is reversed. */
  protected voidRun(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.void.title',
        message: 'payroll.runs.void.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.void.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.void.reason', maxLength: 200, singleLine: true },
        action: (reason) => this.api.voidPayrollRun({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.voidedToast');
      });
  }

  /** UC-PRL-026: one entry EG pays the run's whole net from a bank account. */
  protected pay(run: PayrollRunResponse): void {
    this.dialog
      .open(PayRunDialog, { ...dialogSize('md'), data: { run } })
      .afterClosed()
      .subscribe((paid?: PayrollRunResponse) => {
        if (paid) this.done('payroll.runs.paidToast');
      });
  }

  /** UC-PRL-027: the bank's file of the paid run, one row per employee. */
  protected async bankFile(run: PayrollRunResponse): Promise<void> {
    this.downloading.set(true);
    try {
      await this.files.get(`/api/v1/payroll/runs/${run.id}/payment/bank-file`, {}, 'text/csv', `${run.number}-banco.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  /** UC-PRL-028: the pay slips to print and sign. */
  protected payslips(run: PayrollRunResponse): void {
    void this.router.navigate(['/nomina/planillas', run.id, 'boletas']);
  }

  /** UC-PRL-029: another person voids the payment; its entry is reversed and the run is payable again. */
  protected voidPayment(run: PayrollRunResponse): void {
    this.confirm
      .confirm({
        title: 'payroll.runs.voidPayment.title',
        message: 'payroll.runs.voidPayment.message',
        params: { number: run.number },
        tone: 'warn',
        confirmLabel: 'payroll.runs.voidPayment.confirm',
        icon: 'undo',
        reason: { label: 'payroll.runs.voidPayment.reason', maxLength: 500, singleLine: true },
        action: (reason) => this.api.voidPayrollPayment({ path: { id: run.id }, header: this.headers(run) }, { reason: reason.trim() })
      })
      .subscribe((done) => {
        if (done) this.done('payroll.runs.paymentVoidedToast');
      });
  }

  private t(key: string): string {
    return this.translate.instant(`payroll.runs.${key}`);
  }
}
