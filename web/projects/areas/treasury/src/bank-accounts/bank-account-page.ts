import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { type BankAccountResponse, TreApi } from '@bba/api';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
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
  dialogSize,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { bankFieldErrorKey } from '../bank-rules';
import { BankAccountDialog, type BankAccountDialogData } from './bank-account-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; account: BankAccountResponse };

/**
 * A bank account's page (UC-TRE-002): its data and the ledger account its movements are posted to, with "Ver libro mayor" for who
 * holds `report.read` (the balance and the movements are that account's general ledger, UC-FIN-003). "Editar" (UC-TRE-004) and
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
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'treasury.list.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'treasury.page.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (account(); as a) {
          <bba-page-header [title]="a.name" [subtitle]="a.bankName + ' · ' + a.accountNumber">
            <div meta>
              <bba-status-tag
                data-testid="bank-account-state"
                [tone]="a.active ? 'success' : 'neutral'"
                [label]="(a.active ? 'treasury.state.active' : 'treasury.state.inactive') | translate"
              />
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'treasury.page.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (!a.active) {
            <bba-banner tone="info" data-testid="inactive-note">{{ 'treasury.page.inactiveNote' | translate }}</bba-banner>
          }
          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="action-failure">{{ failure.key | translate: failure.params }}</bba-banner>
          }

          @if (canUpdate) {
            <div class="actions" data-testid="bank-account-actions">
              <bba-button variant="outlined" icon="edit" data-testid="edit" [label]="'treasury.page.edit' | translate" (clicked)="edit()" />
              @if (a.active) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="deactivate"
                  [label]="'treasury.page.deactivate' | translate"
                  (clicked)="deactivate()"
                />
              } @else {
                <bba-button
                  variant="outlined"
                  icon="restart_alt"
                  data-testid="activate"
                  [label]="'treasury.page.activate' | translate"
                  [loading]="activating()"
                  (clicked)="activate()"
                />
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
                <p class="text-secondary note">{{ 'treasury.page.ledgerNote' | translate }}</p>
                @if (canReport) {
                  <div>
                    <bba-button
                      variant="outlined"
                      icon="menu_book"
                      data-testid="open-ledger"
                      [label]="'treasury.page.openLedger' | translate"
                      (clicked)="openLedger()"
                    />
                  </div>
                }
              </div>
            </bba-card>
          </div>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'treasury.page.trail' | translate: { created: instant(a.createdAt), updated: instant(a.updatedAt) } }}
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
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
  `
})
export class BankAccountPage {
  readonly id = input.required<string>();

  private readonly api = inject(TreApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canUpdate = this.session.can('bank_account.update');
  protected readonly canReport = this.session.can('report.read');
  protected readonly load = signal<Load>({ state: 'loading' });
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
      untracked(() => void this.reload());
    });
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected back(): void {
    void this.router.navigate(['/tesoreria/cuentas-bancarias']);
  }

  /** UC-FIN-003: the general ledger of the account the movements are posted to. */
  protected openLedger(): void {
    void this.router.navigate(['/reportes/libro-mayor'], { queryParams: { cuenta: this.account()!.ledgerAccount.id } });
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
  protected async edit(): Promise<void> {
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
          firstValueFrom(this.api.updateBankAccount({ path: { id: a.id }, header: { 'If-Match': `"${a.version}"` } }, { active: false }))
      })
    );
    if (done) this.toast.success('treasury.page.done.deactivated');
    await this.reload();
  }

  /**
   * UC-TRE-004 A2. Reactivating can clash with an active account that took the ledger account or the number meanwhile (BR-TRE-002),
   * so the request runs after the confirmation and a refusal is said on the page in the field's words.
   */
  protected async activate(): Promise<void> {
    if (this.activating()) return;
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
      await firstValueFrom(this.api.updateBankAccount({ path: { id: a.id }, header: { 'If-Match': `"${a.version}"` } }, { active: true }));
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
      this.activating.set(false);
    }
    await this.reload();
  }

  /** A label of the area, or the raw code when it has none (web/CLAUDE.md, "an enum value without a label shows its raw code"). */
  private label(key: string, raw: string): string {
    const full = `treasury.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
