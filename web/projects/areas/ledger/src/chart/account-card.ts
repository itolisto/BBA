import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormControl, FormGroup } from '@angular/forms';
import { Router } from '@angular/router';
import { type AccountPatchRequest, CoaApi } from '@bba/api';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  KeyValueComponent,
  type KeyValueItem,
  StatusTagComponent,
  SwitchComponent,
  ToastService,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { Account } from './chart-tree';

/** The four control settings, the only fields this card changes (UC-COA-004, BR-COA-004). */
const SETTINGS = ['budgetable', 'requireCostCenter', 'requireBusinessLine', 'requireProject'] as const;
type Setting = (typeof SETTINGS)[number];
type Choices = Partial<Record<Setting, boolean>>;

/**
 * The card of the selected account (UC-COA-003 step 4): the official facts, read-only, and the control settings. The settings are
 * editable only on a posting account and only with `account.update`; a grouping account shows them disabled with the reason
 * (UC-COA-004 E1), and a user with `account.read` alone sees them without a save button (E6). A stale card is refused by the API
 * (`412`); the card reloads, says so, and keeps the user's choices to apply again (E2). With `report.read` it also shows the
 * account's balance at the end of the month and opens its general ledger, the journal book and the trial balance (review P1); it
 * shows the official catalogue's note when the account has one (P4).
 */
@Component({
  selector: 'bba-account-card',
  imports: [CardComponent, KeyValueComponent, StatusTagComponent, SwitchComponent, ButtonComponent, BannerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './account-card.html',
  styleUrl: './account-card.scss'
})
export class AccountCardComponent {
  readonly account = input.required<Account>();
  /** Its journal lines in any state; for a grouping account the total of its sub-accounts (the screen adds them up). */
  readonly lineCount = input<number>(0);
  /** Debit less credit at the end of [balanceMonth], or null when the user may not read the reports. */
  readonly balance = input<number | null>(null);
  /** `YYYY-MM`. */
  readonly balanceMonth = input<string>('');
  /** The account as saved or reloaded: the screen puts it in the tree too. */
  readonly changed = output<Account>();
  /** "Nueva subcuenta" (UC-COA-005): the screen opens the dialog, since it holds the tree the code is proposed from. */
  readonly newSubAccount = output<Account>();

  private readonly api = inject(CoaApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);

  protected readonly form = new FormGroup({
    budgetable: new FormControl(false, { nonNullable: true }),
    requireCostCenter: new FormControl(false, { nonNullable: true }),
    requireBusinessLine: new FormControl(false, { nonNullable: true }),
    requireProject: new FormControl(false, { nonNullable: true })
  });
  protected readonly canUpdate = computed(() => this.session.can('account.update'));
  protected readonly canReport = computed(() => this.session.can('report.read'));
  /** Only an active grouping account takes sub-accounts (BR-COA-006), and only for who may create them. */
  protected readonly canAddSub = computed(
    () => this.session.can('account.create') && this.account().role === 'GROUP' && this.account().status === 'ACTIVE'
  );
  protected readonly posting = computed(() => this.account().role === 'POSTING');
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);
  /** The user's choices that a newer version refused (UC-COA-004 E2). */
  protected readonly conflict = signal<Choices | null>(null);
  private readonly dirty = signal(false);
  protected readonly canSave = computed(() => this.canUpdate() && this.posting() && this.dirty() && !this.saving());

  protected readonly facts = computed<KeyValueItem[]>(() => {
    const account = this.account();
    const t = (key: string): string => this.translate.instant(key) as string;
    return [
      { label: t('ledger.card.code'), value: account.code, mono: true },
      { label: t('ledger.card.family'), value: this.label(`ledger.family.${account.family}`, account.family) },
      { label: t('ledger.card.role'), value: this.label(`ledger.role.${account.role}`, account.role) },
      { label: t('ledger.card.currency'), value: account.currency },
      { label: t('ledger.card.lines'), value: formatCount(this.lineCount()), mono: true },
      ...this.balanceFact()
    ];
  });

  /** "Saldo al cierre de noviembre de 2026": the amount with its side in words, never by the sign alone. */
  private balanceFact(): KeyValueItem[] {
    const balance = this.balance();
    const month = this.balanceMonth();
    if (balance === null || month.length !== 7) return [];
    const label = this.translate.instant('ledger.card.balance', {
      month: (this.translate.instant(`ledger.month.${Number(month.slice(5, 7))}`) as string).toLowerCase(),
      year: month.slice(0, 4)
    }) as string;
    const side = balance === 0 ? '' : ` ${this.translate.instant(balance > 0 ? 'ledger.card.debtor' : 'ledger.card.creditor')}`;
    return [{ label, value: `${formatMoney(Math.abs(balance))}${side}`, mono: true }];
  }

  protected openLedger(): void {
    void this.router.navigate(['/reportes/libro-mayor'], { queryParams: { cuenta: this.account().id } });
  }

  protected openReport(path: 'libro-diario' | 'balanza'): void {
    void this.router.navigate(['/reportes', path]);
  }

  protected readonly conflictList = computed(() => {
    const choices = this.conflict();
    if (!choices) return '';
    return SETTINGS.filter((setting) => choices[setting] !== undefined)
      .map(
        (setting) =>
          `${this.translate.instant(`ledger.card.settings.${setting}`)}: ${this.translate.instant(choices[setting] ? 'ui.switch.on' : 'ui.switch.off')}`
      )
      .join(', ');
  });

  constructor() {
    this.form.valueChanges.subscribe(() => this.dirty.set(this.changes().length > 0));
    // A new account (another row, a save, a reload) resets the settings to what the API says.
    effect(() => this.reset(this.account()));
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.canSave()) return;
    const account = this.account();
    const changes = this.changes();
    const choices: Choices = Object.fromEntries(changes.map((setting) => [setting, this.form.controls[setting].value]));
    const body: AccountPatchRequest = choices;
    this.saving.set(true);
    this.failure.set(null);
    this.conflict.set(null);
    try {
      // The version comes from the interceptor of @bba/core: the one this app last saw for the account.
      const saved = await firstValueFrom(this.api.updateAccount({ path: { id: account.id } }, body));
      this.changed.emit(saved);
      this.toast.success('ledger.card.saved');
    } catch (error) {
      const apiError = toApiError(error);
      if (apiError.code === 'VERSION_CONFLICT') {
        await this.reload(choices);
      } else {
        this.failure.set(errorKey(apiError.code));
      }
    } finally {
      this.saving.set(false);
    }
  }

  protected applyAgain(): void {
    const choices = this.conflict();
    if (!choices) return;
    for (const setting of SETTINGS) {
      if (choices[setting] !== undefined) this.form.controls[setting].setValue(choices[setting]);
    }
    this.conflict.set(null);
  }

  private async reload(choices: Choices): Promise<void> {
    try {
      const fresh = await firstValueFrom(this.api.getAccount({ path: { id: this.account().id } }));
      this.changed.emit(fresh);
      this.conflict.set(choices);
    } catch (error) {
      this.failure.set(errorKey(toApiError(error).code));
    }
  }

  private changes(): Setting[] {
    const account = this.account();
    return SETTINGS.filter((setting) => this.form.controls[setting].value !== account[setting]);
  }

  private shownId: string | null = null;

  // Emits its changes on purpose: the switches show their state word from the control's value changes.
  private reset(account: Account): void {
    if (account.id !== this.shownId) this.conflict.set(null);
    this.shownId = account.id;
    this.form.reset({
      budgetable: account.budgetable,
      requireCostCenter: account.requireCostCenter,
      requireBusinessLine: account.requireBusinessLine,
      requireProject: account.requireProject
    });
    if (account.role === 'POSTING' && this.session.can('account.update')) this.form.enable();
    else this.form.disable();
    this.dirty.set(false);
    this.failure.set(null);
  }

  /** An enum value's label, or the raw code when the web has none yet (web/CLAUDE.md, "API client"). */
  private label(key: string, raw: string): string {
    const text = this.translate.instant(key) as string;
    return text === key ? raw : text;
  }
}
