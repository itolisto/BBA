import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashVoucherResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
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
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { BudgetHintComponent, type HintInput, budgetHints } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';
import { confirmAndRun, shapedParams } from '../doc-actions';
import { VOUCHER_REASON_LENGTH, VOUCHER_TONE, type VoucherStatus, voucherActionsOf } from './petty-cash-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; voucher: PettyCashVoucherResponse };

/**
 * A petty-cash voucher's page (UC-PAY-067): its document and the account, branch and dimensions it is charged to, the fund it
 * belongs to, the report that holds it while it is being replenished and, once discarded, who did it and why. "Descartar" (UC-PAY-066)
 * is the fund's custodian's, for a voucher still open, with a required reason and the version on screen as `If-Match`; a `412`
 * reloads the page so nothing is overwritten.
 */
@Component({
  selector: 'bba-petty-cash-voucher-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    BudgetHintComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.voucherPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.vouchers.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (voucher(); as v) {
          <bba-page-header
            [back]="backTo"
            [title]="'purchasing.voucherPage.title' | translate: { n: v.voucherNo, fund: v.fund.name }"
            [subtitle]="v.documentRef + ' · ' + date(v.voucherDate)"
          >
            <div meta>
              <bba-status-tag data-testid="voucher-status" [tone]="tone(v.status)" [label]="statusLabel(v.status)" />
            </div>
          </bba-page-header>

          @if (actions().discard.show) {
            <div class="actions" data-testid="voucher-actions">
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="discard-voucher"
                [label]="'purchasing.voucherPage.discard' | translate"
                (clicked)="discard(v)"
              />
            </div>
          }

          @if (v.status === 'DESCARTADO') {
            <bba-banner tone="info" data-testid="discarded-note">{{
              'purchasing.voucherPage.discardedNote'
                | translate: { by: v.discardedBy?.name ?? '', when: instant(v.discardedAt), reason: v.discardReason ?? '' }
            }}</bba-banner>
          }
          @if (v.report; as report) {
            <bba-banner tone="info" data-testid="voucher-report">
              {{ 'purchasing.voucherPage.inReport' | translate: { number: report.number } }}
              @if (canReports) {
                <a
                  class="link"
                  data-testid="voucher-report-link"
                  [routerLink]="['/compras/liquidaciones', report.id]"
                  [state]="origin.from()"
                  >{{ 'purchasing.voucherPage.openReport' | translate }}</a
                >
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.voucherPage.data' | translate">
              <bba-key-value data-testid="voucher-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'purchasing.voucherPage.charge' | translate">
              <bba-key-value data-testid="voucher-charge" [items]="charge()" />
              <bba-budget-hint [hint]="hints().get(0)" />
              @if (hints().get(0)?.warning) {
                <p class="text-secondary note" data-testid="budget-consequence">{{ 'purchasing.voucherPage.budgetNote' | translate }}</p>
              }
            </bba-card>
          </div>
        }
      }
    }
  `,
  styles: `
    .note {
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
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(18rem, 1fr));
      gap: var(--space-4);
    }
    .link {
      margin-inline-start: var(--space-2);
    }
  `
})
export class PettyCashVoucherPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/comprobantes-caja-chica',
    label: this.translate.instant('purchasing.vouchers.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  protected readonly canReports = this.session.can('advance.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  protected readonly voucher = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.voucher : null;
  });
  /**
   * BR-REP-034 (UC-PAY-067 A1): while no fund report has posted the voucher, its one line's own cell (the account and dimensions
   * it is charged to) and amount in the voucher date's month, with the voucher's own reservations left out.
   */
  private readonly hintInput = computed<HintInput | null>(() => {
    const v = this.voucher();
    if (!v || (v.status !== 'ABIERTO' && v.status !== 'EN_REPOSICION')) return null;
    return {
      date: v.voucherDate,
      document: { type: 'PETTY_CASH_VOUCHER', id: v.id },
      lines: [
        {
          amount: v.amount,
          cell: { accountId: v.account.id, costCenterId: v.costCenter?.id ?? null, businessLineId: v.businessLine?.id ?? null }
        }
      ]
    };
  });
  protected readonly hints = budgetHints(() => this.hintInput());
  protected readonly actions = computed(() => {
    const voucher = this.voucher();
    return voucherActionsOf(voucher ?? { status: 'DESCARTADO' }, (code) => this.session.can(code));
  });
  protected readonly data = computed<KeyValueItem[]>(() => {
    const v = this.voucher();
    if (!v) return [];
    return [
      { label: this.t('voucher.fund'), value: v.fund.name },
      { label: this.t('voucher.date'), value: formatDate(v.voucherDate) },
      { label: this.t('voucher.documentKind'), value: this.t(`voucherKind.${v.documentKind}`) },
      { label: this.t('voucher.documentRef'), value: v.documentRef, mono: true },
      { label: this.t('voucher.issuer'), value: v.issuerName ?? null },
      { label: this.t('voucher.issuerNit'), value: v.issuerNit ?? null, mono: true },
      { label: this.t('voucher.description'), value: v.description },
      { label: this.t('voucher.amount'), value: `Q ${formatMoney(v.amount)}` }
    ];
  });
  protected readonly charge = computed<KeyValueItem[]>(() => {
    const v = this.voucher();
    if (!v) return [];
    return [
      { label: this.t('voucher.account'), value: `${v.account.code} ${v.account.name}`, mono: true },
      { label: this.t('voucher.branch'), value: v.branch.name },
      { label: this.t('voucher.costCenter'), value: v.costCenter?.name ?? null },
      { label: this.t('voucher.businessLine'), value: v.businessLine?.name ?? null },
      { label: this.t('voucher.project'), value: v.project?.name ?? null }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: VoucherStatus) {
    return VOUCHER_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    const key = `purchasing.voucherStatus.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const voucher = await firstValueFrom(this.api.getPettyCashVoucher({ path: { id: this.id() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', voucher });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-066: a required reason; only an open voucher, only by the fund's custodian (the API decides). */
  protected async discard(v: PettyCashVoucherResponse): Promise<void> {
    const answer = await confirmAndRun(
      this.confirm,
      {
        title: 'purchasing.voucherPage.confirm.discard.title',
        message: 'purchasing.voucherPage.confirm.discard.message',
        params: { n: v.voucherNo, fund: v.fund.name, amount: formatMoney(v.amount) },
        tone: 'warn',
        confirmLabel: 'purchasing.voucherPage.confirm.discard.confirm',
        icon: 'block',
        reason: { label: 'purchasing.voucherPage.confirm.discard.reason', maxLength: VOUCHER_REASON_LENGTH },
        action: (reason) =>
          this.api.discardPettyCashVoucher({ path: { id: v.id }, header: { 'If-Match': `"${v.version}"` } }, { reason: reason.trim() }),
        refresh: () => this.reload()
      },
      (error) => shapedParams(error, ['available', 'amount', 'total'])
    );
    if (answer.saved) {
      this.toast.success('purchasing.voucherPage.done.discarded');
      this.load.set({ state: 'ready', voucher: answer.saved });
    } else {
      await this.reload();
    }
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
