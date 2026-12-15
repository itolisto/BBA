import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormControl, FormGroup } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { AccountPatchRequest, BudgetVersionListResponse, DimensionRef } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { RepApi } from '@bba/api/rep';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  KeyValueComponent,
  type KeyValueItem,
  type SelectOption,
  SelectComponent,
  StatusTagComponent,
  SwitchComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { AccountStatusDialogComponent, type AccountStatusDialogData } from './account-status-dialog';
import type { Account } from './chart-tree';

/** The four control settings (UC-COA-004, BR-COA-004). */
const SETTINGS = ['budgetable', 'requireCostCenter', 'requireBusinessLine', 'requireProject'] as const;
type Setting = (typeof SETTINGS)[number];
/** The three default dimensions (BR-DIM-002): the field the API takes, the account's answer, and the kind of their values. */
const DEFAULTS = [
  {
    field: 'defaultCostCenterId',
    answer: 'defaultCostCenter',
    kind: 'cost-centers',
    label: 'ledger.card.settings.defaultCostCenter',
    none: 'ledger.card.settings.byOperation'
  },
  {
    field: 'defaultBusinessLineId',
    answer: 'defaultBusinessLine',
    kind: 'business-lines',
    label: 'ledger.card.settings.defaultBusinessLine',
    none: 'ledger.card.settings.byOperation'
  },
  {
    field: 'defaultProjectId',
    answer: 'defaultProject',
    kind: 'projects',
    label: 'ledger.card.settings.defaultProject',
    none: 'ledger.card.settings.noProject'
  }
] as const;
type DefaultField = (typeof DEFAULTS)[number]['field'];
type Choices = Partial<Record<Setting, boolean>> &
  Partial<Record<DefaultField, string | null>> & { partnerKind?: 'CUSTOMER' | 'SUPPLIER' | 'EMPLOYEE' | null };
/** The families a budget carries (BR-REP-014: all six since V270 R-26): the card shows the budget only on their posting accounts (UC-COA-003 A1). */
const BUDGET_FAMILIES: readonly string[] = ['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'COST', 'EXPENSE'];
/** BR-COA-008 (slice 12e): the kind of partner a manual line on the account names. */
const PARTNER_KINDS = ['CUSTOMER', 'SUPPLIER', 'EMPLOYEE'] as const;

/**
 * The card of the selected account (UC-COA-003 step 4): the official facts, read-only, and the control settings. The settings are
 * editable only on a posting account and only with `account.update`; a grouping account shows them disabled with the reason
 * (UC-COA-004 E1), and a user with `account.read` alone sees them without a save button (E6). A stale card is refused by the API
 * (`412`); the card reloads, says so, and keeps the user's choices to apply again (E2). With `report.read` it also shows the
 * account's balance at the end of the month and opens its general ledger, the journal book and the trial balance (review P1); it
 * shows the official catalogue's note when the account has one (P4). With `budget.read`, a posting account shows
 * its annual budget in force for the current fiscal year, read only, from UC-REP-010 (A1, slice 18c; BR-REP-017), and opens it in
 * "Presupuestos".
 */
@Component({
  selector: 'bba-account-card',
  imports: [
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    SwitchComponent,
    SelectComponent,
    ButtonComponent,
    BannerComponent,
    TranslatePipe
  ],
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
  private readonly dimensionsApi = inject(DimApi);
  private readonly budgets = inject(RepApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  protected readonly form = new FormGroup({
    budgetable: new FormControl(false, { nonNullable: true }),
    requireCostCenter: new FormControl(false, { nonNullable: true }),
    requireBusinessLine: new FormControl(false, { nonNullable: true }),
    requireProject: new FormControl(false, { nonNullable: true }),
    defaultCostCenterId: new FormControl<string | null>(null),
    defaultBusinessLineId: new FormControl<string | null>(null),
    defaultProjectId: new FormControl<string | null>(null),
    partnerKind: new FormControl<string | null>(null)
  });
  protected readonly partnerKinds: SelectOption[] = PARTNER_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`ledger.partnerKind.${value}`) as string
  }));
  protected readonly defaults = DEFAULTS;
  protected readonly canReadDimensions = computed(() => this.session.can('dimension.read'));
  /** The active values of each kind (UC-DIM-001 A3). */
  private readonly dimensionOptions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly canUpdate = computed(() => this.session.can('account.update'));
  protected readonly canReport = computed(() => this.session.can('report.read'));
  /** Only an active grouping account takes sub-accounts (BR-COA-006), and only for who may create them. */
  protected readonly canAddSub = computed(
    () => this.session.can('account.create') && this.account().role === 'GROUP' && this.account().status === 'ACTIVE'
  );
  protected readonly posting = computed(() => this.account().role === 'POSTING');

  /** UC-COA-008 and UC-COA-009: "Inactivar" and "Reactivar", for who holds `account.update`. */
  protected changeStatus(action: 'deactivate' | 'reactivate'): void {
    this.dialog
      .open<AccountStatusDialogComponent, AccountStatusDialogData, Account>(AccountStatusDialogComponent, {
        ...dialogSize('sm'),
        data: { account: this.account(), action }
      })
      .afterClosed()
      .subscribe((saved) => {
        if (!saved) return;
        this.changed.emit(saved);
        this.toast.success(action === 'deactivate' ? 'ledger.status.deactivated' : 'ledger.status.reactivated', { code: saved.code });
      });
  }
  /** UC-COA-003 A1: the year's budget for this account (UC-REP-010 with `accountId`), or null when the card shows none. */
  protected readonly budget = signal<BudgetVersionListResponse | null>(null);
  private budgetGeneration = 0;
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

  /**
   * UC-COA-003 A1: only a posting account and only for `budget.read`; a failure leaves the card without it.
   * The endpoint answers the current fiscal year by default.
   */
  private async loadBudget(account: Account): Promise<void> {
    const generation = ++this.budgetGeneration;
    this.budget.set(null);
    if (!this.session.can('budget.read') || account.role !== 'POSTING' || !BUDGET_FAMILIES.includes(account.family)) return;
    try {
      const answer = await firstValueFrom(this.budgets.listBudgetVersions({ query: { accountId: account.id } }));
      if (generation === this.budgetGeneration) this.budget.set(answer);
    } catch {
      // The card works without its budget line.
    }
  }

  protected budgetAmount(cents: number): string {
    return formatMoney(cents);
  }

  /** "Ver en Presupuestos": the version in force, or the year's list when there is none. */
  protected openBudget(answer: BudgetVersionListResponse): void {
    if (answer.inForce) void this.router.navigate(['/reportes/presupuestos', answer.inForce.id]);
    else void this.router.navigate(['/reportes/presupuestos'], { queryParams: { anio: answer.year } });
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
    const flags = SETTINGS.filter((setting) => choices[setting] !== undefined).map(
      (setting) =>
        `${this.translate.instant(`ledger.card.settings.${setting}`)}: ${this.translate.instant(choices[setting] ? 'ui.switch.on' : 'ui.switch.off')}`
    );
    const values = DEFAULTS.filter((d) => choices[d.field] !== undefined).map((d) => {
      const option = this.options(d.kind, null).find((o) => o.value === choices[d.field]);
      return `${this.translate.instant(d.label)}: ${option?.label ?? this.translate.instant(d.none)}`;
    });
    const kind =
      choices.partnerKind !== undefined
        ? [
            `${this.translate.instant('ledger.card.settings.partnerKind')}: ${this.translate.instant(
              choices.partnerKind ? `ledger.partnerKind.${choices.partnerKind}` : 'ledger.card.settings.partnerKindNone'
            )}`
          ]
        : [];
    return [...flags, ...values, ...kind].join(', ');
  });

  constructor() {
    this.form.valueChanges.subscribe(() => this.dirty.set(this.changes().length > 0));
    // A new account (another row, a save, a reload) resets the settings to what the API says.
    effect(() => this.reset(this.account()));
    effect(() => void this.loadBudget(this.account()));
    if (this.session.can('dimension.read')) {
      loadDimensionOptions(this.dimensionsApi).then(
        (options) => this.dimensionOptions.set(options),
        () => this.dimensionOptions.set(NO_DIMENSIONS)
      );
    }
  }

  /**
   * The values a default select offers: the active ones of its kind, code first, and the account's current value when it became
   * inactive, marked, so the card still shows it (BR-DIM-002).
   */
  protected options(kind: (typeof DEFAULTS)[number]['kind'], current: DimensionRef | null | undefined): SelectOption[] {
    const options: SelectOption[] = this.dimensionOptions()[kind].map((o) => ({ value: o.value, label: `${o.code} · ${o.label}` }));
    if (current && !options.some((o) => o.value === current.id)) {
      options.push({
        value: current.id,
        label: `${current.code} · ${current.name} (${this.translate.instant('ledger.card.settings.inactive')})`
      });
    }
    return options;
  }

  protected currentDefault(answer: (typeof DEFAULTS)[number]['answer']): DimensionRef | null {
    return this.account()[answer] ?? null;
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.canSave()) return;
    const account = this.account();
    const changes = this.changes();
    const choices = Object.fromEntries(changes.map((field) => [field, this.form.controls[field].value])) as Choices;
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
    for (const d of DEFAULTS) {
      if (choices[d.field] !== undefined) this.form.controls[d.field].setValue(choices[d.field] ?? null);
    }
    if (choices.partnerKind !== undefined) this.form.controls.partnerKind.setValue(choices.partnerKind);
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

  private changes(): (Setting | DefaultField | 'partnerKind')[] {
    const account = this.account();
    return [
      ...SETTINGS.filter((setting) => this.form.controls[setting].value !== account[setting]),
      ...DEFAULTS.filter((d) => this.form.controls[d.field].value !== (account[d.answer]?.id ?? null)).map((d) => d.field),
      ...(this.form.controls.partnerKind.value !== (account.partnerKind ?? null) ? (['partnerKind'] as const) : [])
    ];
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
      requireProject: account.requireProject,
      defaultCostCenterId: account.defaultCostCenter?.id ?? null,
      defaultBusinessLineId: account.defaultBusinessLine?.id ?? null,
      defaultProjectId: account.defaultProject?.id ?? null,
      partnerKind: account.partnerKind ?? null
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
