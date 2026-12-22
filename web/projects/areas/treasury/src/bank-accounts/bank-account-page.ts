import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, BankMovementResponse, BankStatementResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  InfoTipComponent,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadBankBalances } from '../bank-balances';
import { bankFieldErrorKey } from '../bank-rules';
import { MOVEMENT_TONE, type MovementStatus, bankBalance, sideOf } from '../movement-rules';
import { STATEMENT_TONE, type StatementStatus } from '../reconciliation-rules';
import { periodText } from '../reconciliation/shared';
import { MovementDialog, type MovementDialogData } from '../movements/movement-dialog';
import { BankAccountDialog, type BankAccountDialogData } from './bank-account-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; account: BankAccountResponse };
type Movements =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: BankMovementResponse[]; hasNext: boolean };
type Statements = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: BankStatementResponse[] };

/** The latest months the page shows of the account's reconciliation; the rest are on "Conciliación bancaria" filtered by it. */
const RECENT_STATEMENTS = 6;

/** The latest movements the page shows; the rest are on the list filtered by the account. */
const RECENT = 10;

/**
 * A bank account's page (UC-TRE-002): its data and the ledger account its movements are posted to, with its balance and "Ver libro
 * mayor" for who holds `report.read` (the balance is that account's, read from the trial balance at level 6 for this year, UC-FIN-001;
 * its whole ledger is UC-FIN-003); its latest bank movements (UC-TRE-005 filtered by the account) with a link to the full list, and
 * "Registrar movimiento" (UC-TRE-007) for who holds `bank_movement.create` while it is active; "Ver pagos" to the supplier payments
 * made from it (UC-PAY-006 filtered by the account) for who holds `payment.read`, which post to its ledger account (6c-2). "Editar" (UC-TRE-004) and
 * "Desactivar" / "Activar" (UC-TRE-004 A2, BR-TRE-003) for who holds `bank_account.update`; each sends the version on screen as
 * `If-Match` itself, so it never applies to data the user did not see.
 */
@Component({
  selector: 'bba-bank-account-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    InfoTipComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TableComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'treasury.list.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (account(); as a) {
          <bba-page-header [title]="a.name" [subtitle]="a.bankName + ' · ' + a.accountNumber" [back]="back">
            <div meta>
              <bba-status-tag
                data-testid="bank-account-state"
                [tone]="a.active ? 'success' : 'neutral'"
                [label]="(a.active ? 'treasury.state.active' : 'treasury.state.inactive') | translate"
              />
            </div>
          </bba-page-header>

          @if (!a.active) {
            <bba-banner tone="info" data-testid="inactive-note">{{ 'treasury.page.inactiveNote' | translate }}</bba-banner>
          }
          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="action-failure">{{ failure.key | translate: failure.params }}</bba-banner>
          }

          @if ((canRecord && a.active) || canUpdate) {
            <div class="actions">
              @if (canRecord && a.active) {
                <bba-button
                  variant="filled"
                  icon="add"
                  data-testid="record-movement"
                  [label]="'treasury.movements.record' | translate"
                  [disabled]="acting.running() || activating()"
                  (clicked)="record()"
                />
              }
              @if (canUpdate) {
                <div class="actions group" data-testid="bank-account-actions">
                  <bba-button
                    variant="outlined"
                    icon="edit"
                    data-testid="edit"
                    [label]="'treasury.page.edit' | translate"
                    [disabled]="acting.running() || activating()"
                    (clicked)="edit()"
                  />
                  @if (a.active) {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="block"
                      data-testid="deactivate"
                      [label]="'treasury.page.deactivate' | translate"
                      [disabled]="acting.running()"
                      (clicked)="deactivate()"
                    />
                  } @else {
                    <bba-button
                      variant="outlined"
                      icon="restart_alt"
                      data-testid="activate"
                      [label]="'treasury.page.activate' | translate"
                      [loading]="activating()"
                      [disabled]="acting.running()"
                      (clicked)="activate()"
                    />
                  }
                </div>
              }
            </div>
          }

          <div class="sections">
            <bba-card [heading]="'treasury.page.data' | translate">
              <bba-key-value data-testid="bank-account-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'treasury.page.ledger' | translate">
              <div class="ledger">
                <bba-key-value data-testid="ledger-account" [items]="ledger()" />
                @if (canReport) {
                  <div class="balance" data-testid="bank-balance">
                    <span class="text-caption text-secondary"
                      >{{ 'treasury.page.balance' | translate }}
                      <bba-info-tip text="treasury.fields.balanceTip" [topic]="'treasury.page.balance' | translate"
                    /></span>
                    <span class="amount">{{ balanceText() }}</span>
                  </div>
                }
                <p class="text-secondary note">{{ 'treasury.page.ledgerNote' | translate }}</p>
                @if (canReport || canPayments) {
                  <div class="actions">
                    @if (canReport) {
                      <bba-button
                        variant="outlined"
                        icon="menu_book"
                        data-testid="open-ledger"
                        [label]="'treasury.page.openLedger' | translate"
                        (clicked)="openLedger()"
                      />
                    }
                    @if (canPayments) {
                      <!-- UC-TRE-002 (6c-2): the supplier payments made from this account (UC-PAY-006 with the bank account). -->
                      <bba-button
                        variant="text"
                        icon="paid"
                        data-testid="open-payments"
                        [label]="'treasury.page.openPayments' | translate"
                        (clicked)="openPayments()"
                      />
                    }
                  </div>
                }
              </div>
            </bba-card>
          </div>

          <bba-card [heading]="'treasury.page.movements' | translate">
            <div class="movements">
              @switch (movements().state) {
                @case ('loading') {
                  <bba-spinner [label]="'treasury.movements.loading' | translate" />
                }
                @case ('error') {
                  <bba-error-state [error]="$any(movements()).error" (retry)="loadMovements()" />
                }
                @default {
                  @if ($any(movements()).items.length === 0) {
                    <p class="text-secondary note" data-testid="no-movements">{{ 'treasury.page.noMovements' | translate }}</p>
                  } @else {
                    <bba-table data-testid="account-movements" [label]="'treasury.page.movements' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'treasury.movement.date' | translate }}</th>
                          <th scope="col" class="kind-col">{{ 'treasury.movement.kind' | translate }}</th>
                          <th scope="col">{{ 'treasury.movement.reference' | translate }}</th>
                          <th scope="col" class="num">{{ 'treasury.movements.in' | translate }}</th>
                          <th scope="col" class="num">{{ 'treasury.movements.out' | translate }}</th>
                          <th scope="col">{{ 'treasury.movement.status' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (movement of $any(movements()).items; track movement.id) {
                          <tr [attr.data-reference]="movement.bankReference">
                            <th scope="row" class="cell-nowrap">{{ date(movement.date) }}</th>
                            <td class="kind-col">{{ label('movementKind.' + movement.kind, movement.kind) }}</td>
                            <td>
                              <a
                                class="mono link"
                                data-testid="account-movement-link"
                                [routerLink]="['/tesoreria/movimientos', movement.id]"
                                [state]="origin.from()"
                                >{{ movement.bankReference }}</a
                              >
                            </td>
                            <td class="num cell-nowrap">{{ side(movement) === 'in' ? money(movement.amount) : '' }}</td>
                            <td class="num cell-nowrap">{{ side(movement) === 'out' ? money(movement.amount) : '' }}</td>
                            <td>
                              <bba-status-tag
                                [tone]="tone(movement.status)"
                                [label]="label('movementStatus.' + movement.status, movement.status)"
                              />
                            </td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  }
                  <div>
                    <a
                      class="link"
                      data-testid="all-movements"
                      [routerLink]="['/tesoreria/movimientos']"
                      [queryParams]="{ cuenta: a.id }"
                      [state]="origin.from()"
                      >{{ 'treasury.page.allMovements' | translate }}</a
                    >
                  </div>
                }
              }
            </div>
          </bba-card>

          <bba-card [heading]="'treasury.page.statements' | translate">
            <div class="movements" data-testid="account-statements">
              @switch (statements().state) {
                @case ('loading') {
                  <bba-spinner [label]="'treasury.statements.loading' | translate" />
                }
                @case ('error') {
                  <bba-error-state [error]="$any(statements()).error" (retry)="loadStatements()" />
                }
                @default {
                  @if ($any(statements()).items.length === 0) {
                    <p class="text-secondary note" data-testid="no-statements">{{ 'treasury.page.noStatements' | translate }}</p>
                  } @else {
                    <bba-table [label]="'treasury.page.statements' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'treasury.statement.month' | translate }}</th>
                          <th scope="col">{{ 'treasury.statement.status' | translate }}</th>
                          <th scope="col" class="num">{{ 'treasury.statement.pending' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (statement of $any(statements()).items; track statement.id) {
                          <tr>
                            <th scope="row">
                              <a
                                class="link"
                                data-testid="account-statement-link"
                                [routerLink]="['/tesoreria/conciliacion', statement.id]"
                                [state]="origin.from()"
                                >{{ period(statement) }}</a
                              >
                            </th>
                            <td>
                              <bba-status-tag
                                [tone]="statementTone(statement.status)"
                                [label]="label('statementStatus.' + statement.status, statement.status)"
                              />
                            </td>
                            <td class="num">{{ statement.unmatchedCount }}</td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                  }
                  <div class="actions">
                    <a
                      class="link"
                      data-testid="all-statements"
                      [routerLink]="['/tesoreria/conciliacion']"
                      [queryParams]="{ cuenta: a.id }"
                      [state]="origin.from()"
                      >{{ 'treasury.page.allStatements' | translate }}</a
                    >
                    @if (canReconcile && (a.active || a.hasMovements)) {
                      <a
                        class="link"
                        data-testid="import-statement"
                        [routerLink]="['/tesoreria/conciliacion/importar']"
                        [queryParams]="{ cuenta: a.id }"
                        [state]="origin.from()"
                        >{{ 'treasury.statements.import' | translate }}</a
                      >
                    }
                  </div>
                }
              }
            </div>
          </bba-card>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'treasury.page.trail' | translate: { created: instant(a.createdAt), updated: instant(a.updatedAt) } }}
          </p>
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .group {
      display: contents;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(22rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .ledger {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .note,
    .trail {
      margin: 0;
    }
    .balance {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .amount {
      font-size: var(--font-size-title);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .movements {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .kind-col {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class BankAccountPage {
  readonly id = input.required<string>();

  private readonly api = inject(TreApi);
  private readonly fin = inject(FinApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the account list on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/tesoreria/cuentas-bancarias',
    label: this.translate.instant('treasury.list.title') as string
  });

  protected readonly canUpdate = this.session.can('bank_account.update');
  protected readonly canReport = this.session.can('report.read');
  protected readonly canPayments = this.session.can('payment.read');
  protected readonly canRecord = this.session.can('bank_movement.create');
  protected readonly canReconcile = this.session.can('bank.reconcile');
  protected readonly statements = signal<Statements>({ state: 'loading' });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly movements = signal<Movements>({ state: 'loading' });
  /** The account's balance in cents; undefined while loading, null when the read failed. */
  protected readonly balance = signal<number | null | undefined>(undefined);
  protected readonly acting = new ActionLock();
  private readonly activationLock = new ActionLock();
  protected readonly activating = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly account = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.account : null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const a = this.account()!;
    return [
      { label: this.t('fields.bankName'), value: a.bankName },
      { label: this.t('fields.accountType'), value: this.label(`accountType.${a.accountType}`, a.accountType) },
      { label: this.t('fields.accountNumber'), value: a.accountNumber, mono: true },
      { label: this.t('fields.currency'), value: this.label(`currency.${a.currency}`, a.currency) }
    ];
  });
  protected readonly ledger = computed<KeyValueItem[]>(() => {
    const ledger = this.account()!.ledgerAccount;
    return [
      { label: this.t('page.ledgerCode'), value: ledger.code, mono: true },
      { label: this.t('page.ledgerName'), value: ledger.name },
      { label: this.t('page.ledgerState'), value: this.label(`ledgerStatus.${ledger.status}`, ledger.status) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.refresh());
    });
  }

  private async refresh(): Promise<void> {
    await this.reload();
    void this.loadMovements();
    void this.loadStatements();
    void this.loadBalance();
  }

  protected balanceText(): string {
    const balance = this.balance();
    if (balance === undefined) return '…';
    return balance === null ? '—' : formatMoney(balance);
  }

  protected side(movement: BankMovementResponse): 'in' | 'out' {
    return sideOf(movement, this.id());
  }

  protected tone(status: MovementStatus) {
    return MOVEMENT_TONE[status] ?? 'neutral';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** UC-TRE-005 filtered by the account: the latest movements, recorded on it or transfers into it. */
  protected async loadMovements(): Promise<void> {
    if (this.movements().state !== 'ready') this.movements.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listBankMovements({ query: { bankAccountId: this.id(), size: RECENT } }));
      this.movements.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      this.movements.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-TRE-002 (10a): the account's latest statements (UC-TRE-010 filtered by it) and how far each month is reconciled. */
  protected async loadStatements(): Promise<void> {
    if (this.statements().state !== 'ready') this.statements.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listBankStatements({ query: { bankAccountId: this.id(), size: RECENT_STATEMENTS } }));
      this.statements.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.statements.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected period(statement: BankStatementResponse): string {
    return periodText(this.translate, statement);
  }

  protected statementTone(status: StatementStatus) {
    return STATEMENT_TONE[status] ?? 'neutral';
  }

  /** The balance of the ledger account (UC-TRE-002); a failure only shows "—". */
  private async loadBalance(): Promise<void> {
    const account = this.account();
    if (!this.canReport || !account) return;
    try {
      this.balance.set(bankBalance(await loadBankBalances(this.fin), account.ledgerAccount.code));
    } catch {
      this.balance.set(null);
    }
  }

  /** UC-TRE-007 from the account's page: prefilled with it; the new movement opens on its page. */
  protected record(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<MovementDialog, MovementDialogData, BankMovementResponse>(MovementDialog, {
            ...dialogSize('md'),
            data: { bankAccountId: this.id() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.movementDialog.recorded', { number: saved.entry.number });
      await this.origin.open(`/tesoreria/movimientos/${saved.id}`);
    });
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** UC-FIN-003: the general ledger of the account the movements are posted to. */
  protected openLedger(): void {
    void this.router.navigate(['/reportes/libro-mayor'], {
      queryParams: { cuenta: this.account()!.ledgerAccount.id },
      state: this.origin.from()
    });
  }

  protected openPayments(): void {
    void this.router.navigate(['/compras/pagos'], { queryParams: { cuenta: this.account()!.id }, state: this.origin.from() });
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', account: await firstValueFrom(this.api.getBankAccount({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-TRE-004. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      this.failure.set(null);
      const saved = await firstValueFrom(
        this.dialog
          .open<BankAccountDialog, BankAccountDialogData, BankAccountResponse>(BankAccountDialog, {
            ...dialogSize('md'),
            data: { account: this.account() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('treasury.dialog.saved');
      // A refused save may have reloaded the account inside the dialog (412): the page shows what is stored now.
      await this.reload();
    });
  }

  /** UC-TRE-004 A2 (BR-TRE-003): the account stays listed, inactive; it is never deleted. */
  protected async deactivate(): Promise<void> {
    this.failure.set(null);
    const a = this.account()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.page.confirm.deactivate.title',
        message: 'treasury.page.confirm.deactivate.message',
        params: { name: a.name },
        tone: 'warn',
        confirmLabel: 'treasury.page.confirm.deactivate.confirm',
        icon: 'block',
        action: () =>
          firstValueFrom(this.api.updateBankAccount({ path: { id: a.id }, header: { 'If-Match': `"${a.version}"` } }, { active: false })),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.page.done.deactivated');
    else await this.reload();
  }

  /**
   * UC-TRE-004 A2. Reactivating can clash with an active account that took the ledger account or the number meanwhile (BR-TRE-002),
   * so the request runs after the confirmation and a refusal is said on the page in the field's words.
   */
  protected async activate(): Promise<void> {
    // The lock starts before the confirmation; the spinner only after it, so "Cancelar" returns the focus to an enabled button.
    await this.activationLock.run(async () => {
      this.failure.set(null);
      const a = this.account()!;
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'treasury.page.confirm.activate.title',
          message: 'treasury.page.confirm.activate.message',
          params: { name: a.name },
          confirmLabel: 'treasury.page.confirm.activate.confirm',
          icon: 'restart_alt'
        })
      );
      if (!confirmed) return;
      this.activating.set(true);
      try {
        await firstValueFrom(
          this.api.updateBankAccount({ path: { id: a.id }, header: { 'If-Match': `"${a.version}"` } }, { active: true })
        );
        this.toast.success('treasury.page.done.activated');
      } catch (error) {
        const failure = toApiError(error);
        const field = failure.fieldErrors[0];
        this.failure.set(
          field
            ? { key: bankFieldErrorKey(field.field, field.code), params: field.params }
            : { key: errorKey(failure.code), params: failure.params }
        );
      } finally {
        await this.reload();
        this.activating.set(false);
      }
    });
  }

  /** A label of the area, or the raw code when it has none (web/CLAUDE.md, "an enum value without a label shows its raw code"). */
  protected label(key: string, raw: string): string {
    const full = `treasury.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
