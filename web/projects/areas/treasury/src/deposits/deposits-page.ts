import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { MatButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuContent, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { Router, RouterLink } from '@angular/router';
import type { CashDepositListItem } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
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
import { REASON_LENGTH, idFilterOf, pageOf, reconciliationParams } from '../reconciliation-rules';
import { areaLabel, loadAllBankAccounts } from '../reconciliation/shared';
import { ConfirmDepositDialog, type ConfirmDepositDialogData, type ConfirmDepositResult } from './confirm-deposit-dialog';
import { DEPOSITS_PAGE, DEPOSIT_STATUSES, DEPOSIT_TONE, LATE_DAYS, depositStatusOf } from './deposit-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CashDepositListItem[]; hasNext: boolean };

const SORTS = new Set(['depositDate', '-depositDate', 'amount', '-amount']);

/**
 * "Depósitos en tránsito" (UC-POS-023, slice 14e): the company's cash deposits, those in transit by default and oldest first, with their
 * age in days, session, cashier, slip, amount, intended bank account and state, by state and bank account in the URL
 * (`?estado=&cuenta=&orden=&pagina=`). For `bank.reconcile`: "Confirmar" (UC-POS-021, from a statement's credit line), "Sin acreditar"
 * (A1) and, on a confirmed deposit, "Anular confirmación" (UC-POS-022). A deposit older than [LATE_DAYS] reads as late.
 */
@Component({
  selector: 'bba-deposits-page',
  imports: [
    RouterLink,
    MatButton,
    MatIcon,
    MatMenu,
    MatMenuContent,
    MatMenuItem,
    MatMenuTrigger,
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    ButtonComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'treasury.deposits.title' | translate" [subtitle]="'treasury.deposits.subtitle' | translate" />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select class="narrow" [label]="'treasury.deposits.status' | translate" [control]="status" [options]="statusOptions" />
      <bba-select
        class="account"
        [label]="'treasury.deposits.intended' | translate"
        [control]="account"
        [options]="accountOptions()"
        [emptyLabel]="'treasury.statements.allAccounts' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.deposits.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="local_shipping"
              [title]="'treasury.deposits.emptyTitle' | translate"
              [body]="'treasury.deposits.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="deposits"
            [stickyFirstColumn]="true"
            [label]="'treasury.deposits.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="depositDate" [label]="'treasury.deposits.columns.date' | translate"></th>
                <th scope="col" class="num">{{ 'treasury.deposits.age' | translate }}</th>
                <th scope="col">{{ 'treasury.deposits.slip' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'treasury.deposits.session' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'treasury.deposits.amount' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'treasury.deposits.columns.account' | translate }}</th>
                <th scope="col">{{ 'treasury.deposits.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'treasury.deposits.entry' | translate }}</th>
                @if (canReconcile) {
                  <th scope="col">
                    <span class="sr-only">{{ 'treasury.deposits.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (deposit of $any(load()).items; track deposit.id) {
                <tr [attr.data-slip]="deposit.slipReference" [attr.data-id]="deposit.id">
                  <th scope="row" class="cell-nowrap">{{ date(deposit.depositDate) }}</th>
                  <td class="num cell-nowrap" data-testid="deposit-age">
                    @if (deposit.ageDays === null || deposit.ageDays === undefined) {
                      —
                    } @else {
                      @if (deposit.ageDays > lateDays) {
                        <bba-status-tag tone="warning" [label]="'treasury.deposits.days' | translate: { days: deposit.ageDays }" />
                      } @else {
                        {{ 'treasury.deposits.days' | translate: { days: deposit.ageDays } }}
                      }
                    }
                  </td>
                  <td class="mono cell-nowrap">{{ deposit.slipReference }}</td>
                  <td class="hide-xs">
                    @if (canReadCash) {
                      <a class="link mono cell-nowrap" [routerLink]="['/ventas/caja', deposit.session.id]" [state]="origin.from()">{{
                        deposit.session.number
                      }}</a>
                    } @else {
                      <span class="mono cell-nowrap">{{ deposit.session.number }}</span>
                    }
                    <span class="caption">{{ deposit.session.cashier.name ?? '' }}</span>
                  </td>
                  <td class="num cell-nowrap" data-testid="deposit-amount">{{ money(deposit.amount) }}</td>
                  <td class="hide-sm">{{ deposit.bankAccount?.name ?? '—' }}</td>
                  <td>
                    <bba-status-tag data-testid="deposit-status" [tone]="tone(deposit.status)" [label]="statusLabel(deposit.status)" />
                  </td>
                  <td class="hide-sm mono cell-nowrap" data-testid="deposit-entry">
                    @let entry = deposit.confirmation?.entry ?? deposit.entry;
                    @if (canJournal) {
                      <a class="link" [routerLink]="['/contabilidad/partidas', entry.id]" [state]="origin.from()">{{ entry.number }}</a>
                    } @else {
                      {{ entry.number }}
                    }
                  </td>
                  @if (canReconcile) {
                    <td>
                      <div class="row-actions">
                        @if (deposit.status === 'EN_TRANSITO') {
                          <bba-button
                            variant="text"
                            size="sm"
                            icon="task_alt"
                            data-testid="confirm-deposit"
                            [label]="'treasury.deposits.confirm' | translate"
                            [disabled]="acting.running()"
                            (clicked)="confirmDeposit(deposit, 'credited')"
                          />
                          <bba-info-tip text="treasury.deposits.tip.confirm" [topic]="'treasury.deposits.confirm' | translate" />
                        }
                        @if (deposit.status === 'EN_TRANSITO' || deposit.confirmation?.status === 'REGISTRADA') {
                          <!-- prettier-ignore -->
                          <button
                            type="button"
                            data-testid="deposit-menu"
                            [disabled]="acting.running()"
                            mat-button [matMenuTriggerFor]="rowMenu"
                            [matMenuTriggerData]="{ deposit }"
                            [attr.aria-label]="'treasury.deposits.rowActions' | translate: { slip: deposit.slipReference }"
                          >
                            {{ 'treasury.deposits.moreActions' | translate }}
                            <mat-icon iconPositionEnd aria-hidden="true">expand_more</mat-icon>
                          </button>
                        }
                      </div>
                    </td>
                  }
                </tr>
              }
            </tbody>
          </bba-table>
          <mat-menu #rowMenu="matMenu">
            <ng-template matMenuContent let-deposit="deposit">
              @if (deposit.status === 'EN_TRANSITO') {
                <button type="button" mat-menu-item data-testid="unpaid-deposit" (click)="confirmDeposit(deposit, 'unpaid')">
                  <mat-icon aria-hidden="true">cancel</mat-icon>
                  <span>{{ 'treasury.deposits.unpaid' | translate }}</span>
                </button>
              }
              @if (deposit.confirmation?.status === 'REGISTRADA') {
                <button type="button" mat-menu-item data-testid="void-confirmation" (click)="voidConfirmation(deposit)">
                  <mat-icon aria-hidden="true">block</mat-icon>
                  <span>{{ 'treasury.deposits.voidConfirmation' | translate }}</span>
                </button>
              }
            </ng-template>
          </mat-menu>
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
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 0 13rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
    .row-actions {
      display: flex;
      align-items: center;
      gap: var(--space-1);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class DepositsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly pos = inject(PosApi);
  private readonly tre = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly confirmDialog = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  protected readonly canReconcile = this.session.can('bank.reconcile');
  protected readonly canReadCash = this.session.can('cash.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly origin = inject(OriginNav);
  protected readonly lateDays = LATE_DAYS;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly status = new FormControl<string | null>('EN_TRANSITO');
  protected readonly account = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = DEPOSIT_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  protected readonly acting = new ActionLock();
  private generation = 0;

  protected readonly statusFilter = computed(() => depositStatusOf(this.estado()));
  protected readonly accountFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly sort = computed(() => (SORTS.has(this.orden() ?? '') ? this.orden()! : 'depositDate'));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => this.statusFilter() !== 'EN_TRANSITO' || !!this.accountFilter());

  constructor() {
    effect(() => {
      this.statusFilter();
      this.accountFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    this.status.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value === 'EN_TRANSITO' ? null : value, pagina: null }));
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    void this.loadAccounts();
  }

  protected tone(status: string) {
    return DEPOSIT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return areaLabel(this.translate, `deposits.statusOf.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'depositDate' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue('EN_TRANSITO', { emitEvent: false });
    this.account.setValue(null, { emitEvent: false });
    this.navigate({ estado: null, cuenta: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadAccounts(): Promise<void> {
    if (!this.session.can('bank.read')) return;
    try {
      const accounts = await loadAllBankAccounts(this.tre);
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: account.name })));
    } catch {
      this.accountOptions.set([]);
    }
  }

  /** UC-POS-021 (and A1): the dialog; the list reads again either way, a refusal there may mean the deposit moved. */
  protected confirmDeposit(deposit: CashDepositListItem, mode: 'credited' | 'unpaid'): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<ConfirmDepositDialog, ConfirmDepositDialogData, ConfirmDepositResult>(ConfirmDepositDialog, {
            ...dialogSize('md'),
            data: { mode, deposit },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('treasury.deposits.confirmed', { slip: saved.slip, entry: saved.entry });
      await this.reload();
    });
  }

  /** UC-POS-022: the confirmation voided with a reason; its entry reversed and the deposit back in transit. */
  protected async voidConfirmation(deposit: CashDepositListItem): Promise<void> {
    const confirmation = deposit.confirmation;
    if (!confirmation) return;
    const done = await firstValueFrom(
      this.confirmDialog.confirm({
        title: 'treasury.deposits.void.title',
        message: 'treasury.deposits.void.message',
        warning: 'treasury.deposits.void.warning',
        params: { slip: deposit.slipReference, entry: confirmation.entry.number },
        tone: 'warn',
        confirmLabel: 'treasury.deposits.void.confirm',
        icon: 'block',
        reason: { label: 'treasury.deposits.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        action: (reason) =>
          firstValueFrom(
            this.pos.voidCashDepositConfirmation(
              { path: { id: confirmation.id }, header: { 'If-Match': `"${confirmation.version}"` } },
              { reason: reason.trim() }
            )
          ),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.deposits.void.done', { slip: deposit.slipReference });
    else await this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const account = this.accountFilter();
      const answer = await firstValueFrom(
        this.pos.listCashDeposits({
          query: {
            status: [this.statusFilter()],
            ...(account ? { bankAccountId: account } : {}),
            sort: this.sort(),
            page: this.page(),
            size: DEPOSITS_PAGE
          }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
