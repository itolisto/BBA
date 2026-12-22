import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { CashShortageBalanceResponse, CashShortageRepaymentResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REPAYMENT_REASON_LENGTH, REPAYMENT_TONE, repayableCashiers, repaymentVoidBar } from '../repayment-rules';
import { myOpenSessions } from './cash-choices';
import { RepaymentDialog, type RepaymentDialogData } from './repayment-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: T[] };

/** UC-POS-018 answers at most 200 a page; the page shows the latest repayments. */
const PAGE_SIZE = 50;

/**
 * "Faltantes de cajeros" (slice 15b stage 5, D5; UC-POS-017..020, BR-POS-014): what each cashier owes for the shortages a reviewer
 * put on them (UC-POS-020, "Solo con saldo" by default) and the latest repayments (UC-POS-018). A holder of `cash.read` and
 * `cash.operate` records a repayment ("Registrar reintegro", into their own open session) and voids one with a reason, never their
 * own nor one they owe (the button disabled with the reason why). With `cash.operate` alone a cashier sees their own row and
 * repayments only (the API decides).
 */
@Component({
  selector: 'bba-shortages-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    PageHeaderComponent,
    ReasonComponent,
    SpinnerComponent,
    StatusTagComponent,
    SwitchComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.shortages.title' | translate" [subtitle]="'sales.shortages.intro' | translate">
      @if (canSupervise) {
        <div actions>
          <bba-reason data-testid="record-block" [text]="recordBlock()" />
          <bba-button
            variant="filled"
            icon="payments"
            data-testid="new-repayment"
            [label]="'sales.shortages.record.open' | translate"
            [disabled]="recordBlock() !== null || recordLock.running()"
            (clicked)="record(null)"
          />
        </div>
      }
    </bba-page-header>

    @if (noSession()) {
      <div class="no-session" data-testid="shortages-no-session">
        <bba-banner tone="warning">{{ 'sales.shortages.record.noSession' | translate }}</bba-banner>
        <bba-button
          variant="outlined"
          icon="point_of_sale"
          [label]="'sales.shortages.record.goToDesk' | translate"
          (clicked)="goToDesk()"
        />
      </div>
    }

    <section class="section" aria-labelledby="balances-title">
      <div class="section-head">
        <h2 id="balances-title" class="text-subheading">{{ 'sales.shortages.balances' | translate }}</h2>
        <bba-switch data-testid="owing-filter" [label]="'sales.shortages.owingOnly' | translate" [control]="owing" />
      </div>
      @switch (balances().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.shortages.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(balances()).error" (retry)="loadBalances()" />
        }
        @default {
          @if (balanceItems().length === 0) {
            <bba-empty-state icon="savings" data-testid="balances-empty" [title]="'sales.shortages.balancesEmpty' | translate" />
          } @else {
            <bba-table data-testid="shortage-balances" [label]="'sales.shortages.balances' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.shortages.cashier' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'sales.shortages.count' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.shortages.shortages' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'sales.shortages.repaid' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.shortages.balance' | translate }}</th>
                  @if (canSupervise) {
                    <th scope="col">
                      <span class="sr-only">{{ 'sales.shortages.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of balanceItems(); track row.cashier.id) {
                  <tr [attr.data-cashier]="row.cashier.id">
                    <th scope="row">
                      <a
                        class="link"
                        [routerLink]="['/ventas/caja/sesiones']"
                        [queryParams]="{ cargo: 'CASHIER', cajero: row.cashier.id }"
                        [state]="origin.from()"
                        >{{ row.cashier.name ?? '—' }}</a
                      >
                    </th>
                    <td class="num hide-sm">{{ row.shortageCount }}</td>
                    <td class="num">Q {{ money(row.shortages) }}</td>
                    <td class="num hide-sm">Q {{ money(row.repayments) }}</td>
                    <td class="num strong" data-testid="balance-cell">Q {{ money(row.balance) }}</td>
                    @if (canSupervise) {
                      <td class="actions">
                        @if (row.balance > 0 && row.cashier.id !== me()) {
                          <bba-button
                            variant="outlined"
                            size="sm"
                            icon="payments"
                            data-testid="repay-cashier"
                            [label]="'sales.shortages.record.short' | translate"
                            [disabled]="noSession() || recordLock.running()"
                            (clicked)="record(row.cashier.id)"
                          />
                        }
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
            <p class="text-secondary note" data-testid="balances-note">{{ 'sales.shortages.balancesNote' | translate }}</p>
          }
        }
      }
    </section>

    <section class="section" aria-labelledby="repayments-title">
      <h2 id="repayments-title" class="text-subheading">{{ 'sales.shortages.repayments' | translate }}</h2>
      @switch (repayments().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.shortages.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(repayments()).error" (retry)="loadRepayments()" />
        }
        @default {
          @if (repaymentItems().length === 0) {
            <bba-empty-state icon="receipt_long" data-testid="repayments-empty" [title]="'sales.shortages.repaymentsEmpty' | translate" />
          } @else {
            <bba-table data-testid="shortage-repayments" [stickyFirstColumn]="true" [label]="'sales.shortages.repayments' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.shortages.number' | translate }}</th>
                  <th scope="col">{{ 'sales.shortages.date' | translate }}</th>
                  <th scope="col">{{ 'sales.shortages.cashier' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'sales.shortages.session' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.shortages.amount' | translate }}</th>
                  <th scope="col">{{ 'sales.shortages.status' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'sales.shortages.entry' | translate }}</th>
                  @if (canSupervise) {
                    <th scope="col">
                      <span class="sr-only">{{ 'sales.shortages.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (repayment of repaymentItems(); track repayment.id) {
                  <tr [attr.data-number]="repayment.number">
                    <th scope="row" class="mono cell-nowrap">{{ repayment.number }}</th>
                    <td class="cell-nowrap">{{ date(repayment.repaymentDate) }}</td>
                    <td>{{ repayment.cashier.name ?? '—' }}</td>
                    <td class="hide-sm">
                      <a class="mono link" [routerLink]="['/ventas/caja', repayment.session.id]" [state]="origin.from()">{{
                        repayment.session.number
                      }}</a>
                    </td>
                    <td class="num">Q {{ money(repayment.amount) }}</td>
                    <td>
                      <bba-status-tag
                        data-testid="repayment-status"
                        [tone]="tone[repayment.status]"
                        [label]="'sales.shortages.statuses.' + repayment.status | translate"
                      />
                    </td>
                    <td class="hide-sm mono">
                      @if (canJournal) {
                        <a class="link" [routerLink]="['/contabilidad/partidas', repayment.entry.id]">{{ repayment.entry.number }}</a>
                      } @else {
                        {{ repayment.entry.number }}
                      }
                      @if (repayment.reversal; as reversal) {
                        <span class="caption text-secondary">{{ reversal.number }}</span>
                      }
                    </td>
                    @if (canSupervise) {
                      <td class="actions">
                        @if (repayment.status === 'REGISTRADO') {
                          <bba-button
                            variant="text"
                            size="sm"
                            icon="block"
                            data-testid="void-repayment"
                            [label]="'sales.shortages.void.open' | translate"
                            [disabled]="voidBar(repayment) !== null || recordLock.running()"
                            (clicked)="voidRepayment(repayment)"
                          />
                          @if (voidBar(repayment); as bar) {
                            <span class="caption text-secondary" data-testid="void-repayment-barred">{{
                              'sales.shortages.void.bar.' + bar | translate
                            }}</span>
                          }
                        }
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
            @if (hasMore()) {
              <p class="text-secondary note">{{ 'sales.shortages.more' | translate: { size: pageSize } }}</p>
            }
          }
        }
      }
    </section>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-5);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .section-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    h2 {
      margin: 0;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .strong {
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .actions {
      text-align: end;
    }
    .no-session {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .no-session bba-banner {
      flex: 1 1 20rem;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class ShortagesPage implements OnInit {
  private readonly api = inject(PosApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly store = inject(SessionStore);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  protected readonly canSupervise = this.store.can('cash.read') && this.store.can('cash.operate');
  protected readonly canJournal = this.store.can('journal.read');
  protected readonly me = computed(() => this.store.me()?.user.id ?? null);
  protected readonly tone = REPAYMENT_TONE;
  protected readonly pageSize = PAGE_SIZE;

  /** UC-POS-020's `owing`: on by default, only the cashiers who owe something now. */
  protected readonly owing = new FormControl(true, { nonNullable: true });
  protected readonly balances = signal<Load<CashShortageBalanceResponse>>({ state: 'loading' });
  protected readonly balanceItems = signal<CashShortageBalanceResponse[]>([]);
  protected readonly repayments = signal<Load<CashShortageRepaymentResponse>>({ state: 'loading' });
  protected readonly repaymentItems = signal<CashShortageRepaymentResponse[]>([]);
  protected readonly hasMore = signal(false);
  /** The cashiers a repayment may be recorded for now: those who owe, never the reader. */
  protected readonly repayable = computed(() => repayableCashiers(this.balanceItems(), this.me()));
  /** SALES-07: a repayment is received into the recorder's own open session; `null` until the page knows. */
  private readonly ownSessions = signal<number | null>(null);
  protected readonly noSession = computed(() => this.canSupervise && this.ownSessions() === 0);

  /** "Registrar reintegro", from the press until the balances and the list are read again (GEN-10). */
  protected readonly recordLock = new ActionLock();
  /** The reason "Registrar reintegro" is unavailable, said beside it (UX-1). */
  protected readonly recordBlock = computed(() =>
    this.noSession()
      ? 'sales.shortages.record.blockNoSession'
      : this.balances().state === 'ready' && this.repayable().length === 0
        ? 'sales.shortages.record.blockNobody'
        : null
  );

  ngOnInit(): void {
    this.owing.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => void this.loadBalances());
    void this.loadBalances();
    void this.loadRepayments();
    if (this.canSupervise) void this.loadOwnSessions();
  }

  private async loadOwnSessions(): Promise<void> {
    try {
      this.ownSessions.set((await myOpenSessions(this.api)).length);
    } catch {
      // Unknown: the buttons stay offered and the dialog says what is missing.
      this.ownSessions.set(null);
    }
  }

  protected goToDesk(): void {
    void this.router.navigate(['/ventas/caja']);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected voidBar(repayment: CashShortageRepaymentResponse): 'AUTHOR' | 'DEBTOR' | null {
    return repaymentVoidBar(repayment, this.me());
  }

  protected async loadBalances(): Promise<void> {
    this.balances.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listCashShortageBalances({ query: { owing: this.owing.value } }));
      this.balanceItems.set(answer.items);
      this.balances.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.balances.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadRepayments(): Promise<void> {
    this.repayments.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listCashShortageRepayments({ query: { size: PAGE_SIZE } }));
      this.repaymentItems.set(answer.items);
      this.hasMore.set(answer.page.hasNext);
      this.repayments.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.repayments.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async record(cashierId: string | null): Promise<void> {
    await runFromTrigger(this.recordLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<RepaymentDialog, RepaymentDialogData, CashShortageRepaymentResponse>(RepaymentDialog, {
            ...dialogSize('md'),
            data: { cashiers: this.repayable(), cashierId },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('sales.shortages.record.done', { number: saved.number, amount: formatMoney(saved.amount) });
      await Promise.all([this.loadBalances(), this.loadRepayments()]);
    });
  }

  protected async voidRepayment(repayment: CashShortageRepaymentResponse): Promise<void> {
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'sales.shortages.void.title',
        message: 'sales.shortages.void.message',
        params: { number: repayment.number, amount: formatMoney(repayment.amount), cashier: repayment.cashier.name ?? '—' },
        tone: 'warn',
        confirmLabel: 'sales.shortages.void.confirm',
        icon: 'block',
        reason: { label: 'sales.shortages.void.reason', maxLength: REPAYMENT_REASON_LENGTH, singleLine: true },
        action: (reason) =>
          this.api.voidCashShortageRepayment(
            { path: { id: repayment.id }, header: { 'If-Match': `"${repayment.version}"` } },
            { reason: reason.trim() }
          ),
        refresh: () => Promise.all([this.loadBalances(), this.loadRepayments()])
      })
    );
    if (!confirmed) return;
    this.toast.success('sales.shortages.void.done', { number: repayment.number });
  }
}
