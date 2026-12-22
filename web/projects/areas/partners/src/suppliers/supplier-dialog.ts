import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountResponse, SupplierRequest, SupplierResponse, SystemAccountResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { SupApi } from '@bba/api/sup';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  InfoTipComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SwitchComponent
} from '@bba/ui';
import { BANK_INSTITUTIONS } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { partnerFieldErrorKey } from '../common/field-errors';
import { roleOnly } from '../common/role-siblings';
import { clearedMarks, withMarksAgain } from '../common/verification-marks';
import {
  type GuardedRole,
  LOCAL_COUNTRY,
  ORIGINS,
  SUPPLIER_MARK_RULES,
  type SupplierOrigin,
  normaliseCountry,
  normaliseForeignTaxId,
  normaliseNit,
  originPrefill,
  payablesRole,
  restartsApproval,
  stoppedSensitive,
  supplierAccountOptions,
  vatRegimesOf
} from './supplier-rules';

export interface SupplierDialogData {
  /** The supplier to change, or null to request a new one. */
  readonly supplier: SupplierResponse | null;
}

type TextField =
  | 'legalName'
  | 'tradeName'
  | 'nit'
  | 'country'
  | 'foreignTaxId'
  | 'description'
  | 'products'
  | 'contactName'
  | 'email'
  | 'phone'
  | 'address'
  | 'bankName'
  | 'bankAccountNumber'
  | 'beneficiary'
  | 'creditDays';
type BoolField =
  'legalDocsReviewed' | 'dueDiligenceDone' | 'conflictOfInterestReviewed' | 'fiscalVerified' | 'bankVerified' | 'isrPaidDirectly';
type CodeField =
  'isrRegime' | 'vatRegime' | 'isrWithholdingMode' | 'usualPurchaseType' | 'currency' | 'paymentMethod' | 'bankAccountType' | 'bankCode';
type RefField =
  'suggestedCostCenterId' | 'debitAccountId' | 'vatCreditAccountId' | 'payablesAccountId' | 'isrWithheldAccountId' | 'paymentAccountId';

const CODES: Record<CodeField, readonly string[]> = {
  isrRegime: ['UTILIDADES', 'OPCIONAL_SIMPLIFICADO', 'PEQUENO', 'EXENTO', 'NO_RESIDENTE', 'OTRO'],
  vatRegime: ['GENERAL_12', 'PEQUENO', 'EXENTO', 'NO_APLICA'],
  isrWithholdingMode: ['NO_APLICA', 'AUTO', 'MANUAL'],
  usualPurchaseType: ['INVENTARIO', 'ACTIVO', 'GASTO'],
  currency: ['GTQ', 'USD'],
  paymentMethod: ['TRANSFERENCIA', 'ACH', 'CHEQUE', 'ELECTRONICO'],
  bankAccountType: ['MONETARIA', 'AHORRO'],
  /** BR-PAY-042: the list of banks, the codes of `@bba/widgets`' `BANK_INSTITUTIONS`. */
  bankCode: BANK_INSTITUTIONS.map((bank) => bank.code)
};
/** BR-SUP-008 as revised by slice T-SUP: CHEQUE, 0 days, GTQ; the two regimes have no default ("Por verificar"), both required. */
const DEFAULTS: Record<CodeField, string | null> = {
  isrRegime: null,
  vatRegime: null,
  isrWithholdingMode: 'NO_APLICA',
  usualPurchaseType: 'INVENTARIO',
  currency: 'GTQ',
  paymentMethod: 'CHEQUE',
  bankAccountType: 'MONETARIA',
  bankCode: null
};
/** The codes a supplier must have chosen (BR-SUP-008): `REQUIRED` from the API when left "Por verificar". */
const REQUIRED_CODES: readonly CodeField[] = ['isrRegime', 'vatRegime'];
const LIMITS: Record<Exclude<TextField, 'creditDays'>, number> = {
  legalName: 200,
  tradeName: 200,
  nit: 20,
  country: 2,
  foreignTaxId: 40,
  description: 500,
  products: 500,
  contactName: 120,
  email: 254,
  phone: 30,
  address: 300,
  bankName: 80,
  bankAccountNumber: 40,
  beneficiary: 200
};
/**
 * Each account field and the system role that applies when it is empty (BR-SUP-006, UC-COA-006). The payables' role depends on the
 * origin ([payablesRole]: an EXTERIOR supplier's is `SUPPLIERS_FOREIGN`, slice T-SUP).
 */
const ACCOUNT_ROLES: readonly { field: Exclude<RefField, 'suggestedCostCenterId'>; label: string; role: string | null }[] = [
  { field: 'debitAccountId', label: 'debitAccount', role: 'INVENTORY' },
  { field: 'vatCreditAccountId', label: 'vatCreditAccount', role: 'VAT_CREDIT' },
  { field: 'payablesAccountId', label: 'payablesAccount', role: 'SUPPLIERS' },
  { field: 'isrWithheldAccountId', label: 'isrWithheldAccount', role: 'ISR_WITHHELD' },
  { field: 'paymentAccountId', label: 'paymentAccount', role: 'BANK' }
];
const PAGE_SIZE = 200;

/**
 * "Nuevo proveedor" (UC-SUP-003) and "Editar" (UC-SUP-004), in the prototype's four groups: General, Fiscal, Contabilidad,
 * Crédito y pagos. A request sends every field with one `Idempotency-Key` for the dialog's life; a change sends only what
 * changed, and warns first when the change sends the supplier back to review (BR-SUP-001). The accounts and the cost centre are
 * offered to who may read them (`account.read`, `dimension.read`); others see them as they are. The IVA credit account may only be
 * the role's (BR-SUP-010, 2026-11-24), so it shows the system account instead of a picker, unless the supplier was saved with its
 * own one (offered alone, to see and clear it). A change of what a verification mark verified switches it off, as the API does
 * (BR-SUP-009, the legal name since 2026-11-24); switched on again it is sent and restarts approval. Closes with the saved supplier.
 *
 * Since slice T-SUP (BR-SUP-022, BR-SUP-008 as revised): a new supplier's origin, "Proveedor local" or "Proveedor del exterior",
 * chosen first and shown fixed on edit. A LOCAL supplier has a NIT and the country Guatemala; an EXTERIOR one a country (ISO code)
 * and a foreign tax id, and the origin pre-fills dollars, ISR "No residente" and IVA "No aplica" (V231 L27125). The regimes start
 * "Por verificar" and must be chosen; the defaults are CHEQUE, 0 days and quetzales. An EXTERIOR supplier's payables are the role
 * `SUPPLIERS_FOREIGN`'s account, shown as the system account, as the IVA credit account is.
 */
@Component({
  selector: 'bba-supplier-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    InfoTipComponent,
    SelectComponent,
    SwitchComponent,
    ComboboxComponent,
    KeyValueComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (baseline() ? 'partners.dialog.editTitle' : 'partners.dialog.newTitle') | translate: { name: baseline()?.legalName } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (baseline()?.status === 'RECHAZADO' && rejection(); as reason) {
            <bba-banner tone="warning">{{ 'partners.dialog.rejectedReason' | translate: { reason } }}</bba-banner>
          }
          @if (!baseline()) {
            <p class="text-secondary">{{ 'partners.dialog.note' | translate }}</p>
          }

          <section aria-labelledby="sup-general">
            <h3 class="text-section" id="sup-general">{{ 'partners.page.general' | translate }}</h3>
            <div class="grid">
              @if (baseline(); as current) {
                <bba-key-value
                  class="wide"
                  data-testid="origin-fixed"
                  [items]="[{ label: 'partners.fields.origin' | translate, value: 'partners.codes.origin.' + current.origin | translate }]"
                />
              } @else {
                <bba-select
                  class="wide"
                  data-testid="origin"
                  [label]="'partners.fields.origin' | translate"
                  [control]="origin"
                  [options]="originOptions"
                  [hint]="'partners.dialog.originHint' | translate"
                />
              }
              <bba-field
                class="wide"
                [label]="'partners.fields.legalName' | translate"
                [control]="text('legalName')"
                [maxLength]="limit('legalName')"
                name="legalName"
              />
              <bba-field
                [label]="'partners.fields.tradeName' | translate"
                [control]="text('tradeName')"
                [maxLength]="limit('tradeName')"
                name="tradeName"
              />
              @if (exterior()) {
                <bba-field
                  [label]="'partners.fields.country' | translate"
                  [control]="text('country')"
                  [maxLength]="limit('country')"
                  name="country"
                  [hint]="'partners.dialog.countryHint' | translate"
                />
                <bba-field
                  [label]="'partners.fields.foreignTaxId' | translate"
                  [control]="text('foreignTaxId')"
                  [maxLength]="limit('foreignTaxId')"
                  name="foreignTaxId"
                  [hint]="'partners.dialog.foreignTaxIdHint' | translate"
                />
              } @else {
                <bba-field
                  [label]="'partners.fields.nit' | translate"
                  [control]="text('nit')"
                  [maxLength]="limit('nit')"
                  name="nit"
                  [hint]="'partners.dialog.nitHint' | translate"
                />
              }
              <bba-field
                class="wide"
                [label]="'partners.fields.products' | translate"
                [control]="text('products')"
                [maxLength]="limit('products')"
                name="products"
              />
              <bba-field
                class="wide"
                [label]="'partners.fields.description' | translate"
                [control]="text('description')"
                [maxLength]="limit('description')"
                [multiline]="true"
                name="description"
              />
              <bba-field
                [label]="'partners.fields.contactName' | translate"
                [control]="text('contactName')"
                [maxLength]="limit('contactName')"
                name="contactName"
              />
              <bba-field
                [label]="'partners.fields.email' | translate"
                type="email"
                [control]="text('email')"
                [maxLength]="limit('email')"
                name="email"
              />
              <bba-field
                [label]="'partners.fields.phone' | translate"
                [control]="text('phone')"
                [maxLength]="limit('phone')"
                name="phone"
              />
              <bba-field
                class="wide"
                [label]="'partners.fields.address' | translate"
                [control]="text('address')"
                [maxLength]="limit('address')"
                name="address"
              />
            </div>
          </section>

          <section aria-labelledby="sup-fiscal">
            <h3 class="text-section" id="sup-fiscal">
              {{ 'partners.page.fiscal' | translate
              }}<bba-info-tip text="partners.dialog.fiscalTip" [topic]="'partners.page.fiscal' | translate" />
            </h3>
            <div class="grid">
              @for (field of fiscalCodes; track field) {
                <bba-select
                  [attr.data-field]="field"
                  [label]="'partners.fields.' + field | translate"
                  [control]="code(field)"
                  [options]="field === 'vatRegime' ? vatOptions() : options[field]"
                  [emptyLabel]="required(field) ? ('partners.dialog.toVerify' | translate) : null"
                  [hint]="required(field) ? ('partners.dialog.regimeHint' | translate) : null"
                />
              }
            </div>
            <div class="switches">
              <bba-switch [label]="'partners.fields.isrPaidDirectly' | translate" [control]="flag('isrPaidDirectly')" />
            </div>
            <h4 class="text-caption marks">
              {{ 'partners.dialog.marks' | translate
              }}<bba-info-tip text="partners.dialog.marksTip" [topic]="'partners.dialog.marks' | translate" />
            </h4>
            <div class="switches">
              @for (field of marks; track field) {
                <bba-switch [attr.data-field]="field" [label]="'partners.fields.' + field | translate" [control]="flag(field)" />
              }
            </div>
            @if (markCleared().includes('fiscalVerified')) {
              <bba-banner tone="info" data-testid="mark-cleared-fiscalVerified">{{
                'partners.dialog.markCleared' | translate: { mark: ('partners.fields.fiscalVerified' | translate) }
              }}</bba-banner>
            }
          </section>

          <section aria-labelledby="sup-accounting">
            <h3 class="text-section" id="sup-accounting">{{ 'partners.page.accounting' | translate }}</h3>
            <div class="grid">
              <bba-select
                [label]="'partners.fields.usualPurchaseType' | translate"
                [control]="code('usualPurchaseType')"
                [options]="options.usualPurchaseType"
              />
              @if (canCostCenters) {
                <bba-select
                  [label]="'partners.fields.suggestedCostCenter' | translate"
                  [control]="ref('suggestedCostCenterId')"
                  [options]="costCenters()"
                  [emptyLabel]="'partners.dialog.noCostCenter' | translate"
                />
              }
              @if (canAccounts) {
                @for (account of accountFields; track account.field) {
                  @if (systemOnly(account.field, roleOf(account))) {
                    <bba-key-value class="wide" [attr.data-field]="account.field" [items]="systemItems(account.label, roleOf(account))" />
                  } @else {
                    <bba-combobox
                      class="wide"
                      [attr.data-field]="account.field"
                      [label]="'partners.fields.' + account.label | translate"
                      [control]="ref(account.field)"
                      [options]="optionsFor(account.field)"
                      [hint]="hintFor(roleOf(account))"
                    />
                  }
                }
              }
            </div>
          </section>

          <section aria-labelledby="sup-credit">
            <h3 class="text-section" id="sup-credit">{{ 'partners.page.credit' | translate }}</h3>
            <div class="grid">
              <bba-money-input
                [label]="'partners.fields.creditLimit' | translate"
                [control]="creditLimit"
                name="creditLimit"
                [hint]="'partners.dialog.creditLimitHint' | translate"
              />
              <bba-field
                [label]="'partners.fields.creditDays' | translate"
                [control]="text('creditDays')"
                inputMode="numeric"
                [maxLength]="3"
                name="creditDays"
              />
              <bba-select [label]="'partners.fields.currency' | translate" [control]="code('currency')" [options]="options.currency" />
              <bba-select
                [label]="'partners.fields.paymentMethod' | translate"
                [control]="code('paymentMethod')"
                [options]="options.paymentMethod"
              />
              <bba-field
                [label]="'partners.fields.bankName' | translate"
                [control]="text('bankName')"
                [maxLength]="limit('bankName')"
                name="bankName"
              />
              <bba-select [label]="'partners.fields.bankCode' | translate" [control]="code('bankCode')" [options]="options.bankCode" />
              <bba-select
                [label]="'partners.fields.bankAccountType' | translate"
                [control]="code('bankAccountType')"
                [options]="options.bankAccountType"
              />
              <bba-field
                [label]="'partners.fields.bankAccountNumber' | translate"
                [control]="text('bankAccountNumber')"
                [maxLength]="limit('bankAccountNumber')"
                name="bankAccountNumber"
              />
              <bba-field
                [label]="'partners.fields.beneficiary' | translate"
                [control]="text('beneficiary')"
                [maxLength]="limit('beneficiary')"
                name="beneficiary"
              />
            </div>
            <div class="switches">
              <bba-switch data-field="bankVerified" [label]="'partners.fields.bankVerified' | translate" [control]="flag('bankVerified')" />
            </div>
            @if (markCleared().includes('bankVerified')) {
              <bba-banner tone="info" data-testid="mark-cleared-bankVerified">{{
                'partners.dialog.markCleared' | translate: { mark: ('partners.fields.bankVerified' | translate) }
              }}</bba-banner>
            }
          </section>

          @if (stopped()) {
            <bba-banner tone="warning" data-testid="stopped-warning">{{ 'partners.dialog.stoppedWarning' | translate }}</bba-banner>
          }
          @if (restarts()) {
            <bba-banner tone="warning" data-testid="restart-warning">{{ 'partners.dialog.restartWarning' | translate }}</bba-banner>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'partners.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="baseline() ? 'check' : 'send'"
          data-testid="save-supplier"
          [label]="(baseline() ? 'partners.dialog.save' : 'partners.dialog.submit') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    section {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    h3,
    h4 {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(14rem, 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .wide {
      grid-column: 1 / -1;
    }
    .switches {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class SupplierDialog implements OnInit {
  private readonly data = inject<SupplierDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SupplierDialog, SupplierResponse>>(MatDialogRef);
  private readonly api = inject(SupApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly baseline = signal<SupplierResponse | null>(this.data.supplier);
  protected readonly canAccounts = this.session.can('account.read');
  protected readonly canCostCenters = this.session.can('dimension.read');
  protected readonly accountFields = ACCOUNT_ROLES;
  protected readonly fiscalCodes: CodeField[] = ['isrRegime', 'vatRegime', 'isrWithholdingMode'];
  protected readonly marks: BoolField[] = ['fiscalVerified', 'legalDocsReviewed', 'dueDiligenceDone', 'conflictOfInterestReviewed'];
  protected readonly options = Object.fromEntries(
    (Object.keys(CODES) as CodeField[]).map((field) => [
      field,
      CODES[field].map((value) => ({ value, label: this.translate.instant(`partners.codes.${field}.${value}`) as string }))
    ])
  ) as Record<CodeField, SelectOption[]>;
  /** The origin: chosen for a new supplier, the stored one on edit (it never changes, BR-SUP-022). */
  protected readonly origin = new FormControl<string | null>(this.data.supplier?.origin ?? 'LOCAL');
  protected readonly originOptions: SelectOption[] = ORIGINS.map((value) => ({
    value,
    label: this.translate.instant(`partners.codes.origin.${value}`) as string
  }));
  private readonly originValue = signal<SupplierOrigin>(this.data.supplier?.origin ?? 'LOCAL');
  protected readonly exterior = computed(() => this.originValue() === 'EXTERIOR');
  protected readonly vatOptions = computed<SelectOption[]>(() => {
    const allowed: readonly string[] = vatRegimesOf(this.originValue());
    return this.options.vatRegime.filter((option) => allowed.includes(option.value));
  });
  protected readonly accounts = signal<ComboOption[]>([]);
  /** The payables and IVA credit pickers' own lists (BR-SUP-010); a field without one offers [accounts]. */
  private readonly guarded = signal<Partial<Record<RefField, ComboOption[]>>>({});
  protected readonly costCenters = signal<SelectOption[]>([]);
  private readonly systemAccounts = signal<SystemAccountResponse[]>([]);
  /** Whether the system accounts were read (the read-only IVA line tells "not defined" from "unknown"). */
  private readonly systemKnown = signal(false);
  /** Marks the change clears (BR-SUP-009), switched off in the form when the change first touches what they verified. */
  private cleared = new Set<string>();
  protected readonly markCleared = signal<string[]>([]);

  protected readonly form = new FormGroup<Record<string, AbstractControl>>({
    ...Object.fromEntries(
      (Object.keys(LIMITS) as (keyof typeof LIMITS)[]).map((field) => [
        field,
        new FormControl('', {
          nonNullable: true,
          validators: [Validators.maxLength(LIMITS[field]), ...(field === 'legalName' ? [Validators.required] : [])]
        })
      ])
    ),
    creditDays: new FormControl('0', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^\d{1,3}$/)] }),
    ...Object.fromEntries(
      (
        [
          'legalDocsReviewed',
          'dueDiligenceDone',
          'conflictOfInterestReviewed',
          'fiscalVerified',
          'bankVerified',
          'isrPaidDirectly'
        ] as BoolField[]
      ).map((field) => [field, new FormControl(false, { nonNullable: true })])
    ),
    ...Object.fromEntries(
      (Object.keys(CODES) as CodeField[]).map((field) => [
        field,
        new FormControl<string | null>(DEFAULTS[field], REQUIRED_CODES.includes(field) ? Validators.required : null)
      ])
    ),
    ...Object.fromEntries(
      (['suggestedCostCenterId', ...ACCOUNT_ROLES.map((a) => a.field)] as RefField[]).map((field) => [
        field,
        new FormControl<string | null>(null)
      ])
    )
  });
  protected readonly creditLimit = new FormControl<number | null>(0, { validators: [Validators.required, Validators.min(0)] });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The fields that differ from the stored supplier, with their values (a mark is sensitive only when switched on). */
  private readonly changed = signal<Record<string, unknown>>({});
  protected readonly restarts = computed(() => restartsApproval(this.baseline()?.status ?? null, this.changed()));
  protected readonly stopped = computed(() => stoppedSensitive(this.baseline()?.status ?? null, this.changed()));
  protected readonly rejection = computed(() => {
    const round = this.baseline();
    return round?.status === 'RECHAZADO'
      ? ((this.data.supplier as SupplierResponse & { rounds?: { steps: { reason: string | null }[] }[] }).rounds?.[0]?.steps.find(
          (s) => s.reason
        )?.reason ?? null)
      : null;
  });

  ngOnInit(): void {
    if (this.baseline()) this.fill(this.baseline()!);
    else this.applyOrigin('LOCAL');
    this.identifiersFor(this.originValue());
    this.origin.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (this.baseline() || (value !== 'LOCAL' && value !== 'EXTERIOR')) return;
      this.applyOrigin(value);
    });
    const refresh = (): void => {
      this.syncMarks();
      this.changed.set(this.diff());
    };
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(refresh);
    this.creditLimit.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(refresh);
    if (this.canAccounts) void this.loadAccounts();
    if (this.canCostCenters) void this.loadCostCenters();
  }

  protected text(field: TextField): FormControl<string> {
    return this.form.get(field) as FormControl<string>;
  }

  protected flag(field: BoolField): FormControl<boolean> {
    return this.form.get(field) as FormControl<boolean>;
  }

  protected code(field: CodeField): FormControl<string | null> {
    return this.form.get(field) as FormControl<string | null>;
  }

  protected ref(field: RefField): FormControl<string | null> {
    return this.form.get(field) as FormControl<string | null>;
  }

  protected limit(field: keyof typeof LIMITS): number {
    return LIMITS[field];
  }

  protected required(field: CodeField): boolean {
    return REQUIRED_CODES.includes(field);
  }

  /** The system role an account field means when empty: the payables' by origin (BR-SUP-010 as widened, slice T-SUP). */
  protected roleOf(account: { field: RefField; role: string | null }): string | null {
    return account.field === 'payablesAccountId' ? payablesRole(this.originValue()) : account.role;
  }

  /**
   * A new supplier's origin chosen (V231 L27125): the identifiers it needs, and its pre-fill of the country, the currency and the
   * regimes. The payables account chosen for the other origin is cleared, since an EXTERIOR supplier's is the role's (BR-SUP-010).
   */
  private applyOrigin(origin: SupplierOrigin): void {
    this.originValue.set(origin);
    const prefill = originPrefill(origin);
    this.text('country').setValue(prefill.country ?? '');
    this.code('currency').setValue(prefill.currency);
    this.code('isrRegime').setValue(prefill.isrRegime);
    this.code('vatRegime').setValue(prefill.vatRegime);
    this.ref('payablesAccountId').setValue(null);
    if (origin === 'EXTERIOR') this.text('nit').setValue('');
    else this.text('foreignTaxId').setValue('');
    this.identifiersFor(origin);
  }

  /** BR-SUP-022 in the form: a LOCAL supplier needs its NIT; an EXTERIOR one its country (two letters, not GT) and foreign tax id. */
  private identifiersFor(origin: SupplierOrigin): void {
    const nit = this.text('nit');
    const country = this.text('country');
    const foreign = this.text('foreignTaxId');
    nit.setValidators([Validators.maxLength(LIMITS.nit), ...(origin === 'LOCAL' ? [Validators.required] : [])]);
    country.setValidators(
      origin === 'EXTERIOR'
        ? [
            Validators.required,
            Validators.pattern(/^\s*[A-Za-z]{2}\s*$/),
            (control) => (normaliseCountry(String(control.value)) === LOCAL_COUNTRY ? { local: true } : null)
          ]
        : []
    );
    foreign.setValidators(origin === 'EXTERIOR' ? [Validators.required, Validators.maxLength(LIMITS.foreignTaxId)] : []);
    for (const control of [nit, country, foreign]) control.updateValueAndValidity({ emitEvent: false });
  }

  protected optionsFor(field: RefField): ComboOption[] {
    return this.guarded()[field] ?? this.accounts();
  }

  /**
   * Whether [field] shows the system account instead of a picker: the IVA credit account may only be the role's (BR-SUP-010,
   * 2026-11-24), so a supplier without an own one has nothing to choose. One saved with its own keeps the picker, to see and clear it.
   */
  protected systemOnly(field: RefField, role: string | null): boolean {
    const current = this.baseline();
    const own = current ? (this.valuesOf(current) as Record<string, unknown>)[field] : null;
    return role !== null && roleOnly(role) && !own;
  }

  /** The read-only line of [systemOnly]: "Cuenta del sistema: 112020101 IVA por cobrar", under the field's label. */
  protected systemItems(label: string, role: string | null): KeyValueItem[] {
    const t = (key: string, params?: Record<string, unknown>): string => this.translate.instant(key, params) as string;
    const account = this.systemAccounts().find((item) => item.role === role)?.account;
    const value = !this.systemKnown()
      ? t('partners.page.systemAccountUnnamed')
      : account
        ? t('partners.page.systemAccount', { code: account.code, name: account.name })
        : t('partners.page.noSystemAccount');
    return [{ label: t(`partners.fields.${label}`), value }];
  }

  /** "Si queda vacía: 211010101 Proveedores…", from the company's system accounts. */
  protected hintFor(role: string | null): string {
    const account = this.systemAccounts().find((item) => item.role === role)?.account;
    return account
      ? (this.translate.instant('partners.dialog.accountHint', { account: `${account.code} ${account.name}` }) as string)
      : (this.translate.instant('partners.dialog.accountHintSystem') as string);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    this.creditLimit.markAsTouched();
    if (this.form.invalid || this.creditLimit.invalid) {
      if (REQUIRED_CODES.some((field) => this.code(field).invalid))
        this.failure.set({ key: 'partners.dialog.regimesRequired', params: {} });
      else if (this.text('country').hasError('local')) this.failure.set({ key: 'partners.dialog.countryLocal', params: {} });
      return;
    }
    const current = this.baseline();
    const body = current ? this.diff() : this.request();
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(this.api.updateSupplier({ path: { id: current.id } }, body))
        : await firstValueFrom(this.api.createSupplier({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // Reload the supplier so the next save compares with what is stored now and sends its version (UC-SUP-004 E2).
        this.baseline.set(await firstValueFrom(this.api.getSupplier({ path: { id: current.id } })));
        this.cleared = new Set();
        this.syncMarks();
        this.changed.set(this.diff());
        this.failure.set({ key: 'partners.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = field.field === 'creditLimit' ? this.creditLimit : this.form.get(field.field);
          control?.setErrors({ server: { key: this.fieldErrorKey(field.field, field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: this.fieldErrorKey(first.field, first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /**
   * A field error's text; a NIT already used reads "Ya existe otro proveedor con ese NIT." (BR-SUP-007), a foreign tax id already
   * used in that country "Ya existe otro proveedor de ese país con esa identificación." (UC-SUP-003 E3, slice T-SUP).
   */
  private fieldErrorKey(field: string, code: string): string {
    if (field === 'foreignTaxId' && code === 'NOT_UNIQUE') return 'partners.dialog.foreignTaxIdTaken';
    return partnerFieldErrorKey('partners.dialog.nitTaken', field, code);
  }

  /**
   * BR-SUP-009 in the form: when the change first touches what a mark that is on verified, its switch goes off (the API clears it);
   * when the change no longer touches it, the switch shows the stored mark again.
   */
  private syncMarks(): void {
    const current = this.baseline();
    if (!current) return;
    const stored = this.valuesOf(current) as Record<string, unknown>;
    const now = new Set(clearedMarks(SUPPLIER_MARK_RULES, this.rawDiff(), stored));
    for (const mark of now) if (!this.cleared.has(mark)) this.flag(mark as BoolField).setValue(false, { emitEvent: false });
    for (const mark of this.cleared) if (!now.has(mark)) this.flag(mark as BoolField).setValue(stored[mark] === true, { emitEvent: false });
    this.cleared = now;
    this.markCleared.set([...now].filter((mark) => !this.flag(mark as BoolField).value));
  }

  /** The body of a request: every field, an empty text left out (UC-SUP-003). */
  private request(): SupplierRequest {
    const value = this.values();
    return Object.fromEntries(Object.entries(value).filter(([, v]) => v !== null && v !== '')) as SupplierRequest;
  }

  /**
   * The fields that differ from the stored supplier (UC-SUP-004): a cleared text or reference is sent as null. A mark the change
   * clears but the form holds on is sent as `true`: marked again in the same change (BR-SUP-009), which restarts approval.
   */
  private diff(): SupplierRequest {
    const current = this.baseline();
    if (!current) return {} as SupplierRequest;
    return withMarksAgain(SUPPLIER_MARK_RULES, this.rawDiff(), this.valuesOf(current), this.values()) as SupplierRequest;
  }

  /** The fields whose value differs from the stored supplier's. */
  private rawDiff(): SupplierRequest {
    const current = this.baseline();
    if (!current) return {} as SupplierRequest;
    const stored = this.valuesOf(current);
    const value = this.values();
    return Object.fromEntries(
      Object.entries(value).filter(([field, v]) => v !== (stored as Record<string, unknown>)[field])
    ) as SupplierRequest;
  }

  /** The form as a request body, empty texts as null. */
  private values(): Record<string, string | number | boolean | null> {
    const raw = this.form.getRawValue() as Record<string, string | boolean | null>;
    const out: Record<string, string | number | boolean | null> = {};
    for (const [field, v] of Object.entries(raw)) {
      if (field === 'creditDays') out[field] = Number(v);
      else if (typeof v === 'string') out[field] = v.trim() === '' ? null : this.normalised(field, v);
      else out[field] = v;
    }
    out['creditLimit'] = this.creditLimit.value;
    out['origin'] = this.originValue();
    if (this.originValue() === 'LOCAL') {
      out['nit'] = out['nit'] ?? null;
      out['country'] = LOCAL_COUNTRY;
      out['foreignTaxId'] = null;
    } else out['nit'] = null;
    return out;
  }

  /** A text as the API stores it: the NIT, the country and the foreign tax id normalised (BR-SUP-007, BR-SUP-022). */
  private normalised(field: string, text: string): string {
    if (field === 'nit') return normaliseNit(text);
    if (field === 'country') return normaliseCountry(text);
    if (field === 'foreignTaxId') return normaliseForeignTaxId(text);
    return text.trim();
  }

  /** A stored supplier in the shape of [values]. */
  private valuesOf(s: SupplierResponse): Record<string, string | number | boolean | null> {
    return {
      legalName: s.legalName,
      tradeName: s.tradeName ?? null,
      nit: s.nit ?? null,
      origin: s.origin,
      country: s.country,
      foreignTaxId: s.foreignTaxId ?? null,
      description: s.description ?? null,
      products: s.products ?? null,
      contactName: s.contactName ?? null,
      email: s.email ?? null,
      phone: s.phone ?? null,
      address: s.address ?? null,
      bankName: s.bankName ?? null,
      bankAccountNumber: s.bankAccountNumber ?? null,
      beneficiary: s.beneficiary ?? null,
      creditDays: s.creditDays,
      legalDocsReviewed: s.legalDocsReviewed,
      dueDiligenceDone: s.dueDiligenceDone,
      conflictOfInterestReviewed: s.conflictOfInterestReviewed,
      fiscalVerified: s.fiscalVerified,
      bankVerified: s.bankVerified,
      isrPaidDirectly: s.isrPaidDirectly,
      isrRegime: s.isrRegime,
      vatRegime: s.vatRegime,
      isrWithholdingMode: s.isrWithholdingMode,
      usualPurchaseType: s.usualPurchaseType,
      currency: s.currency,
      paymentMethod: s.paymentMethod,
      bankAccountType: s.bankAccountType,
      bankCode: s.bankCode ?? null,
      suggestedCostCenterId: s.suggestedCostCenter?.id ?? null,
      debitAccountId: s.debitAccount?.id ?? null,
      vatCreditAccountId: s.vatCreditAccount?.id ?? null,
      payablesAccountId: s.payablesAccount?.id ?? null,
      isrWithheldAccountId: s.isrWithheldAccount?.id ?? null,
      paymentAccountId: s.paymentAccount?.id ?? null,
      creditLimit: s.creditLimit
    };
  }

  private fill(s: SupplierResponse): void {
    const values = this.valuesOf(s);
    for (const [field, v] of Object.entries(values)) {
      if (field === 'origin') continue;
      if (field === 'creditLimit') this.creditLimit.setValue(v as number, { emitEvent: false });
      else
        this.form
          .get(field)
          ?.setValue(field === 'creditDays' ? String(v) : typeof v === 'string' || v === null ? (v ?? '') : v, { emitEvent: false });
    }
    for (const field of ['suggestedCostCenterId', ...ACCOUNT_ROLES.map((a) => a.field)]) {
      this.form.get(field)?.setValue((values as Record<string, string | null>)[field], { emitEvent: false });
    }
  }

  /**
   * The active posting accounts (BR-SUP-006), the system accounts for the hints, and the payables and IVA credit pickers narrowed
   * to what BR-SUP-010 allows (UC-SUP-003 E4 "Web"). Without the system accounts those two offer every active posting account and
   * the API refuses what the rule does not allow.
   */
  private async loadAccounts(): Promise<void> {
    const all: AccountResponse[] = [];
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
        all.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      this.accounts.set(
        all
          .filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE')
          .map((account) => ({ value: account.id, code: account.code, label: account.name }))
      );
    } catch {
      this.accounts.set([]);
      return;
    }
    let system: SystemAccountResponse[] | null = null;
    try {
      system = (await firstValueFrom(this.coa.listSystemAccounts())).items;
      this.systemAccounts.set(system);
      this.systemKnown.set(true);
    } catch {
      system = null;
    }
    const banks = await this.bankLedgerIds();
    const supplier = this.baseline();
    const guarded: [RefField, GuardedRole, string | null][] = [
      ['payablesAccountId', payablesRole(this.originValue()), supplier?.payablesAccount?.id ?? null],
      ['vatCreditAccountId', 'VAT_CREDIT', supplier?.vatCreditAccount?.id ?? null]
    ];
    const lists: Partial<Record<RefField, ComboOption[]>> = {};
    for (const [field, role, current] of guarded) {
      const options = supplierAccountOptions(all, role, system, banks, current);
      if (options) lists[field] = options;
    }
    this.guarded.set(lists);
  }

  /** The bank accounts' ledger accounts, for who may list them (`bank.read`); the API refuses the others (BR-SUP-010). */
  private async bankLedgerIds(): Promise<Set<string>> {
    const ids = new Set<string>();
    if (!this.session.can('bank.read')) return ids;
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.treasury.listBankAccounts({ query: { page, size: PAGE_SIZE } }));
        for (const bank of answer.items) ids.add(bank.ledgerAccount.id);
        if (!answer.page.hasNext) return ids;
      }
    } catch {
      return ids;
    }
  }

  private async loadCostCenters(): Promise<void> {
    try {
      const answer = await firstValueFrom(
        this.dim.listDimensionValues({ path: { kind: 'cost-centers' }, query: { active: true, size: PAGE_SIZE } })
      );
      this.costCenters.set(answer.items.map((center) => ({ value: center.id, label: `${center.code} ${center.name}` })));
    } catch {
      this.costCenters.set([]);
    }
  }
}
