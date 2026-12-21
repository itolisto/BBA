import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { AccountLookupResponse, CashSessionDeposit, CashSessionResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { TreApi } from '@bba/api/tre';
import { type ApiError, IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  MoneyInputComponent,
  type RadioOption,
  RadioGroupComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import {
  type DimensionOptions,
  NO_DIMENSIONS,
  canLookUpAccounts,
  canLookUpDimensions,
  loadDimensionOptions,
  lookUpAccountsByRole
} from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  CORRECTION_REASON_LENGTH,
  type CorrectionKind,
  MAX_CORRECTION_AMOUNT,
  correctionAvailable,
  correctionBody,
  creditedAfter
} from '../cash-rules';
import { type DimensionField, dimensionField } from '../sale-rules';
import { period, required } from './deposit-dialog';

export interface CorrectionDialogData {
  readonly session: CashSessionResponse;
  readonly deposit: CashSessionDeposit;
}

/** The session after the correction, or a refusal that changed what the page shows (the session or the deposit changed state). */
export type CorrectionDialogResult = { readonly saved: CashSessionResponse } | { readonly reload: true };

/**
 * "Corregir depósito" (UC-POS-010 step 1): a live deposit of a closed session the bank credited to another of the company's accounts
 * ("Se acreditó en otra cuenta", only for `bank.read`, with "Cuenta donde se acreditó"), with less or nothing ("Se acreditó menos o
 * nada") or with more ("Se acreditó más"). It names the deposit (date, bank account for `bank.read`, slip, amount) and what it still
 * credits its own account ("Acreditado en su cuenta"), asks for the amount (bounded as E8 says, the server decides again), the reason
 * on one line (E3) and, for a shortage or an overage, the cost centre, business line and project of "Diferencias de caja" as the
 * close proposes them. It says the entry posts today and the session's close does not change. One `Idempotency-Key` per body.
 */
@Component({
  selector: 'bba-correction-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    MoneyInputComponent,
    RadioGroupComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.correct.title' | translate: { slip: deposit.slipReference } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <dl class="facts" data-testid="correction-deposit">
            <div>
              <dt class="text-caption">{{ 'sales.cash.depositDate' | translate }}</dt>
              <dd>{{ date(deposit.depositDate) }}</dd>
            </div>
            @if (deposit.bankAccount; as bank) {
              <div>
                <dt class="text-caption">{{ 'sales.cash.deposit.bankAccount' | translate }}</dt>
                <dd>{{ bank.name }} · {{ bank.bankName }}</dd>
              </div>
            }
            <div>
              <dt class="text-caption">{{ 'sales.cash.slip' | translate }}</dt>
              <dd class="mono">{{ deposit.slipReference }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.receipt.amount' | translate }}</dt>
              <dd class="figure">Q {{ money(deposit.amount) }}</dd>
            </div>
            <div>
              <dt class="text-caption">{{ 'sales.cash.credited' | translate }}</dt>
              <dd class="figure" data-testid="correction-credited">Q {{ money(deposit.credited) }}</dd>
            </div>
          </dl>
          <bba-radio-group
            data-testid="correction-kind"
            [label]="'sales.cash.correct.kind' | translate"
            [control]="form.controls.kind"
            [options]="kinds"
          />
          @if (kind() === 'OTRA_CUENTA') {
            <bba-select
              data-testid="correction-target"
              [label]="'sales.cash.correct.target' | translate"
              [control]="form.controls.targetBankAccountId"
              [options]="targets()"
              [hint]="targetsHint()"
            />
          }
          <bba-money-input
            data-testid="correction-amount"
            [label]="'sales.cash.correct.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          @if (after(); as shown) {
            <p class="text-secondary text-caption note" data-testid="correction-after" aria-live="polite">
              {{ 'sales.cash.correct.after' | translate: { credited: money(shown) } }}
            </p>
          }
          <bba-field
            data-testid="correction-reason"
            [label]="'sales.cash.correct.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="reasonLength"
            [hint]="'sales.cash.correct.reasonHint' | translate"
            name="reason"
          />
          @if (kind() !== 'OTRA_CUENTA' && kind() !== null && canDimensions) {
            <fieldset class="dimensions">
              <legend class="text-caption text-secondary">{{ 'sales.cash.correct.dimensions' | translate }}</legend>
              <div class="grid">
                <bba-combobox
                  data-testid="correction-cost-center"
                  [label]="'sales.sale.costCenter' | translate"
                  [control]="form.controls.costCenterId"
                  [options]="dimensions()['cost-centers']"
                  [hint]="dimensionHint('costCenterId')"
                />
                <bba-combobox
                  data-testid="correction-business-line"
                  [label]="'sales.sale.businessLine' | translate"
                  [control]="form.controls.businessLineId"
                  [options]="dimensions()['business-lines']"
                  [hint]="dimensionHint('businessLineId')"
                />
                <bba-combobox
                  data-testid="correction-project"
                  [label]="'sales.sale.project' | translate"
                  [control]="form.controls.projectId"
                  [options]="dimensions().projects"
                  [hint]="dimensionHint('projectId')"
                />
              </div>
            </fieldset>
          }
          <p class="text-secondary note">{{ 'sales.cash.correct.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="correction-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              [label]="'sales.form.systemAccounts' | translate"
              (clicked)="goToSystemAccounts()"
            />
          }
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="edit"
          data-testid="confirm-correction"
          [label]="'sales.cash.correct.confirm' | translate"
          [loading]="saving()"
          [disabled]="!ready()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(9rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .figure {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(12rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .dimensions {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    .dimensions legend {
      padding: 0;
      margin-bottom: var(--space-2);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CorrectionDialog implements OnInit {
  private readonly data = inject<CorrectionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CorrectionDialog, CorrectionDialogResult>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly tre = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly store = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly session = this.data.session;
  protected readonly deposit = this.data.deposit;
  protected readonly reasonLength = CORRECTION_REASON_LENGTH;
  /** E4: another bank account is named only by who reads the bank detail. */
  private readonly canBank = this.store.can('bank.read');
  protected readonly canDimensions = canLookUpDimensions((code) => this.store.can(code));
  protected readonly kinds: RadioOption[] = (this.canBank
    ? (['OTRA_CUENTA', 'FALTANTE', 'SOBRANTE'] as const)
    : (['FALTANTE', 'SOBRANTE'] as const)
  ).map((kind) => ({
    value: kind,
    label: this.translate.instant(`sales.cash.correctionKindOption.${kind}`) as string,
    hint: this.translate.instant(`sales.cash.correctionKindHint.${kind}`) as string
  }));

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>(null, Validators.required),
    targetBankAccountId: new FormControl<string | null>(null),
    amount: new FormControl<number | null>(null, [
      Validators.required,
      required('sales.cash.correct.amountRequired'),
      (control: AbstractControl<number | null>) => this.amountRange(control)
    ]),
    reason: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, required('sales.cash.correct.reasonRequired'), Validators.maxLength(CORRECTION_REASON_LENGTH)]
    }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });
  protected readonly kind = computed(() => {
    this.values();
    return this.form.controls.kind.value as CorrectionKind | null;
  });
  /** E3, step 2: the confirm button waits for a kind, an amount and a reason. */
  protected readonly ready = computed(() => {
    this.values();
    const value = this.form.getRawValue();
    return !!value.kind && value.amount !== null && value.reason.trim() !== '';
  });
  /** "Acreditado en su cuenta" once this correction posts, while the amount fits. */
  protected readonly after = computed(() => {
    this.values();
    const kind = this.kind();
    const amount = this.form.controls.amount.value;
    if (!kind || amount === null || !this.form.controls.amount.valid) return null;
    return creditedAfter(this.deposit.credited, kind, amount);
  });

  protected readonly targets = signal<SelectOption[]>([]);
  protected readonly targetsHint = signal<string | null>(null);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  private readonly differenceAccount = signal<AccountLookupResponse | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);
  private readonly requiredDimensions = computed(() => {
    const account = this.differenceAccount();
    const fields = new Set<DimensionField>();
    if (account?.requireCostCenter) fields.add('costCenterId');
    if (account?.requireBusinessLine) fields.add('businessLineId');
    if (account?.requireProject) fields.add('projectId');
    return fields;
  });

  ngOnInit(): void {
    this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.syncKind());
    void this.loadChoices();
  }

  /** The other account is required for `OTRA_CUENTA` only; the dimensions where "Diferencias de caja" requires them, for the others. */
  private syncKind(): void {
    const kind = this.kind();
    const { targetBankAccountId, amount } = this.form.controls;
    targetBankAccountId.setValidators(kind === 'OTRA_CUENTA' ? Validators.required : null);
    targetBankAccountId.updateValueAndValidity({ emitEvent: false });
    for (const field of ['costCenterId', 'businessLineId', 'projectId'] as const) {
      const control = this.form.controls[field];
      control.setValidators(
        kind !== 'OTRA_CUENTA' && this.canDimensions && this.requiredDimensions().has(field) ? Validators.required : null
      );
      control.updateValueAndValidity({ emitEvent: false });
    }
    amount.updateValueAndValidity({ emitEvent: false });
    // A2: a deposit moved whole to another account starts from what it still credits; the user may type less.
    if (kind === 'OTRA_CUENTA' && amount.value === null && this.deposit.credited > 0) amount.setValue(this.deposit.credited);
  }

  /** UC-POS-010 E3, E8: from 1 cent up to what the kind may take (the server checks it again under the deposit's lock). */
  private amountRange(control: AbstractControl<number | null>): ValidationErrors | null {
    const value = control.value;
    if (value === null) return null;
    if (value < 1) return { server: { key: 'sales.cash.correct.amountPositive', params: {} } };
    if (value > MAX_CORRECTION_AMOUNT) return { server: { key: 'core.fieldErrors.OUT_OF_RANGE', params: {} } };
    const kind = this.form?.controls.kind.value as CorrectionKind | null;
    if (!kind) return null;
    const available = correctionAvailable(this.deposit, kind);
    if (value <= available) return null;
    return {
      server: {
        key: kind === 'SOBRANTE' ? 'sales.cash.correct.aboveOverage' : 'sales.cash.correct.aboveCredited',
        params: { available: formatMoney(available), amount: formatMoney(this.deposit.amount) }
      }
    };
  }

  /** The company's other active bank accounts in GTQ (for `bank.read`), the dimensions, and "Diferencias de caja" with its defaults. */
  private async loadChoices(): Promise<void> {
    // A refused or failed lookup is said in the dialog (BR-AUTH-017), never read as "no dimensions" or "no account".
    const lookupFailed = (error: unknown) => {
      const refused = toApiError(error);
      this.failure.set({ key: errorKey(refused.code), params: { ...refused.params } });
    };
    const [accounts, dimensions, account] = await Promise.all([
      this.canBank ? this.loadTargets().catch(() => null) : Promise.resolve([]),
      this.canDimensions
        ? loadDimensionOptions(this.dim).catch((error: unknown) => {
            lookupFailed(error);
            return NO_DIMENSIONS;
          })
        : Promise.resolve(NO_DIMENSIONS),
      canLookUpAccounts((code) => this.store.can(code))
        ? this.loadDifferenceAccount().catch((error: unknown) => {
            lookupFailed(error);
            return null;
          })
        : Promise.resolve(null)
    ]);
    if (accounts === null) this.targetsHint.set(this.translate.instant('sales.cash.correct.targetsFailed') as string);
    else {
      this.targets.set(accounts);
      if (accounts.length === 0) this.targetsHint.set(this.translate.instant('sales.cash.correct.noTargets') as string);
    }
    this.dimensions.set(dimensions);
    this.differenceAccount.set(account);
    if (account) {
      const offer = (field: DimensionField, options: readonly ComboOption[], ref: { id: string; active: boolean } | null | undefined) => {
        if (ref?.active && !this.form.controls[field].value && options.some((option) => option.value === ref.id)) {
          this.form.controls[field].setValue(ref.id);
        }
      };
      offer('costCenterId', dimensions['cost-centers'], account.defaultCostCenter);
      offer('businessLineId', dimensions['business-lines'], account.defaultBusinessLine);
      offer('projectId', dimensions.projects, account.defaultProject);
    }
    this.syncKind();
  }

  private async loadTargets(): Promise<SelectOption[]> {
    const page = await firstValueFrom(this.tre.listBankAccounts({ query: { active: true, size: 200 } }));
    return page.items
      .filter((account) => account.currency === 'GTQ' && account.id !== this.deposit.bankAccount?.id)
      .map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }));
  }

  /** UC-COA-010 A1: the account `CASH_DIFFERENCE` names, with its flags and defaults, in one request. */
  private async loadDifferenceAccount(): Promise<AccountLookupResponse | null> {
    return (await lookUpAccountsByRole(this.coa, ['CASH_DIFFERENCE']))[0] ?? null;
  }

  protected dimensionHint(field: DimensionField): string {
    return this.translate.instant(
      this.requiredDimensions().has(field) ? 'sales.cash.close.dimensionRequired' : 'sales.form.optional'
    ) as string;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected goToSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.syncKind();
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = correctionBody({
      kind: value.kind as CorrectionKind,
      amount: value.amount!,
      reason: value.reason,
      targetBankAccountId: value.targetBankAccountId,
      costCenterId: value.costCenterId,
      businessLineId: value.businessLineId,
      projectId: value.projectId
    });
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.correctCashDeposit(
          { path: { id: this.session.id, depositId: this.deposit.id }, header: { 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      if (this.refused(toApiError(error))) return;
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal in words under the form; true when the dialog closed so the page reads the session again. */
  private refused(failure: ApiError): boolean {
    const params = { ...failure.params } as Record<string, unknown>;
    switch (failure.code) {
      case 'POS_SESSION_NOT_CLOSED':
      case 'POS_DEPOSIT_STATUS_INVALID':
        // E6, E7: the session or the deposit changed state elsewhere; the page shows what is stored now.
        this.dialogRef.close({ reload: true });
        return true;
      case 'POS_CORRECTION_ABOVE_DEPOSIT':
        // E8: what the deposit still credits now (another correction may have taken it first).
        this.failure.set({
          key: params['kind'] === 'SOBRANTE' ? 'sales.cash.correct.aboveOverage' : 'sales.cash.correct.aboveCredited',
          params: { available: formatMoney(Number(params['available'] ?? 0)), amount: formatMoney(this.deposit.amount) }
        });
        return false;
      case 'POS_CORRECTION_SAME_PERSON':
        // E5: the session's cashier, or whoever recorded the deposit (BR-POS-009 as revised).
        this.failure.set({
          key: params['role'] === 'DEPOSIT_AUTHOR' ? 'sales.cash.correct.barredAuthor' : 'sales.cash.correct.barred',
          params: {}
        });
        return false;
      case 'SAL_SYSTEM_ACCOUNT_MISSING':
        // E10: "Diferencias de caja" names no account; who may name it is pointed to "Cuentas del sistema" (UC-COA-007).
        this.failure.set({
          key: 'sales.cash.correct.roleMissing',
          params: { role: this.roleLabel(String(params['role'] ?? 'CASH_DIFFERENCE')) },
          systemAccounts: this.store.can('account.update')
        });
        return false;
      case 'JRN_LINE_DIMENSION_REQUIRED':
      case 'JRN_LINE_DIMENSION_INACTIVE': {
        const field = dimensionField(params['dimension']);
        if (field && field !== 'branchId') {
          this.form.controls[field].setErrors({
            server: {
              key: failure.code === 'JRN_LINE_DIMENSION_REQUIRED' ? 'sales.cash.close.dimensionRequired' : 'sales.form.dimensionInactive',
              params: {}
            }
          });
          this.form.controls[field].markAsTouched();
        }
        this.failure.set({ key: errorKey(failure.code), params });
        return false;
      }
      case 'JRN_PERIOD_CLOSED':
        this.failure.set({ key: 'sales.cash.periodClosed', params: { period: period(params) } });
        return false;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            const key =
              field.field === 'reason' && field.code === 'INVALID_FORMAT' ? 'sales.cash.correct.reasonOneLine' : fieldErrorKey(field.code);
            control?.setErrors({ server: { key, params: field.params } });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'sales.cash.invalid', params: {} });
          return false;
        }
        this.failure.set({ key: errorKey(failure.code), params });
        return false;
    }
  }

  private roleLabel(role: string): string {
    const key = `sales.role.${role}`;
    const text = this.translate.instant(key) as string;
    return text === key ? role : text;
  }
}
