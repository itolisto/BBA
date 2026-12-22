import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashFundResponse, PettyCashVoucherResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FundDialog } from './fund-dialog';
import { FUND_TONE, VOUCHER_TONE, closeBlock, fundActionsOf, fundLacks, moneyParams } from './fund-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; fund: PettyCashFundResponse };
type Vouchers =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PettyCashVoucherResponse[]; hasNext: boolean };

/** The latest vouchers the page shows; the rest are on "Comprobantes de caja chica" filtered by the fund. */
const RECENT = 15;

/**
 * A petty-cash fund's page (UC-TRE-033): what it should hold, what the ledger says it holds, what is waiting to be replenished and
 * its latest vouchers (read-only; purchasing's pages record and discard them). For `petty_cash.configure`, "Editar" and "Cerrar
 * fondo" (UC-TRE-035: a fund closes at a ledger balance of 0 with no open voucher, and closed is final); each sends the version on
 * screen as `If-Match`. "Nuevo comprobante" (the custodian's, UC-PAY-065), "Reponer" (the expense report that closes the open
 * vouchers, UC-PAY-043) and "Restituir" (a payment to the custodian with a fund line, UC-PAY-008) lead to purchasing's forms.
 */
@Component({
  selector: 'bba-petty-cash-fund-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    InfoTipComponent,
    ReasonComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.fundPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'treasury.funds.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (fund(); as f) {
          <bba-page-header [title]="f.name" [subtitle]="f.branch.name + ' · ' + f.custodian.name" [back]="back">
            <div meta>
              <bba-status-tag data-testid="fund-status" [tone]="tone(f.status)" [label]="'treasury.fundStatus.' + f.status | translate" />
            </div>
          </bba-page-header>

          @if (f.status === 'CERRADO') {
            <bba-banner tone="info" data-testid="closed-note">{{ 'treasury.fundPage.closedNote' | translate }}</bba-banner>
          }
          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="action-failure">{{ failure.key | translate: failure.params }}</bba-banner>
          }

          @if (actions().record || actions().replenish || actions().restore || actions().edit) {
            <div class="actions" data-testid="fund-actions">
              @if (actions().record) {
                <bba-button
                  variant="filled"
                  icon="add"
                  data-testid="new-voucher"
                  [disabled]="recordBlock() !== null"
                  [label]="'treasury.fundPage.newVoucher' | translate"
                  (clicked)="newVoucher()"
                />
              }
              @if (actions().replenish) {
                <bba-button
                  variant="outlined"
                  icon="receipt_long"
                  data-testid="replenish"
                  [label]="'treasury.fundPage.replenish' | translate"
                  (clicked)="replenish()"
                />
              }
              @if (actions().restore) {
                <bba-button
                  variant="outlined"
                  icon="payments"
                  data-testid="restore"
                  [label]="'treasury.fundPage.restore' | translate"
                  (clicked)="restore()"
                />
              }
              @if (actions().edit) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit-fund"
                  [label]="'treasury.fundPage.edit' | translate"
                  [disabled]="acting.running()"
                  (clicked)="edit()"
                />
              }
              @if (actions().close) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="lock"
                  data-testid="close-fund"
                  [label]="'treasury.fundPage.close' | translate"
                  [disabled]="block() !== null || acting.running()"
                  (clicked)="closeFund()"
                />
              }
            </div>
            @if (actions().record && recordBlock(); as why) {
              <bba-reason data-testid="record-block" [text]="why" [params]="{ custodian: f.custodian.name }" />
            }
            @if (actions().close && block(); as why) {
              <bba-reason data-testid="close-block" [text]="'treasury.fundPage.closeBlock.' + why" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'treasury.fundPage.data' | translate">
              <bba-key-value data-testid="fund-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'treasury.fundPage.position' | translate">
              <div class="position" data-testid="fund-position">
                <div>
                  <span class="text-caption text-secondary"
                    >{{ 'treasury.funds.balance' | translate }}
                    <bba-info-tip text="treasury.fundPage.tip.balance" [topic]="'treasury.funds.balance' | translate"
                  /></span>
                  <span class="amount" data-testid="fund-ledger-balance">{{ money(f.ledgerBalance) }}</span>
                </div>
                <div>
                  <span class="text-caption text-secondary"
                    >{{ 'treasury.funds.openVouchers' | translate }}
                    <bba-info-tip text="treasury.fundPage.tip.open" [topic]="'treasury.funds.openVouchers' | translate"
                  /></span>
                  <span class="amount" data-testid="fund-open-vouchers">{{ money(f.openVouchers) }}</span>
                </div>
                <div>
                  <span class="text-caption text-secondary"
                    >{{ 'treasury.fundPage.lacks' | translate }}
                    <bba-info-tip text="treasury.fundPage.tip.lacks" [topic]="'treasury.fundPage.lacks' | translate"
                  /></span>
                  <span class="amount" data-testid="fund-lacks">{{ money(lacks()) }}</span>
                </div>
              </div>
              <p class="text-secondary note">{{ 'treasury.fundPage.positionNote' | translate }}</p>
            </bba-card>
          </div>

          <bba-card [heading]="'treasury.fundPage.vouchers' | translate">
            @switch (vouchers().state) {
              @case ('loading') {
                <bba-spinner [label]="'treasury.fundPage.vouchersLoading' | translate" />
              }
              @case ('error') {
                <bba-error-state [error]="$any(vouchers()).error" (retry)="loadVouchers()" />
              }
              @default {
                @if ($any(vouchers()).items.length === 0) {
                  <bba-empty-state
                    icon="receipt"
                    [title]="'treasury.fundPage.vouchersEmptyTitle' | translate"
                    [body]="'treasury.fundPage.vouchersEmptyBody' | translate"
                  />
                } @else {
                  <bba-table data-testid="fund-vouchers" [label]="'treasury.fundPage.vouchers' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'treasury.fundPage.voucherNo' | translate }}</th>
                        <th scope="col">{{ 'treasury.fundPage.voucherDate' | translate }}</th>
                        <th scope="col">{{ 'treasury.fundPage.voucherRef' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'treasury.fundPage.voucherDescription' | translate }}</th>
                        <th scope="col" class="num">{{ 'treasury.fundPage.voucherAmount' | translate }}</th>
                        <th scope="col">{{ 'treasury.funds.statusColumn' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (v of $any(vouchers()).items; track v.id) {
                        <tr [attr.data-id]="v.id">
                          <th scope="row">
                            @if (canVouchers) {
                              <a
                                class="link"
                                data-testid="voucher-link"
                                [routerLink]="['/compras/comprobantes-caja-chica', v.id]"
                                [state]="origin.from()"
                                >{{ v.voucherNo }}</a
                              >
                            } @else {
                              {{ v.voucherNo }}
                            }
                          </th>
                          <td class="cell-nowrap">{{ date(v.voucherDate) }}</td>
                          <td>{{ v.documentRef }}</td>
                          <td class="hide-sm">{{ v.description }}</td>
                          <td class="num cell-nowrap">{{ money(v.amount) }}</td>
                          <td>
                            <bba-status-tag
                              data-testid="voucher-status"
                              [tone]="voucherTone(v.status)"
                              [label]="'treasury.voucherStatus.' + v.status | translate"
                            />
                          </td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                  @if ($any(vouchers()).hasNext && canVouchers) {
                    <bba-button
                      variant="text"
                      icon="list_alt"
                      data-testid="all-vouchers"
                      [label]="'treasury.fundPage.allVouchers' | translate"
                      (clicked)="allVouchers()"
                    />
                  }
                }
              }
            }
          </bba-card>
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
      grid-template-columns: repeat(auto-fit, minmax(18rem, 1fr));
      gap: var(--space-4);
    }
    .position {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-6);
    }
    .position > div {
      display: flex;
      flex-direction: column;
    }
    .amount {
      font-size: var(--font-size-title);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
  `
})
export class PettyCashFundPage {
  readonly id = input.required<string>();

  private readonly api = inject(TreApi);
  private readonly pay = inject(PayApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the fund list on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/tesoreria/cajas-chicas',
    label: this.translate.instant('treasury.funds.title') as string
  });

  protected readonly canVouchers = this.session.can('petty_cash.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly vouchers = signal<Vouchers>({ state: 'loading' });
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly acting = new ActionLock();
  private generation = 0;

  protected readonly fund = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.fund : null;
  });
  protected readonly actions = computed(() => {
    const fund = this.fund();
    return fund
      ? fundActionsOf(fund, (code) => this.session.can(code))
      : { edit: false, close: false, record: false, replenish: false, restore: false };
  });
  /** UX-24: "Nuevo comprobante" is the fund's custodian's alone (UC-PAY-065 E3); anyone else sees it disabled, with the reason. */
  protected readonly recordBlock = computed<string | null>(() => {
    const fund = this.fund();
    if (!fund) return null;
    return fund.custodian.id === this.session.me()?.user.id ? null : 'treasury.fundPage.notCustodian';
  });
  protected readonly block = computed(() => {
    const fund = this.fund();
    return fund ? closeBlock(fund) : null;
  });
  protected readonly lacks = computed(() => {
    const fund = this.fund();
    return fund ? fundLacks(fund) : 0;
  });
  protected readonly data = computed<KeyValueItem[]>(() => {
    const f = this.fund();
    if (!f) return [];
    return [
      { label: this.t('funds.name'), value: f.name },
      { label: this.t('funds.account'), value: `${f.account.code} ${f.account.name}`, mono: true },
      { label: this.t('funds.branch'), value: f.branch.name },
      { label: this.t('funds.custodian'), value: f.custodian.name },
      { label: this.t('funds.amount'), value: `Q ${this.money(f.amount)}` }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: string) {
    return FUND_TONE[status as keyof typeof FUND_TONE] ?? 'neutral';
  }

  protected voucherTone(status: string) {
    return VOUCHER_TONE[status] ?? 'neutral';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected newVoucher(): void {
    void this.router.navigate(['/compras/comprobantes-caja-chica/nuevo'], { queryParams: { fondo: this.id() }, state: this.origin.from() });
  }

  protected replenish(): void {
    void this.router.navigate(['/compras/liquidaciones/caja-chica'], { queryParams: { fondo: this.id() }, state: this.origin.from() });
  }

  protected restore(): void {
    void this.router.navigate(['/compras/pagos-empleados/restituir'], { queryParams: { fondo: this.id() }, state: this.origin.from() });
  }

  protected allVouchers(): void {
    void this.router.navigate(['/compras/comprobantes-caja-chica'], { queryParams: { fondo: this.id() }, state: this.origin.from() });
  }

  /** UC-TRE-035: the dialog changes the name, the custodian or the amount with the version on screen. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const fund = this.fund()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<FundDialog, { fund: PettyCashFundResponse }, PettyCashFundResponse>(FundDialog, {
            ...dialogSize('md'),
            autoFocus: 'first-tabbable',
            data: { fund }
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.fundPage.done.saved');
      await this.reload();
    });
  }

  /** UC-TRE-035 A1: closed is final; the API refuses a balance or an open document (E5, E6). */
  protected async closeFund(): Promise<void> {
    this.failure.set(null);
    const f = this.fund()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.fundPage.confirm.close.title',
        message: 'treasury.fundPage.confirm.close.message',
        warning: 'treasury.fundPage.confirm.close.warning',
        params: { name: f.name },
        tone: 'warn',
        confirmLabel: 'treasury.fundPage.confirm.close.confirm',
        icon: 'lock',
        errorParams: (error) => moneyParams(error.params),
        action: () =>
          firstValueFrom(
            this.api.updatePettyCashFund({ path: { id: f.id }, header: { 'If-Match': `"${f.version}"` } }, { status: 'CERRADO' })
          ),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.fundPage.done.closed');
    else await this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const fund = await firstValueFrom(this.api.getPettyCashFund({ path: { id: this.id() } }));
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', fund });
      void this.loadVouchers();
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadVouchers(): Promise<void> {
    if (!this.canVouchers) {
      this.vouchers.set({ state: 'ready', items: [], hasNext: false });
      return;
    }
    this.vouchers.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.pay.listPettyCashVouchers({ query: { fundId: this.id(), sort: '-voucherDate', page: 1, size: RECENT } })
      );
      this.vouchers.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      this.vouchers.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
