import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { AssociationLotResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  InfoTipComponent,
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
  monthName
} from '@bba/ui';
import { EventFormatter } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ApplyDialog, type ApplyDialogData } from './apply-dialog';
import { LOT_REASON_MAX, LOT_TONE, type LotStatus, cellCodeKey, lastReturn, lotActions } from './lot-rules';
import { ReturnDialog, type ReturnDialogData, type ReturnResult } from './return-dialog';
import { SendDialog, type SendDialogData } from './send-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; lot: AssociationLotResponse };

/**
 * One lot of discounts for HR (UC-ASO-075, BR-ASO-024..027): its status, the frozen rows, every return with its cell errors, the
 * cancellation asked and the history. The actions a holder of the codes is offered follow the lot's status: download the XLSX
 * (UC-ASO-063), record its sending (UC-ASO-064), upload HR's return (UC-ASO-065), apply the last clean return with the retyped total
 * (UC-ASO-066), ask for the cancellation with a reason (UC-ASO-067) and approve or reject it, by another person (UC-ASO-068). Each
 * write sends the version this page read; the server decides who may and answers what it refuses, and the page reloads after it.
 */
@Component({
  selector: 'bba-lot-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    ErrorStateComponent,
    InfoTipComponent,
    KeyValueComponent,
    PageHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.lots.detail.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="error()!" (retry)="reload()" />
      }
      @default {
        @if (lot(); as lot) {
          <bba-page-header
            [title]="lot.number"
            [subtitle]="'association.lots.detail.subtitle' | translate: { month: monthTitle(lot.month) }"
            [back]="back()"
          >
            <bba-status-tag
              meta
              data-testid="lot-status"
              [tone]="tone(lot.status)"
              [label]="'association.lots.status.' + lot.status | translate"
            />
          </bba-page-header>

          @if (conflict()) {
            <bba-banner tone="warning" data-testid="lot-conflict">{{ 'association.lots.detail.conflict' | translate }}</bba-banner>
          }
          @if (lot.cancelPending) {
            <bba-banner tone="warning" data-testid="cancel-banner">
              {{ 'association.lots.detail.cancelWaiting' | translate: { reason: lot.cancel?.reason ?? '' } }}
            </bba-banner>
          }

          <div class="state-row">
            <div class="actions" data-testid="lot-actions">
              @if (actions().download) {
                <bba-button
                  variant="outlined"
                  icon="download"
                  data-testid="download"
                  [label]="'association.lots.detail.download' | translate"
                  (clicked)="download()"
                />
              }
              @if (actions().send) {
                <bba-button
                  variant="filled"
                  icon="send"
                  data-testid="send"
                  [label]="'association.lots.send.open' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="send()"
                />
              }
              @if (actions().upload) {
                <bba-button
                  variant="filled"
                  icon="upload"
                  data-testid="upload-return"
                  [label]="'association.lots.return.open' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="uploadReturn()"
                />
              }
              @if (actions().apply) {
                <bba-button
                  variant="filled"
                  icon="check"
                  data-testid="apply"
                  [label]="'association.lots.apply.open' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="apply()"
                />
              }
              @if (actions().cancel) {
                <bba-button
                  variant="outlined"
                  icon="block"
                  data-testid="request-cancel"
                  [label]="'association.lots.cancel.open' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="requestCancel()"
                />
              }
              @if (actions().decideCancel) {
                <bba-button
                  variant="filled"
                  icon="check"
                  data-testid="approve-cancel"
                  [label]="'association.lots.cancel.approve' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="approveCancel()"
                />
                <bba-button
                  variant="outlined"
                  icon="block"
                  data-testid="reject-cancel"
                  [label]="'association.lots.cancel.reject' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="rejectCancel()"
                />
              }
            </div>
          </div>

          <bba-key-value data-testid="lot-summary" [items]="summary()" />
          @if (difference(); as gap) {
            <p class="difference" data-testid="lot-difference">
              <span class="text-secondary">{{ 'association.lots.fields.difference' | translate }}</span>
              <strong class="mono">{{ gap.text }}</strong>
              <bba-info-tip text="association.lots.differenceTip" [topic]="'association.lots.fields.difference' | translate" />
            </p>
          }

          @if (lot.returns.length > 0) {
            <h2 class="section">{{ 'association.lots.detail.returns' | translate }}</h2>
            <div class="returns" data-testid="returns">
              @for (item of lot.returns; track item.id) {
                <article class="return" [attr.data-return]="item.payrollEntryReference" [attr.data-clean]="item.clean">
                  <header>
                    <span class="mono">{{ item.payrollEntryReference }}</span>
                    <span class="text-secondary">{{ day(item.payrollEntryDate) }} · Q {{ money(item.payrollEntryTotal) }}</span>
                    @if (item.last) {
                      <bba-status-tag tone="info" [label]="'association.lots.detail.lastReturn' | translate" />
                    }
                    <bba-status-tag
                      data-testid="return-state"
                      [tone]="item.clean ? 'success' : 'danger'"
                      [label]="
                        (item.clean ? 'association.lots.detail.clean' : 'association.lots.detail.withErrors')
                          | translate: { count: item.errorCount }
                      "
                    />
                  </header>
                  @if (item.errors.length > 0) {
                    <bba-table data-testid="return-errors" [label]="'association.lots.detail.errors' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'association.lots.detail.cell' | translate }}</th>
                          <th scope="col">{{ 'association.lots.detail.problem' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (problem of item.errors; track $index) {
                          <tr [attr.data-code]="problem.code">
                            <th scope="row" class="mono">{{ problem.cell ?? '—' }}</th>
                            <td>{{ cellText(problem.code) }}</td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                    @if (item.errorCount > item.errors.length) {
                      <p class="text-secondary">
                        {{ 'association.lots.detail.moreErrors' | translate: { shown: item.errors.length, count: item.errorCount } }}
                      </p>
                    }
                  }
                </article>
              }
            </div>
          }

          <h2 class="section">{{ 'association.lots.detail.rows' | translate }}</h2>
          <bba-table data-testid="lot-rows" [stickyFirstColumn]="true" [label]="'association.lots.detail.rows' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'association.lots.fields.member' | translate }}</th>
                <th scope="col">{{ 'association.lots.fields.loan' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.lots.fields.instalment' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.lots.fields.dueOn' | translate }}</th>
                <th scope="col" class="num">{{ 'association.lots.fields.expected' | translate }}</th>
                <th scope="col">{{ 'association.lots.fields.notes' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of lot.rows; track row.loanId) {
                <tr [attr.data-loan]="row.loanNumber">
                  <th scope="row">
                    {{ row.memberName }} <span class="text-secondary mono">{{ row.memberCode }}</span>
                  </th>
                  <td class="mono cell-nowrap">
                    <a class="link" [routerLink]="['/asociacion/solicitudes', row.loanId]" [state]="origin.from()">{{ row.loanNumber }}</a>
                  </td>
                  <td class="hide-sm">{{ row.instalment }}</td>
                  <td class="hide-sm cell-nowrap">{{ day(row.dueOn) }}</td>
                  <td class="num cell-nowrap">Q {{ money(row.expected) }}</td>
                  <td>
                    @for (warning of row.warnings; track warning) {
                      <bba-status-tag tone="warning" [label]="'association.lots.warning.' + warning | translate" />
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>

          @if (lot.payments.length > 0) {
            <h2 class="section">{{ 'association.lots.detail.payments' | translate }}</h2>
            <bba-table data-testid="lot-payments" [stickyFirstColumn]="true" [label]="'association.lots.detail.payments' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.lots.fields.payment' | translate }}</th>
                  <th scope="col">{{ 'association.lots.fields.loan' | translate }}</th>
                  <th scope="col" class="num">{{ 'association.lots.fields.amount' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.lots.fields.interest' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'association.lots.fields.capital' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'association.lots.fields.reason' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (payment of lot.payments; track payment.id) {
                  <tr [attr.data-payment]="payment.number">
                    <th scope="row" class="mono cell-nowrap">{{ payment.number }}</th>
                    <td class="mono cell-nowrap">
                      <a class="link" [routerLink]="['/asociacion/solicitudes', payment.loanId]" [state]="origin.from()">{{
                        payment.loanNumber
                      }}</a>
                    </td>
                    <td class="num cell-nowrap">Q {{ money(payment.amount) }}</td>
                    <td class="num cell-nowrap hide-sm">Q {{ money(payment.interest) }}</td>
                    <td class="num cell-nowrap hide-sm">Q {{ money(payment.capital) }}</td>
                    <td class="hide-sm">{{ payment.reason ?? '' }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          <h2 class="section">{{ 'association.lots.detail.history' | translate }}</h2>
          <ul class="history" data-testid="lot-history">
            @for (event of lot.history; track $index) {
              <li [attr.data-action]="event.action">
                <span class="text-secondary">{{ instant(event.at) }}</span>
                {{ eventLabel(event.action) }}
                <span data-testid="history-actor">· {{ event.actor.name ?? ('association.lots.detail.unknownPerson' | translate) }}</span>
                @if (eventDetail(event.detail); as detail) {
                  <span class="text-secondary">{{ detail }}</span>
                }
              </li>
            }
          </ul>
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
    .state-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .section {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .returns {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .return {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    .return header {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .history {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding-inline-start: 0;
      list-style: none;
    }
    .difference {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class LotPage {
  readonly id = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly events = inject(EventFormatter);
  protected readonly origin = inject(OriginNav);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();
  private readonly parent = this.origin.back({
    url: '/asociacion/descuentos',
    label: this.translate.instant('association.lots.title') as string
  });
  /** "Volver a <the page the lot was opened from>", else the lots of the lot's own month. */
  protected readonly back = computed(() => {
    const lot = this.lot();
    return !this.parent.fromOrigin && lot ? { ...this.parent, url: `${this.parent.url}?mes=${lot.month}` } : this.parent;
  });

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly conflict = signal(false);
  private generation = 0;

  protected readonly lot = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.lot : null;
  });
  protected readonly error = computed(() => {
    const load = this.load();
    return load.state === 'error' ? load.error : null;
  });
  protected readonly actions = computed(() => {
    const lot = this.lot();
    return lot
      ? lotActions(lot, (code) => this.session.can(code))
      : { send: false, upload: false, apply: false, download: false, cancel: false, decideCancel: false };
  });
  protected readonly summary = computed<KeyValueItem[]>(() => {
    const lot = this.lot();
    if (!lot) return [];
    const t = (key: string) => this.translate.instant(`association.lots.fields.${key}`) as string;
    const last = lastReturn(lot);
    return [
      { label: t('month'), value: this.monthText(lot.month) },
      { label: t('rows'), value: String(lot.rowCount) },
      { label: t('expected'), value: `Q ${formatMoney(lot.expectedTotal)}` },
      { label: t('sentReference'), value: lot.sentReference ?? null, mono: true },
      { label: t('sentAt'), value: lot.sentAt ? formatInstant(lot.sentAt) : null },
      { label: t('entryReference'), value: last?.payrollEntryReference ?? null, mono: true },
      { label: t('appliedAt'), value: lot.appliedAt ? formatInstant(lot.appliedAt) : null }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: string): 'info' | 'warning' | 'success' | 'neutral' {
    return LOT_TONE[status as LotStatus] ?? 'neutral';
  }
  protected money(cents: number): string {
    return formatMoney(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** A month in the subtitle as "diciembre 2026" (PAY-20). */
  protected monthTitle(month: string): string {
    return monthName(this.translate, month);
  }

  /** A month as `MM/AAAA` (never the ISO `AAAA-MM`). */
  protected monthText(month: string): string {
    return /^\d{4}-\d{2}$/.test(month) ? `${month.slice(5)}/${month.slice(0, 4)}` : month;
  }

  /** What HR deducted less (or more) than the lot asked, once a return gives its total (BR-ASO-025). */
  protected readonly difference = computed(() => {
    const lot = this.lot();
    const last = lot ? lastReturn(lot) : null;
    if (!lot || !last || last.actualTotal === null || last.actualTotal === undefined) return null;
    const cents = lot.expectedTotal - last.actualTotal;
    const amount = `Q ${formatMoney(Math.abs(cents))}`;
    return {
      cents,
      text:
        cents === 0 ? amount : (this.translate.instant(`association.lots.difference.${cents > 0 ? 'less' : 'more'}`, { amount }) as string)
    };
  });

  /** The history's event as words (the shared event catalogue); one it lacks shows its stored code. */
  protected eventLabel(action: string): string {
    return this.events.label(action).text;
  }

  /** The history row's detail in words, never a key, an id or cents (UX-6). */
  protected eventDetail(detail: unknown): string {
    const payload = detail && typeof detail === 'object' ? (detail as Record<string, unknown>) : null;
    return this.events
      .describe({ action: '', payload })
      .rows.map((row) => `${row.label}: ${row.value}`)
      .join(' · ');
  }

  /** The text of a cell code; one the web has no text for shows its raw code. */
  protected cellText(code: string): string {
    const key = cellCodeKey(code);
    return key ? (this.translate.instant(key) as string) : code;
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const lot = await firstValueFrom(this.api.getAssociationLot({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', lot });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A `412` of any write: the lot changed under the screen, so it is read again and the person reviews (`web/CLAUDE.md`). */
  private async settled(result: unknown): Promise<void> {
    this.conflict.set(result === 'conflict');
    await this.reload();
  }

  protected async download(): Promise<void> {
    const lot = this.lot();
    if (!lot) return;
    try {
      const link = await firstValueFrom(this.api.getAssociationLotFile({ path: { id: lot.id } }));
      window.open(link.url, '_blank', 'noopener');
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async send(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const lot = this.lot();
      if (!lot) return;
      const result = await firstValueFrom(
        this.dialog
          .open<SendDialog, SendDialogData, AssociationLotResponse | 'conflict'>(SendDialog, {
            ...dialogSize('sm'),
            data: { lot },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!result) return;
      if (result !== 'conflict') this.toast.success('association.lots.send.done', { number: lot.number });
      await this.settled(result);
    });
  }

  protected async uploadReturn(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const lot = this.lot();
      if (!lot) return;
      const result = await firstValueFrom(
        this.dialog
          .open<ReturnDialog, ReturnDialogData, ReturnResult>(ReturnDialog, {
            ...dialogSize('md'),
            data: { lot },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (result) await this.settled(result);
    });
  }

  protected async apply(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const lot = this.lot();
      if (!lot) return;
      const result = await firstValueFrom(
        this.dialog
          .open<ApplyDialog, ApplyDialogData, 'applied' | 'conflict'>(ApplyDialog, {
            ...dialogSize('md'),
            data: { lot },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!result) return;
      if (result === 'applied') this.toast.success('association.lots.apply.done', { number: lot.number });
      await this.settled(result);
    });
  }

  protected async requestCancel(): Promise<void> {
    const lot = this.lot();
    if (!lot) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.lots.cancel.title',
        message: 'association.lots.cancel.message',
        warning: 'association.lots.cancel.warning',
        params: { number: lot.number },
        tone: 'warn',
        confirmLabel: 'association.lots.cancel.confirm',
        icon: 'block',
        reason: { label: 'association.lots.cancel.reason', maxLength: LOT_REASON_MAX, singleLine: true },
        refresh: () => this.reload(),
        action: (reason) =>
          firstValueFrom(
            this.api.requestAssociationLotCancel({ path: { id: lot.id }, header: { 'If-Match': `"${lot.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('association.lots.cancel.asked', { number: lot.number });
    else await this.reload();
  }

  protected async approveCancel(): Promise<void> {
    const lot = this.lot();
    if (!lot) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.lots.cancel.approveTitle',
        message: 'association.lots.cancel.approveMessage',
        warning: 'association.lots.cancel.approveWarning',
        params: { number: lot.number },
        tone: 'warn',
        confirmLabel: 'association.lots.cancel.approve',
        icon: 'check',
        refresh: () => this.reload(),
        action: () =>
          firstValueFrom(this.api.approveAssociationLotCancel({ path: { id: lot.id }, header: { 'If-Match': `"${lot.version}"` } }))
      })
    );
    if (done) this.toast.success('association.lots.cancel.approved', { number: lot.number });
    else await this.reload();
  }

  protected async rejectCancel(): Promise<void> {
    const lot = this.lot();
    if (!lot) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.lots.cancel.rejectTitle',
        message: 'association.lots.cancel.rejectMessage',
        params: { number: lot.number },
        tone: 'warn',
        confirmLabel: 'association.lots.cancel.reject',
        icon: 'block',
        reason: { label: 'association.lots.cancel.rejectReason', maxLength: LOT_REASON_MAX, singleLine: true },
        refresh: () => this.reload(),
        action: (reason) =>
          firstValueFrom(
            this.api.rejectAssociationLotCancel({ path: { id: lot.id }, header: { 'If-Match': `"${lot.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('association.lots.cancel.rejected', { number: lot.number });
    else await this.reload();
  }
}
