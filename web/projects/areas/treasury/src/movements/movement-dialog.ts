import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountResponse, BankAccountResponse, BankMovementRequest, BankMovementResponse, LineMovementRequest } from '@bba/api';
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
  MoneyInputComponent,
  type SelectOption,
  formatDate,
  formatMoney,
  SelectComponent,
  todayInGuatemala
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { lineKinds, lineWindowEmpty, reconciliationError } from '../reconciliation-rules';
import {
  CONCEPT_LENGTH,
  MAX_AMOUNT,
  MOVEMENT_KINDS,
  type MovementKind,
  REFERENCE_LENGTH,
  bankOptions,
  counterpartOptions,
  destinationOptions,
  movementFieldErrorKey,
  recordBody
} from '../movement-rules';

export interface MovementDialogData {
  /** The bank account to prefill (the page's, or the list's filter), or null. */
  readonly bankAccountId: string | null;
  /**
   * UC-TRE-012: the movement is recorded from a pending statement line and matched with it. The bank account and the amount are the
   * line's, fixed; the kinds are the ones its sign allows; the date runs from [min] to [max]; the reference and the concept start as
   * the line's.
   */
  readonly line?: MovementLine;
}

export interface MovementLine {
  readonly statementId: string;
  readonly lineId: string;
  /** Cents with the bank's sign: above zero money in, below zero money out. */
  readonly amount: number;
  /** The line's own date (a carried line's is in an earlier month than [min]). */
  readonly lineDate: string;
  readonly reference: string;
  readonly description: string;
  readonly bankAccountName: string;
  readonly min: string;
  readonly max: string;
}

const PAGE_SIZE = 200;

/** UC-TRE-007 E2: 0.01 to 10 000 000 000.00, said in the field's own words. */
function amountRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  return value === null || (value >= 1 && value <= MAX_AMOUNT)
    ? null
    : { server: { key: 'treasury.movementDialog.amountRange', params: {} } };
}

/**
 * "Registrar movimiento" (UC-TRE-007): the bank account, the kind (a deposit by default), the date (today), the amount, the bank's
 * reference and the concept; then the other account of a deposit or a note (active posting accounts but the bank accounts' own,
 * needs `account.read`; the API refuses the system roles' accounts, BR-TRE-005) or, for a transfer, the receiving bank account; and
 * the optional dimension values (needs `dimension.read`), prefilled from the other account's active defaults (BR-DIM-002). Only the
 * fields of the kind are sent, with one `Idempotency-Key` for the dialog's life (a refused request stores nothing, so a corrected
 * retry reuses it). The ledger's refusals (period, inactive account, dimensions) are said inline and the values kept. Closes with
 * the recorded movement.
 */
@Component({
  selector: 'bba-movement-dialog',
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
    ComboboxComponent,
    DateInputComponent,
    MoneyInputComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (line ? 'treasury.movementDialog.lineTitle' : 'treasury.movementDialog.title') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (loadFailed()) {
            <div class="load-failed">
              <bba-banner tone="danger">{{ 'treasury.movementDialog.loadFailed' | translate }}</bba-banner>
              <bba-button variant="text" icon="refresh" [label]="'treasury.dialog.retry' | translate" (clicked)="loadChoices()" />
            </div>
          }
          @if (line) {
            <bba-key-value data-testid="movement-line" [items]="lineFacts" />
            @if (afterToday) {
              <bba-banner tone="warning" data-testid="line-after-today">{{
                'treasury.lineWindow.afterToday' | translate: { date: lineDateText }
              }}</bba-banner>
            }
            <p class="text-secondary text-caption note">{{ 'treasury.movementDialog.lineNote' | translate }}</p>
          } @else {
            <bba-select
              data-field="bankAccountId"
              [label]="'treasury.movement.bankAccount' | translate"
              [control]="form.controls.bankAccountId"
              [options]="banks()"
            />
          }
          <div class="grid">
            <bba-select [label]="'treasury.movement.kind' | translate" [control]="form.controls.kind" [options]="kinds" />
            <bba-date-input
              [label]="'treasury.movement.date' | translate"
              [control]="form.controls.date"
              name="date"
              [min]="line?.min ?? null"
              [max]="line?.max ?? null"
            />
            @if (!line) {
              <bba-money-input [label]="'treasury.movement.amount' | translate" [control]="form.controls.amount" name="amount" />
            }
            <bba-field
              [label]="'treasury.movement.reference' | translate"
              [control]="form.controls.bankReference"
              [maxLength]="referenceLength"
              [hint]="'treasury.movementDialog.referenceHint' | translate"
              name="bankReference"
            />
          </div>
          <bba-field
            [label]="'treasury.movement.concept' | translate"
            [control]="form.controls.concept"
            [maxLength]="conceptLength"
            name="concept"
          />
          @if (isTransfer()) {
            <bba-select
              data-field="destinationBankAccountId"
              [label]="'treasury.movement.destination' | translate"
              [control]="form.controls.destinationBankAccountId"
              [options]="destinations()"
              [hint]="'treasury.movementDialog.destinationHint' | translate"
            />
          } @else if (canAccounts) {
            <bba-combobox
              data-field="counterpartAccountId"
              [label]="'treasury.movement.counterpart' | translate"
              [control]="form.controls.counterpartAccountId"
              [options]="counterparts()"
              [hint]="'treasury.movementDialog.counterpartHint.' + kind() | translate"
            />
          } @else {
            <bba-banner tone="info" data-testid="no-account-read">{{ 'treasury.movementDialog.noAccountRead' | translate }}</bba-banner>
          }
          @if (canDimensions) {
            <fieldset class="dimensions">
              <legend class="text-caption text-secondary">{{ 'treasury.movementDialog.dimensions' | translate }}</legend>
              <div class="grid">
                <bba-combobox
                  [label]="'treasury.movement.branch' | translate"
                  [control]="form.controls.branchId"
                  [options]="dimensions().branches"
                />
                <bba-combobox
                  [label]="'treasury.movement.costCenter' | translate"
                  [control]="form.controls.costCenterId"
                  [options]="dimensions()['cost-centers']"
                />
                <bba-combobox
                  [label]="'treasury.movement.businessLine' | translate"
                  [control]="form.controls.businessLineId"
                  [options]="dimensions()['business-lines']"
                />
                <bba-combobox
                  [label]="'treasury.movement.project' | translate"
                  [control]="form.controls.projectId"
                  [options]="dimensions().projects"
                />
              </div>
            </fieldset>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="movement-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-movement"
          [disabled]="afterToday"
          [label]="'treasury.movementDialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(12rem, 1fr));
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
    .load-failed {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .form-error {
      margin-top: var(--space-4);
    }
    .note {
      margin: 0;
    }
  `
})
export class MovementDialog implements OnInit {
  private readonly data = inject<MovementDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<MovementDialog, BankMovementResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly referenceLength = REFERENCE_LENGTH;
  protected readonly conceptLength = CONCEPT_LENGTH;
  protected readonly canAccounts = this.session.can('account.read');
  protected readonly canDimensions = this.session.can('dimension.read');
  protected readonly line = this.data.line ?? null;
  protected readonly kinds: SelectOption[] = (this.line ? lineKinds(this.line.amount) : [...MOVEMENT_KINDS]).map((value) => ({
    value,
    label: this.translate.instant(`treasury.movementKind.${value}`) as string
  }));
  /** BR-TRE-015: a line dated after today has an empty window; the dialog says so and records nothing until that day. */
  protected readonly afterToday = !!this.line && lineWindowEmpty(this.line);
  protected readonly lineDateText = this.line ? formatDate(this.line.lineDate) : '';

  /** UC-TRE-012 step 1: what comes from the line and cannot change. */
  protected readonly lineFacts = this.line
    ? [
        { label: this.translate.instant('treasury.movement.bankAccount') as string, value: this.line.bankAccountName },
        { label: this.translate.instant('treasury.movementDialog.lineAmount') as string, value: `Q ${formatMoney(this.line.amount)}` },
        { label: this.translate.instant('treasury.movementDialog.lineDate') as string, value: formatDate(this.line.lineDate) }
      ]
    : [];

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>(this.kinds[0].value, { validators: [Validators.required] }),
    bankAccountId: new FormControl<string | null>(this.data.bankAccountId, { validators: [Validators.required] }),
    date: new FormControl(this.line?.min ?? todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    amount: new FormControl<number | null>(this.line ? Math.abs(this.line.amount) : null, {
      validators: [Validators.required, amountRange]
    }),
    bankReference: new FormControl(this.line?.reference ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFERENCE_LENGTH)]
    }),
    concept: new FormControl((this.line?.description ?? '').slice(0, CONCEPT_LENGTH), {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CONCEPT_LENGTH)]
    }),
    counterpartAccountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    destinationBankAccountId: new FormControl<string | null>(null),
    branchId: new FormControl<string | null>(null),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });

  protected readonly kind = toSignal(this.form.controls.kind.valueChanges.pipe(startWith(this.form.controls.kind.value)), {
    initialValue: this.kinds[0].value
  });
  private readonly source = toSignal(
    this.form.controls.bankAccountId.valueChanges.pipe(startWith(this.form.controls.bankAccountId.value)),
    { initialValue: this.data.bankAccountId }
  );
  protected readonly isTransfer = computed(() => this.kind() === 'TRANSFERENCIA');

  private readonly bankAccounts = signal<BankAccountResponse[]>([]);
  private readonly accounts = signal<AccountResponse[]>([]);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly loadFailed = signal(false);
  protected readonly banks = computed<SelectOption[]>(() =>
    bankOptions(this.bankAccounts()).map((option) => ({ value: option.value, label: option.label }))
  );
  protected readonly destinations = computed<SelectOption[]>(() =>
    destinationOptions(this.bankAccounts(), this.source() ?? null).map((option) => ({ value: option.value, label: option.label }))
  );
  protected readonly counterparts = computed<ComboOption[]>(() =>
    counterpartOptions(this.accounts(), new Set(this.bankAccounts().map((account) => account.ledgerAccount.id)))
  );

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    const { kind, bankAccountId, counterpartAccountId, destinationBankAccountId } = this.form.controls;
    // The other account or the receiving bank account, as the kind asks (UC-TRE-007 A1).
    kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const transfer = value === 'TRANSFERENCIA';
      counterpartAccountId.setValidators(transfer ? null : [Validators.required]);
      destinationBankAccountId.setValidators(transfer ? [Validators.required] : null);
      counterpartAccountId.updateValueAndValidity({ emitEvent: false });
      destinationBankAccountId.updateValueAndValidity({ emitEvent: false });
    });
    // A transfer to the same account is refused (BR-TRE-004): the receiving account is cleared when it becomes the source.
    bankAccountId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value && destinationBankAccountId.value === value) destinationBankAccountId.setValue(null);
    });
    // Picking the other account fills the empty dimensions with its active defaults (BR-DIM-002, UC-TRE-007 step 1).
    counterpartAccountId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      const account = id ? this.accounts().find((item) => item.id === id) : undefined;
      if (!account) return;
      const defaults = {
        costCenterId: account.defaultCostCenter,
        businessLineId: account.defaultBusinessLine,
        projectId: account.defaultProject
      } as const;
      for (const field of ['costCenterId', 'businessLineId', 'projectId'] as const) {
        const value = defaults[field];
        if (value?.active && !this.form.controls[field].value) this.form.controls[field].setValue(value.id);
      }
    });
    void this.loadChoices();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  /** The bank accounts (all of them: their ledger accounts are left out of the other account), the chart and the dimension values. */
  protected async loadChoices(): Promise<void> {
    this.loadFailed.set(false);
    try {
      const [banks, accounts, dimensions] = await Promise.all([
        this.allBankAccounts(),
        this.canAccounts ? this.allAccounts() : Promise.resolve([]),
        this.canDimensions ? loadDimensionOptions(this.dim) : Promise.resolve(NO_DIMENSIONS)
      ]);
      this.bankAccounts.set(banks);
      this.accounts.set(accounts);
      this.dimensions.set(dimensions);
    } catch {
      this.loadFailed.set(true);
    }
  }

  private async allBankAccounts(): Promise<BankAccountResponse[]> {
    const items: BankAccountResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listBankAccounts({ query: { page, size: PAGE_SIZE } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return items;
    }
  }

  private async allAccounts(): Promise<AccountResponse[]> {
    const items: AccountResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return items;
    }
  }

  /** UC-TRE-012: the body of UC-TRE-007 without the bank account and the amount, which are the line's; matched in the same request. */
  private recordFromLine(line: MovementLine, body: BankMovementRequest): Promise<BankMovementResponse> {
    const rest: Partial<BankMovementRequest> = { ...body };
    delete rest.bankAccountId;
    delete rest.amount;
    return firstValueFrom(
      // write-lock-ignore: only save() calls this, and it returns while saving and stays saving until the dialog closes
      this.api.recordBankMovementFromLine(
        { path: { id: line.statementId, lineId: line.lineId }, header: { 'Idempotency-Key': this.key.current() } },
        rest as LineMovementRequest
      )
    );
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.afterToday) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = recordBody({
      kind: value.kind as MovementKind,
      bankAccountId: value.bankAccountId!,
      date: value.date,
      amount: value.amount!,
      bankReference: value.bankReference,
      concept: value.concept,
      counterpartAccountId: value.counterpartAccountId,
      destinationBankAccountId: value.destinationBankAccountId,
      branchId: value.branchId,
      costCenterId: value.costCenterId,
      businessLineId: value.businessLineId,
      projectId: value.projectId
    });
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = this.line
        ? await this.recordFromLine(this.line, body)
        : await firstValueFrom(this.api.recordBankMovement({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: movementFieldErrorKey(field.field, field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: movementFieldErrorKey(first.field, first.code), params: first.params });
      } else if (this.line) {
        // UC-TRE-012 E3, E4, E6: the line's and the reconciliation's refusals in their own words, the values kept.
        this.failure.set(reconciliationError(failure));
      } else {
        // The ledger's refusals (UC-TRE-007 E5) and the rest: the code's text, the values kept.
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
