import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountResponse, CustomerDimensionRef, CustomerRequest, CustomerResponse, SystemAccountResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  SwitchComponent
} from '@bba/ui';
import { type DimensionOptions, type LineDimension, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { partnerFieldErrorKey } from '../common/field-errors';
import { roleOnly } from '../common/role-siblings';
import { clearedMarks, withMarksAgain } from '../common/verification-marks';
import { normaliseNit } from '../suppliers/supplier-rules';
import {
  ACCOUNT_ROLES,
  type AccountField,
  CUSTOMER_MARK_RULES,
  CUSTOMER_TYPES,
  type CustomerSegment,
  FINAL_CONSUMER_FIELDS,
  SEGMENTS,
  codeRequired,
  creditAllowed,
  cuiAllowed,
  customerAccountOptions,
  normaliseCui,
  rejectionOf,
  restartsApproval,
  stoppedSensitive
} from './customer-rules';

export interface CustomerDialogData {
  /** The customer to change, or null to request a new one. */
  readonly customer: CustomerResponse | null;
  /** 15a (UC-SAL-003 A13): a new customer's name and NIT taken from a quote's prospect, editable. */
  readonly prefill?: { readonly legalName: string; readonly nit: string | null };
}

type TextField = 'legalName' | 'tradeName' | 'nit' | 'employeeCode' | 'contactName' | 'email' | 'phone' | 'address' | 'exemptionDocument';
type DimensionField = 'defaultBranchId' | 'costCenterId' | 'businessLineId' | 'projectId';

const LIMITS: Record<TextField, number> = {
  legalName: 200,
  tradeName: 200,
  nit: 20,
  employeeCode: 20,
  contactName: 120,
  email: 254,
  phone: 30,
  address: 300,
  exemptionDocument: 60
};
const MAX_DAYS = 365;
/** Each dimension field, its kind (UC-DIM) and the customer's reference it reads. */
const DIMENSIONS: readonly {
  field: DimensionField;
  kind: LineDimension;
  ref: 'defaultBranch' | 'costCenter' | 'businessLine' | 'project';
}[] = [
  { field: 'defaultBranchId', kind: 'branches', ref: 'defaultBranch' },
  { field: 'costCenterId', kind: 'cost-centers', ref: 'costCenter' },
  { field: 'businessLineId', kind: 'business-lines', ref: 'businessLine' },
  { field: 'projectId', kind: 'projects', ref: 'project' }
];
const PAGE_SIZE = 200;

/**
 * "Nuevo cliente" (UC-CLI-003) and "Editar" (UC-CLI-004), parallel to the supplier's dialog, in the prototype's five groups as
 * sections: General, Crédito, Fiscal, Contabilidad, Sucursal y dimensiones. A new customer is "de contado" and "afecto" by default
 * (BR-CLI-003); a credit customer needs a limit and days above 0, an exempt one its constancia and validity (BR-SAL-007), and the
 * body says so (cash sends 0 and 0, not exempt sends no constancia). A request sends every field with one `Idempotency-Key` for the
 * dialog's life; a change sends only what changed and warns first when it sends the customer back to review (BR-CLI-004, the fiscal
 * mark switched on among them). The three accounts offer only what BR-CLI-012 allows: the IVA debit account may only be the role's,
 * so it shows the system account instead of a picker (a picker stays, offering only the stored account, for a customer saved with an
 * own one). A change of the NIT or the legal name switches "perfil fiscal verificado" off, as the API does (BR-CLI-011); switched on
 * again it is sent, and the change restarts approval. Since T-AR (BR-CLI-013, in place of slice 12d's "Asociado") "Segmento", required:
 * a SOCIO needs its "Código de empleado", an EMPLEADO or PUBLICO is cash only (the credit select is held on "De contado"), and an
 * ANTERIOR customer (from before the segments) shows its segment until one is chosen, never offered back; and for a "Persona
 * individual" a CUI in place of the NIT (BR-CLI-002 as revised). Each a sensitive change (BR-CLI-004). The consumer final's dialog
 * offers only its five contact fields (BR-CLI-007): its segment PUBLICO is fixed. Since slice 14f stage 4 the switch "Agente de
 * retención de IVA" (BR-CLI-017), off by default, also a sensitive change: on an active customer the restart warning says so.
 * Closes with the saved customer.
 */
@Component({
  selector: 'bba-customer-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    SwitchComponent,
    ComboboxComponent,
    KeyValueComponent,
    MoneyInputComponent,
    DateInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{
        (baseline() ? 'partners.customers.dialog.editTitle' : 'partners.customers.dialog.newTitle')
          | translate: { name: baseline()?.legalName }
      }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (baseline()?.status === 'RECHAZADO' && rejection(); as reason) {
            <bba-banner tone="warning" data-testid="rejected-reason">{{
              'partners.dialog.rejectedReason' | translate: { reason }
            }}</bba-banner>
          }
          @if (!baseline()) {
            <p class="text-secondary">{{ 'partners.customers.dialog.note' | translate }}</p>
          }
          @if (finalConsumer) {
            <bba-banner tone="info" data-testid="final-consumer-note">{{
              'partners.customers.dialog.finalConsumerNote' | translate
            }}</bba-banner>
          }

          <section aria-labelledby="cli-general">
            <h3 class="text-section" id="cli-general">{{ 'partners.page.general' | translate }}</h3>
            <div class="grid">
              @if (!finalConsumer) {
                <bba-field
                  class="wide"
                  [label]="'partners.fields.legalName' | translate"
                  [control]="text('legalName')"
                  [maxLength]="limit('legalName')"
                  name="legalName"
                />
              }
              <bba-field
                [label]="'partners.fields.tradeName' | translate"
                [control]="text('tradeName')"
                [maxLength]="limit('tradeName')"
                name="tradeName"
              />
              @if (!finalConsumer) {
                <bba-select
                  data-field="segment"
                  [label]="'partners.customers.fields.segment' | translate"
                  [control]="code('segment')"
                  [options]="segmentOptions"
                  [hint]="'partners.customers.dialog.segmentHint' | translate"
                />
                @if (showCode()) {
                  <bba-field
                    data-field="employeeCode"
                    [label]="'partners.customers.fields.employeeCode' | translate"
                    [control]="text('employeeCode')"
                    [maxLength]="limit('employeeCode')"
                    name="employeeCode"
                    [hint]="'partners.customers.dialog.employeeCodeHint' | translate"
                  />
                }
                @if (person()) {
                  <bba-select
                    data-field="idKind"
                    [label]="'partners.customers.fields.idKind' | translate"
                    [control]="code('idKind')"
                    [options]="idKinds"
                  />
                }
                <bba-field
                  [label]="(cui() ? 'partners.customers.fields.cui' : 'partners.fields.nit') | translate"
                  [control]="text('nit')"
                  [maxLength]="limit('nit')"
                  name="nit"
                  [hint]="(cui() ? 'partners.customers.dialog.cuiHint' : 'partners.dialog.nitHint') | translate"
                />
              }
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

          @if (!finalConsumer) {
            <section aria-labelledby="cli-credit">
              <h3 class="text-section" id="cli-credit">{{ 'partners.customers.sections.credit' | translate }}</h3>
              <div class="grid">
                <bba-select
                  data-field="creditEnabled"
                  [label]="'partners.customers.fields.creditMode' | translate"
                  [control]="code('creditMode')"
                  [options]="creditModes"
                  [hint]="cashOnly() ? (cashOnlyKey() | translate) : null"
                />
                @if (credit()) {
                  <bba-money-input
                    [label]="'partners.customers.fields.creditLimit' | translate"
                    [control]="creditLimit"
                    name="creditLimit"
                  />
                  <bba-field
                    [label]="'partners.fields.creditDays' | translate"
                    [control]="text('creditDays')"
                    inputMode="numeric"
                    [maxLength]="3"
                    name="creditDays"
                  />
                }
              </div>
            </section>

            <section aria-labelledby="cli-fiscal">
              <h3 class="text-section" id="cli-fiscal">{{ 'partners.page.fiscal' | translate }}</h3>
              <div class="grid">
                <bba-select
                  [label]="'partners.customers.fields.customerType' | translate"
                  [control]="code('customerType')"
                  [options]="customerTypes"
                />
                <bba-select
                  data-field="vatExempt"
                  [label]="'partners.customers.fields.vatCondition' | translate"
                  [control]="code('vatMode')"
                  [options]="vatModes"
                />
                @if (exempt()) {
                  <bba-field
                    [label]="'partners.customers.fields.exemptionDocument' | translate"
                    [control]="text('exemptionDocument')"
                    [maxLength]="limit('exemptionDocument')"
                    name="exemptionDocument"
                  />
                  <bba-date-input
                    [label]="'partners.customers.fields.exemptionValidUntil' | translate"
                    [control]="validUntil"
                    name="exemptionValidUntil"
                  />
                }
              </div>
              <div class="switches">
                <bba-switch
                  data-field="vatWithholdingAgent"
                  [label]="'partners.customers.fields.vatWithholdingAgent' | translate"
                  [control]="vatWithholdingAgent"
                  [hint]="'partners.customers.dialog.vatWithholdingAgentHint' | translate"
                />
                <bba-switch
                  data-field="fiscalVerified"
                  [label]="'partners.customers.fields.fiscalVerified' | translate"
                  [control]="fiscalVerified"
                  [hint]="'partners.customers.dialog.fiscalVerifiedHint' | translate"
                />
              </div>
              @if (markCleared()) {
                <bba-banner tone="info" data-testid="mark-cleared">{{ 'partners.customers.dialog.markCleared' | translate }}</bba-banner>
              }
            </section>

            <section aria-labelledby="cli-accounting">
              <h3 class="text-section" id="cli-accounting">{{ 'partners.page.accounting' | translate }}</h3>
              @if (canAccounts) {
                <div class="grid">
                  @for (account of accountFields; track account.field) {
                    @if (systemOnly(account.field, account.role)) {
                      <bba-key-value
                        class="wide"
                        [attr.data-field]="account.field"
                        [items]="systemItems(account.field, account.ref, account.role)"
                      />
                    } @else {
                      <bba-combobox
                        class="wide"
                        [attr.data-field]="account.field"
                        [label]="'partners.customers.fields.' + account.ref | translate"
                        [control]="ref(account.field)"
                        [options]="optionsFor(account.field)"
                        [hint]="hintFor(account.field, account.role)"
                      />
                    }
                  }
                </div>
              } @else {
                <p class="text-secondary">{{ 'partners.customers.dialog.noAccountRead' | translate }}</p>
              }
            </section>

            <section aria-labelledby="cli-dimensions">
              <h3 class="text-section" id="cli-dimensions">{{ 'partners.customers.sections.dimensions' | translate }}</h3>
              @if (canDimensions) {
                <div class="grid">
                  @for (dimension of dimensionFields; track dimension.field) {
                    <bba-combobox
                      [attr.data-field]="dimension.field"
                      [label]="'partners.customers.fields.' + dimension.ref | translate"
                      [control]="ref(dimension.field)"
                      [options]="dimensionOptions(dimension.kind, dimension.ref)"
                      [hint]="'partners.customers.dialog.dimensionHint' | translate"
                    />
                  }
                </div>
              } @else {
                <p class="text-secondary">{{ 'partners.customers.dialog.noDimensionRead' | translate }}</p>
              }
            </section>
          }

          @if (stopped()) {
            <bba-banner tone="warning" data-testid="stopped-warning">{{
              'partners.customers.dialog.stoppedWarning' | translate
            }}</bba-banner>
          }
          @if (restarts()) {
            <bba-banner tone="warning" data-testid="restart-warning">{{
              'partners.customers.dialog.restartWarning' | translate
            }}</bba-banner>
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
          data-testid="save-customer"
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
    h3 {
      margin: 0;
    }
    p {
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
export class CustomerDialog implements OnInit {
  private readonly data = inject<CustomerDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CustomerDialog, CustomerResponse>>(MatDialogRef);
  private readonly api = inject(CliApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly treasury = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly baseline = signal<CustomerResponse | null>(this.data.customer);
  /** Whether the stored customer is on credit (an ANTERIOR one keeps it, BR-CLI-013). */
  private readonly hadCredit = computed(() => this.baseline()?.creditEnabled === true);
  protected readonly finalConsumer = this.data.customer?.finalConsumer === true;
  protected readonly canAccounts = this.session.can('account.read');
  protected readonly canDimensions = this.session.can('dimension.read');
  protected readonly accountFields = ACCOUNT_ROLES;
  protected readonly dimensionFields = DIMENSIONS;
  protected readonly creditModes: SelectOption[] = ['CASH', 'CREDIT'].map((value) => ({
    value,
    label: this.translate.instant(`partners.customers.creditMode.${value}`) as string
  }));
  protected readonly vatModes: SelectOption[] = ['SUBJECT', 'EXEMPT'].map((value) => ({
    value,
    label: this.translate.instant(`partners.customers.vatMode.${value}`) as string
  }));
  protected readonly customerTypes: SelectOption[] = CUSTOMER_TYPES.map((value) => ({
    value,
    label: this.translate.instant(`partners.customers.type.${value}`) as string
  }));
  /** BR-CLI-013: the four a person chooses, and `ANTERIOR` only for a customer that still has it (kept, never chosen again). */
  protected readonly segmentOptions: SelectOption[] = [
    ...SEGMENTS,
    ...(this.data.customer?.segment === 'ANTERIOR' ? (['ANTERIOR'] as const) : [])
  ].map((value) => ({ value, label: this.translate.instant(`partners.customers.segment.${value}`) as string }));
  protected readonly idKinds: SelectOption[] = ['NIT', 'CUI'].map((value) => ({
    value,
    label: this.translate.instant(`partners.customers.idKind.${value}`) as string
  }));
  protected readonly accounts = signal<ComboOption[]>([]);
  /** The three accounts' own lists (BR-CLI-012); a field without one offers [accounts]. */
  private readonly guarded = signal<Partial<Record<AccountField, ComboOption[]>>>({});
  private readonly systemAccounts = signal<SystemAccountResponse[]>([]);
  /** Whether the system accounts were read (the read-only IVA line tells "not defined" from "unknown"). */
  private readonly systemKnown = signal(false);
  private readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);

  protected readonly form = new FormGroup<Record<string, AbstractControl>>({
    ...Object.fromEntries(
      (Object.keys(LIMITS) as TextField[]).map((field) => [
        field,
        new FormControl('', {
          nonNullable: true,
          validators: [
            Validators.maxLength(LIMITS[field]),
            ...(field === 'email' ? [Validators.email] : []),
            ...((field === 'legalName' || field === 'nit') && !this.finalConsumer ? [Validators.required] : [])
          ]
        })
      ])
    ),
    creditDays: new FormControl('30', { nonNullable: true }),
    creditMode: new FormControl<string | null>('CASH'),
    vatMode: new FormControl<string | null>('SUBJECT'),
    customerType: new FormControl<string | null>('EMPRESA'),
    segment: new FormControl<string | null>(null, this.finalConsumer ? [] : [Validators.required]),
    idKind: new FormControl<string | null>('NIT'),
    ...Object.fromEntries(
      [...ACCOUNT_ROLES.map((a) => a.field), ...DIMENSIONS.map((d) => d.field)].map((field) => [
        field,
        new FormControl<string | null>(null)
      ])
    )
  });
  protected readonly creditLimit = new FormControl<number | null>(null);
  protected readonly validUntil = new FormControl('', { nonNullable: true });
  protected readonly fiscalVerified = new FormControl(false, { nonNullable: true });
  /** Slice 14f (BR-CLI-017): "Agente de retención de IVA", off by default; setting or clearing it is sensitive (BR-CLI-004). */
  protected readonly vatWithholdingAgent = new FormControl(false, { nonNullable: true });

  private readonly mode = signal({ credit: false, exempt: false, segment: null as CustomerSegment | null, person: false, cui: false });
  protected readonly credit = computed(() => this.mode().credit);
  protected readonly exempt = computed(() => this.mode().exempt);
  /** BR-CLI-013: EMPLEADO and PUBLICO are cash only; an ANTERIOR customer keeps the credit it had but gains none. */
  protected readonly cashOnly = computed(() => !creditAllowed(this.mode().segment, this.hadCredit()));
  /** Why the credit select is held on cash: the segment, or a customer pending classification. */
  protected readonly cashOnlyKey = computed(() =>
    this.mode().segment === 'ANTERIOR' ? 'partners.customers.dialog.anteriorCashHint' : 'partners.customers.dialog.cashOnlyHint'
  );
  /** The employee code for a SOCIO or an EMPLEADO, or whenever the customer has one. */
  protected readonly showCode = computed(
    () => this.mode().segment === 'SOCIO' || this.mode().segment === 'EMPLEADO' || !!this.baseline()?.employeeCode
  );
  protected readonly person = computed(() => this.mode().person);
  protected readonly cui = computed(() => this.mode().cui);

  /** Marks the change clears (BR-CLI-011), switched off in the form when the change first touches what they verified. */
  private cleared = new Set<string>();
  protected readonly markCleared = signal(false);

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The fields that differ from the stored customer, with their values (the fiscal mark is sensitive only when switched on). */
  private readonly changed = signal<Record<string, unknown>>({});
  protected readonly restarts = computed(() => restartsApproval(this.baseline()?.status ?? null, this.changed()));
  protected readonly stopped = computed(() => stoppedSensitive(this.baseline()?.status ?? null, this.changed()));
  protected readonly rejection = computed(() => {
    const customer = this.baseline();
    return customer?.status === 'RECHAZADO' ? rejectionOf(customer) : null;
  });

  ngOnInit(): void {
    if (this.baseline()) this.fill(this.baseline()!);
    else if (this.data.prefill) {
      this.text('legalName').setValue(this.data.prefill.legalName);
      this.text('nit').setValue(this.data.prefill.nit ?? '');
    }
    this.syncMode();
    const refresh = (): void => {
      this.syncMode();
      this.syncMarks();
      this.changed.set(this.diff());
    };
    for (const control of [
      this.form,
      this.creditLimit,
      this.validUntil,
      this.fiscalVerified,
      this.vatWithholdingAgent
    ] as AbstractControl[]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(refresh);
    }
    if (this.finalConsumer) return;
    if (this.canAccounts) void this.loadAccounts();
    if (this.canDimensions) void this.loadDimensions();
  }

  protected text(field: TextField | 'creditDays'): FormControl<string> {
    return this.form.get(field) as FormControl<string>;
  }

  protected code(field: 'customerType' | 'vatMode' | 'creditMode' | 'segment' | 'idKind'): FormControl<string | null> {
    return this.form.get(field) as FormControl<string | null>;
  }

  protected ref(field: AccountField | DimensionField): FormControl<string | null> {
    return this.form.get(field) as FormControl<string | null>;
  }

  protected limit(field: TextField): number {
    return LIMITS[field];
  }

  protected optionsFor(field: AccountField): ComboOption[] {
    return this.guarded()[field] ?? this.accounts();
  }

  /** The active values of a kind, plus the customer's own value when it is no longer active, so an edit keeps it. */
  protected dimensionOptions(kind: LineDimension, ref: (typeof DIMENSIONS)[number]['ref']): readonly ComboOption[] {
    const options = this.dimensions()[kind];
    const own = this.baseline()?.[ref] as CustomerDimensionRef | null | undefined;
    return own && !options.some((option) => option.value === own.id)
      ? [...options, { value: own.id, code: own.code, label: own.name }]
      : options;
  }

  /**
   * Whether [field] shows the system account instead of a picker: an IVA account may only be the role's (BR-CLI-012, 2026-11-24), so
   * a customer without an own one has nothing to choose. One saved with its own keeps the picker, to see and clear it.
   */
  protected systemOnly(field: AccountField, role: string): boolean {
    const ref = ACCOUNT_ROLES.find((account) => account.field === field)!.ref;
    return roleOnly(role) && !this.baseline()?.[ref];
  }

  /** The read-only line of [systemOnly], under the field's label. */
  protected systemItems(field: AccountField, ref: string, role: string): KeyValueItem[] {
    return [{ label: this.translate.instant(`partners.customers.fields.${ref}`) as string, value: this.systemLine(field, role) }];
  }

  /** "Cuenta del sistema: 211020201 IVA débito fiscal", or "No aplica" when exempt. */
  private systemLine(field: AccountField, role: string): string {
    if (field === 'vatDebitAccountId' && this.exempt())
      return this.translate.instant('partners.customers.dialog.vatDebitNotApplicable') as string;
    if (!this.systemKnown()) return this.translate.instant('partners.page.systemAccountUnnamed') as string;
    const account = this.systemAccounts().find((item) => item.role === role)?.account;
    return account
      ? (this.translate.instant('partners.page.systemAccount', { code: account.code, name: account.name }) as string)
      : (this.translate.instant('partners.page.noSystemAccount') as string);
  }

  /** "Si queda vacía: 112010102 Clientes…" (UC-CLI-003 A1); the IVA debit of an exempt customer "No aplica" (A2). */
  protected hintFor(field: AccountField, role: string): string {
    if (field === 'vatDebitAccountId' && this.exempt())
      return this.translate.instant('partners.customers.dialog.vatDebitNotApplicable') as string;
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
    for (const control of [this.creditLimit, this.validUntil]) control.markAsTouched();
    if (!this.checkTerms() || this.form.invalid || this.creditLimit.invalid || this.validUntil.invalid) return;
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
        ? await firstValueFrom(this.api.updateCustomer({ path: { id: current.id } }, body))
        : await firstValueFrom(this.api.createCustomer({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // Reload the customer so the next save compares with what is stored now and sends its version (UC-CLI-004 E2); the
        // dialog keeps the user's values to apply again.
        this.baseline.set(await firstValueFrom(this.api.getCustomer({ path: { id: current.id } })));
        this.cleared = new Set();
        this.syncMarks();
        this.changed.set(this.diff());
        this.failure.set({ key: 'partners.customers.dialog.conflict', params: {} });
      } else if (failure.code === 'CLI_STATUS_INVALID' && current && (current.status === 'INACTIVO' || current.status === 'BLOQUEADO')) {
        this.failure.set({ key: 'partners.customers.dialog.stoppedWarning', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.controlOf(field.field);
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

  /** A field error's text; a NIT already used reads "Ya existe otro cliente con ese NIT." (BR-CLI-002, the prototype's L6993). */
  private fieldErrorKey(field: string, code: string): string {
    // T-AR: a CUI or an employee code already used, and credit refused for the segment (BR-CLI-002, BR-CLI-013).
    if (field === 'nit' && code === 'NOT_UNIQUE' && this.cui()) return 'partners.customers.dialog.cuiTaken';
    if (field === 'employeeCode' && code === 'NOT_UNIQUE') return 'partners.customers.dialog.employeeCodeTaken';
    if (field === 'creditEnabled' && code === 'NOT_ALLOWED_VALUE') return this.cashOnlyKey();
    return partnerFieldErrorKey('partners.customers.dialog.nitTaken', field, code);
  }

  /**
   * BR-CLI-011 in the form: when the change first touches the NIT or the legal name of a customer whose fiscal mark is on, the
   * switch goes off (the API clears it); when the change no longer touches them, it shows the stored mark again.
   */
  private syncMarks(): void {
    const current = this.baseline();
    if (!current || this.finalConsumer) return;
    const stored = this.valuesOf(current);
    const now = new Set(clearedMarks(CUSTOMER_MARK_RULES, this.rawDiff(), stored));
    for (const mark of now) if (!this.cleared.has(mark)) this.fiscalVerified.setValue(false, { emitEvent: false });
    for (const mark of this.cleared) if (!now.has(mark)) this.fiscalVerified.setValue(stored[mark] === true, { emitEvent: false });
    this.cleared = now;
    this.markCleared.set(now.size > 0 && !this.fiscalVerified.value);
  }

  /** The control an API field error names (`creditLimit`, `exemptionValidUntil` and the fiscal mark live outside the group). */
  private controlOf(field: string): AbstractControl | null {
    switch (field) {
      case 'creditLimit':
        return this.creditLimit;
      case 'exemptionValidUntil':
        return this.validUntil;
      case 'fiscalVerified':
        return this.fiscalVerified;
      case 'vatWithholdingAgent':
        return this.vatWithholdingAgent;
      case 'creditEnabled':
        return this.form.get('creditMode');
      case 'vatExempt':
        return this.form.get('vatMode');
      default:
        return this.form.get(field);
    }
  }

  /**
   * BR-CLI-003 and BR-SAL-007 before sending: a credit customer has a limit and days above 0 (days up to 365), an exempt one its
   * constancia and validity. The API checks them again on the record as stored.
   */
  private checkTerms(): boolean {
    if (this.finalConsumer) return true;
    let ok = true;
    const fail = (control: AbstractControl, key: string, params: Record<string, unknown> = {}): void => {
      control.setErrors({ server: { key, params } });
      control.markAsTouched();
      ok = false;
    };
    if (this.credit()) {
      const limit = this.creditLimit.value;
      if (limit === null) fail(this.creditLimit, 'ui.validation.required');
      else if (limit <= 0) fail(this.creditLimit, 'partners.customers.dialog.limitAboveZero');
      const days = this.text('creditDays').value.trim();
      if (days === '') fail(this.text('creditDays'), 'ui.validation.required');
      else if (!/^\d{1,3}$/.test(days) || Number(days) < 1 || Number(days) > MAX_DAYS)
        fail(this.text('creditDays'), 'partners.customers.dialog.daysRange', { max: MAX_DAYS });
    }
    if (codeRequired(this.mode().segment) && this.text('employeeCode').value.trim() === '')
      fail(this.text('employeeCode'), 'partners.customers.dialog.employeeCodeRequired');
    if (this.exempt()) {
      if (this.text('exemptionDocument').value.trim() === '') fail(this.text('exemptionDocument'), 'ui.validation.required');
      if (this.validUntil.value === '' && !this.validUntil.errors) fail(this.validUntil, 'ui.validation.required');
    }
    return ok;
  }

  private syncMode(): void {
    const segment = (this.code('segment').value ?? null) as CustomerSegment | null;
    const person = cuiAllowed(this.code('customerType').value);
    // BR-CLI-013: a cash-only segment holds the credit select on "De contado"; BR-CLI-002: a CUI only for a person.
    const creditMode = this.code('creditMode');
    if (!creditAllowed(segment, this.hadCredit())) {
      if (creditMode.value !== 'CASH') creditMode.setValue('CASH', { emitEvent: false });
      if (creditMode.enabled) creditMode.disable({ emitEvent: false });
    } else if (creditMode.disabled) creditMode.enable({ emitEvent: false });
    if (!person && this.code('idKind').value !== 'NIT') this.code('idKind').setValue('NIT', { emitEvent: false });
    const credit = creditMode.value === 'CREDIT';
    const exempt = this.code('vatMode').value === 'EXEMPT';
    const cui = this.code('idKind').value === 'CUI';
    const now = this.mode();
    if (now.credit === credit && now.exempt === exempt && now.segment === segment && now.person === person && now.cui === cui) return;
    this.mode.set({ credit, exempt, segment, person, cui });
    // A hidden field is not sent, so an error it still holds must not keep the form from saving.
    if (!credit) for (const control of [this.creditLimit, this.text('creditDays')]) control.setErrors(null);
    if (!exempt) for (const control of [this.validUntil, this.text('exemptionDocument')]) control.setErrors(null);
  }

  /** The body of a request: every field, an empty text or reference left out (UC-CLI-003). */
  private request(): CustomerRequest {
    return Object.fromEntries(Object.entries(this.values()).filter(([, v]) => v !== null && v !== '')) as CustomerRequest;
  }

  /**
   * The fields that differ from the stored customer (UC-CLI-004): a cleared text or reference is sent as null. A fiscal mark the
   * change clears but the form holds on is sent as `true`: marked again in the same change (BR-CLI-011), which restarts approval.
   */
  private diff(): CustomerRequest {
    const current = this.baseline();
    if (!current) return {} as CustomerRequest;
    if (this.finalConsumer) return this.rawDiff();
    return withMarksAgain(CUSTOMER_MARK_RULES, this.rawDiff(), this.valuesOf(current), this.values()) as CustomerRequest;
  }

  /** The fields whose value differs from the stored customer's. */
  private rawDiff(): CustomerRequest {
    const current = this.baseline();
    if (!current) return {} as CustomerRequest;
    const stored = this.valuesOf(current);
    return Object.fromEntries(
      Object.entries(this.values()).filter(([field, v]) => v !== (stored as Record<string, unknown>)[field])
    ) as CustomerRequest;
  }

  /**
   * The form as a request body, empty texts as null. Cash sends limit and days 0; not exempt sends no constancia (BR-CLI-003,
   * BR-SAL-007). The consumer final's form is its five contact fields only (BR-CLI-007).
   */
  private values(): Record<string, string | number | boolean | null> {
    const raw = this.form.getRawValue() as Record<string, string | null>;
    const cui = raw['idKind'] === 'CUI';
    const textOf = (field: string): string | null => {
      const v = (raw[field] ?? '').trim();
      return v === '' ? null : field === 'nit' ? (cui ? normaliseCui(v) : normaliseNit(v)) : v;
    };
    if (this.finalConsumer) return Object.fromEntries(FINAL_CONSUMER_FIELDS.map((field) => [field, textOf(field)]));
    const credit = raw['creditMode'] === 'CREDIT';
    const exempt = raw['vatMode'] === 'EXEMPT';
    const out: Record<string, string | number | boolean | null> = {};
    for (const field of ['legalName', 'tradeName', 'nit', 'contactName', 'email', 'phone', 'address'] as const) out[field] = textOf(field);
    out['customerType'] = raw['customerType'];
    out['segment'] = raw['segment'];
    out['employeeCode'] = textOf('employeeCode');
    out['idKind'] = raw['idKind'];
    out['creditEnabled'] = credit;
    out['creditLimit'] = credit ? this.creditLimit.value : 0;
    out['creditDays'] = credit ? Number(raw['creditDays']) : 0;
    out['vatExempt'] = exempt;
    out['exemptionDocument'] = exempt ? textOf('exemptionDocument') : null;
    out['exemptionValidUntil'] = exempt && this.validUntil.value !== '' ? this.validUntil.value : null;
    out['fiscalVerified'] = this.fiscalVerified.value;
    out['vatWithholdingAgent'] = this.vatWithholdingAgent.value;
    for (const field of [...ACCOUNT_ROLES.map((a) => a.field), ...DIMENSIONS.map((d) => d.field)]) out[field] = raw[field] ?? null;
    return out;
  }

  /** A stored customer in the shape of [values]. */
  private valuesOf(c: CustomerResponse): Record<string, string | number | boolean | null> {
    if (this.finalConsumer) return Object.fromEntries(FINAL_CONSUMER_FIELDS.map((field) => [field, c[field] ?? null]));
    return {
      legalName: c.legalName,
      tradeName: c.tradeName ?? null,
      nit: c.nit,
      contactName: c.contactName ?? null,
      email: c.email ?? null,
      phone: c.phone ?? null,
      address: c.address ?? null,
      customerType: c.customerType,
      segment: c.segment,
      employeeCode: c.employeeCode ?? null,
      idKind: c.idKind,
      creditEnabled: c.creditEnabled,
      creditLimit: c.creditLimit,
      creditDays: c.creditDays,
      vatExempt: c.vatExempt,
      exemptionDocument: c.exemptionDocument ?? null,
      exemptionValidUntil: c.exemptionValidUntil ?? null,
      fiscalVerified: c.fiscalVerified,
      vatWithholdingAgent: c.vatWithholdingAgent,
      receivablesAccountId: c.receivablesAccount?.id ?? null,
      salesAccountId: c.salesAccount?.id ?? null,
      vatDebitAccountId: c.vatDebitAccount?.id ?? null,
      defaultBranchId: c.defaultBranch?.id ?? null,
      costCenterId: c.costCenter?.id ?? null,
      businessLineId: c.businessLine?.id ?? null,
      projectId: c.project?.id ?? null
    };
  }

  private fill(c: CustomerResponse): void {
    const set = (field: string, value: unknown): void => this.form.get(field)?.setValue(value, { emitEvent: false });
    for (const field of [
      'legalName',
      'tradeName',
      'nit',
      'employeeCode',
      'contactName',
      'email',
      'phone',
      'address',
      'exemptionDocument'
    ] as const) {
      set(field, c[field] ?? '');
    }
    set('segment', c.finalConsumer ? null : c.segment);
    set('idKind', c.idKind);
    set('creditMode', c.creditEnabled ? 'CREDIT' : 'CASH');
    set('creditDays', c.creditEnabled ? String(c.creditDays) : '30');
    set('vatMode', c.vatExempt ? 'EXEMPT' : 'SUBJECT');
    set('customerType', c.customerType === 'CONSUMIDOR_FINAL' ? null : c.customerType);
    for (const account of ACCOUNT_ROLES) set(account.field, c[account.ref]?.id ?? null);
    for (const dimension of DIMENSIONS) set(dimension.field, c[dimension.ref]?.id ?? null);
    this.creditLimit.setValue(c.creditEnabled ? c.creditLimit : null, { emitEvent: false });
    this.validUntil.setValue(c.exemptionValidUntil ?? '', { emitEvent: false });
    this.fiscalVerified.setValue(c.fiscalVerified, { emitEvent: false });
    this.vatWithholdingAgent.setValue(c.vatWithholdingAgent, { emitEvent: false });
  }

  /**
   * The active posting accounts, the system accounts for the hints, and the three pickers narrowed to what BR-CLI-012 allows
   * (UC-CLI-003 E4 "Web"). Without the system accounts they offer every active posting account and the API refuses the rest.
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
    const customer = this.baseline();
    const lists: Partial<Record<AccountField, ComboOption[]>> = {};
    for (const account of ACCOUNT_ROLES) {
      const options = customerAccountOptions(all, account.role, system, banks, customer?.[account.ref]?.id ?? null);
      if (options) lists[account.field] = options;
    }
    this.guarded.set(lists);
  }

  /** The bank accounts' ledger accounts, for who may list them (`bank.read`); the API refuses the others (BR-CLI-012). */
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

  private async loadDimensions(): Promise<void> {
    try {
      this.dimensions.set(await loadDimensionOptions(this.dim));
    } catch {
      this.dimensions.set(NO_DIMENSIONS);
    }
  }
}
