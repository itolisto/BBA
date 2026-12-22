import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { AdvanceRefundResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  formatDate,
  formatInstant,
  formatMoney,
  KeyValueComponent,
  type KeyValueItem,
  PrintHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  ToastService
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVANCE_REASON_LENGTH, REFUND_TONE, oneLine, refundVoidOf } from '../advance-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; refund: AdvanceRefundResponse };

/**
 * A refund's page (UC-PAY-032; slice 14c-1 stage d), its voucher "Comprobante de reintegro" printed from the browser as a quote is
 * (V231's "Comprobante de reintegro", L21700): the advance, the supplier, the bank account, date, amount, deposit reference, its IN
 * entry and, once voided, the reversal. "Anular reintegro" (UC-PAY-034) for who holds `advance_refund.void`, barred for its recorder
 * (BR-APR-007); a refusal is said in the confirmation (a reconciled entry links to its month's reconciliation).
 */
@Component({
  selector: 'bba-refund-page',
  imports: [
    RouterLink,
    MatIcon,
    PrintHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.refundPage.loading' | translate" />
      }
      @case ('error') {
        <a class="back link no-print" data-testid="page-back" [routerLink]="backTree">
          <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: backTo.label } }}
        </a>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (refund(); as r) {
          <a class="back link no-print" data-testid="page-back" [routerLink]="backTree">
            <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: backTo.label } }}
          </a>
          <bba-print-header
            [title]="('purchasing.refundPage.printTitle' | translate) + ' ' + r.number"
            [subtitle]="'purchasing.refundPage.subtitle' | translate: { supplier: r.supplier.legalName, date: date(r.refundDate) }"
            [cut]="'purchasing.refundPage.printCut' | translate: { advance: r.advance.number, date: date(r.refundDate) }"
          >
            <ng-container actions>
              @if (voiding().show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-refund"
                  [label]="'purchasing.refundPage.void' | translate"
                  [disabled]="barred()"
                  (clicked)="voidRefund(r)"
                />
              }
            </ng-container>
          </bba-print-header>

          <div class="tags">
            <bba-status-tag data-testid="refund-status" [tone]="tone()" [label]="label('refundStatus.' + r.status, r.status)" />
          </div>
          @if (barred()) {
            <bba-reason data-testid="barred" [text]="'purchasing.refundPage.voidBarred'" />
          }
          @if (r.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.refundPage.voided'
                | translate
                  : {
                      date: instant(r.voidedAt ?? ''),
                      name: r.voidedBy?.name ?? '',
                      reason: r.voidReason ?? '',
                      reversal: r.reversal?.number ?? ''
                    }
            }}</bba-banner>
          }

          <bba-card [heading]="'purchasing.refundPage.data' | translate">
            <bba-key-value data-testid="refund-data" [items]="data()" />
            <p class="links no-print">
              <a class="link" data-testid="advance-link" [routerLink]="['/compras/anticipos', r.advance.id]" [state]="origin.from()">{{
                'purchasing.refundPage.openAdvance' | translate: { number: r.advance.number }
              }}</a>
              @if (canJournal) {
                <a class="link" data-testid="entry-link" [routerLink]="['/contabilidad/partidas', r.entry.id]" [state]="origin.from()">{{
                  'purchasing.refundPage.openEntry' | translate: { number: r.entry.number }
                }}</a>
              }
            </p>
          </bba-card>

          <p class="amount-line" data-testid="refund-amount">
            {{ 'purchasing.refund.amount' | translate }}: <strong>Q {{ money(r.amount) }}</strong>
          </p>

          <div class="signatures print-only">
            <span>{{ 'purchasing.refundPage.signRecorded' | translate }}</span>
            <span>{{ 'purchasing.refundPage.signReviewed' | translate }}</span>
          </div>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.refundPage.trail' | translate: { name: r.recordedBy.name ?? '', created: instant(r.createdAt) } }}
          </p>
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
    .tags {
      display: flex;
      gap: var(--space-2);
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
    }
    .note,
    .trail,
    .amount-line {
      margin: 0;
    }
    .amount-line {
      font-variant-numeric: tabular-nums;
    }
    .links {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
      margin: var(--space-3) 0 0;
    }
    .signatures {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-6);
      margin-top: var(--space-8);
    }
    .signatures span {
      padding-top: var(--space-2);
      border-top: 1px solid var(--text-primary);
      text-align: center;
    }
  `
})
export class RefundPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/anticipos?vista=reintegros',
    label: this.translate.instant('purchasing.advances.title') as string
  });
  private readonly router = inject(Router);
  /** The back link's address with its query string (the print header has no back slot: ui owns it). */
  protected readonly backTree = this.router.parseUrl(this.backTo.url);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly refund = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.refund : null;
  });
  protected readonly tone = computed(() => REFUND_TONE[this.refund()?.status ?? 'ANULADO'] ?? 'neutral');
  protected readonly voiding = computed(() =>
    refundVoidOf(this.refund()!, this.session.me()?.user.id ?? null, (permission) => this.session.can(permission))
  );
  protected readonly barred = computed(() => {
    const state = this.voiding();
    return state.show && state.barred;
  });
  protected readonly data = computed<KeyValueItem[]>(() => {
    const r = this.refund()!;
    const bank = r.bankAccount;
    return [
      {
        label: this.t('refund.advance'),
        value: `${r.advance.number} · ${this.label(`advanceKind.${r.advance.kind}`, r.advance.kind)}`,
        mono: true
      },
      {
        label: this.t('advance.supplier'),
        value: `${r.supplier.code} ${r.supplier.legalName}${r.supplier.nit ? ` · NIT ${r.supplier.nit}` : ''}`
      },
      { label: this.t('refund.payment'), value: r.payment?.number ?? null, mono: true },
      { label: this.t('refund.bankAccount'), value: `${bank.name} · ${bank.bankName} ${bank.accountNumber}` },
      { label: this.t('refund.date'), value: formatDate(r.refundDate) },
      { label: this.t('refund.reference'), value: r.reference, mono: true },
      { label: this.t('refund.entry'), value: r.entry.number, mono: true },
      ...(r.reversal ? [{ label: this.t('refund.reversal'), value: r.reversal.number, mono: true }] : []),
      { label: this.t('refund.fromStatement'), value: this.t(r.statementLineId ? 'refundPage.yes' : 'refundPage.no') },
      { label: this.t('order.currency'), value: r.currency }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** UC-PAY-034: "Anular reintegro" with a reason, its version as `If-Match`; the reversal posts on its date or today (BR-JRN-019). */
  protected async voidRefund(r: AdvanceRefundResponse): Promise<void> {
    let saved: AdvanceRefundResponse | null = null;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'purchasing.refundPage.confirm.title',
        message: 'purchasing.refundPage.confirm.message',
        warning: 'purchasing.refundPage.confirm.warning',
        params: { number: r.number, advance: r.advance.number, amount: formatMoney(r.amount), entry: r.entry.number },
        tone: 'warn',
        confirmLabel: 'purchasing.refundPage.confirm.confirm',
        icon: 'block',
        reason: { label: 'purchasing.refundPage.confirm.reason', maxLength: ADVANCE_REASON_LENGTH, singleLine: true },
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: async (reason) => {
          saved = await firstValueFrom(
            this.api.voidAdvanceRefund({ path: { id: r.id }, header: { 'If-Match': `"${r.version}"` } }, { reason: oneLine(reason) })
          );
        }
      })
    );
    if (confirmed && saved) {
      this.toast.success('purchasing.refundPage.done', { number: r.number });
      this.load.set({ state: 'ready', refund: saved });
      return;
    }
    await this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', refund: await firstValueFrom(this.api.getAdvanceRefund({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
