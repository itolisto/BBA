import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { CardSettlementRequest, CardSettlementResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { FinApi } from '@bba/api/fin';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, SessionStore, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  KeyValueComponent,
  MoneyInputComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { loadBankBalances } from '../bank-balances';
import { CONCEPT_LENGTH, bankBalance } from '../movement-rules';
import {
  PROCESSOR_LENGTH,
  PROCESSOR_REFERENCE_LENGTH,
  reconciliationError,
  lineWindowEmpty,
  reconciliationParams,
  settlementFee
} from '../reconciliation-rules';

export interface SettlementDialogData {
  readonly bankAccountId: string;
  readonly bankAccountName: string;
  readonly lineId: string;
  /** The payout line's own date. */
  readonly lineDate: string;
  /** The payout line's amount, above zero: the net the bank received. */
  readonly net: number;
  readonly reference: string;
  readonly description: string;
  readonly min: string;
  readonly max: string;
}

/**
 * "Registrar liquidación de tarjetas" (UC-TRE-015), from a pending payout line above zero: the bank account and the net are the
 * line's, fixed; the date starts as the line's (up to the month end or today, whichever is earlier, BR-TRE-015) and the processor's reference as the line's; the user types the
 * processor, the gross (the card sales settled) and the concept, and the commission is the gross less the net, never below zero. The
 * card sales pending settlement (the `CARD_RECEIVABLES` account's balance) are shown for who reads the reports and the chart; a gross
 * above them is refused by the server with what is available (E5). One `Idempotency-Key` for the dialog's life. Closes with the
 * settlement, matched with its line.
 */
@Component({
  selector: 'bba-settlement-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    ComboboxComponent,
    DateInputComponent,
    MoneyInputComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.settlementDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="settlement-line" [items]="facts" />
          @if (afterToday) {
            <bba-banner tone="warning" data-testid="line-after-today">{{
              'treasury.lineWindow.afterToday' | translate: { date: lineDateText }
            }}</bba-banner>
          }
          @if (available() !== undefined) {
            <p class="text-secondary text-caption note" data-testid="settlement-available">
              {{ 'treasury.settlementDialog.available' | translate: { amount: money(available()) } }}
            </p>
          }
          <div class="grid">
            <bba-field
              [label]="'treasury.settlement.processor' | translate"
              [control]="form.controls.processor"
              [maxLength]="processorLength"
              [hint]="'treasury.settlementDialog.processorHint' | translate"
              name="processor"
            />
            <bba-field
              [label]="'treasury.settlement.processorReference' | translate"
              [control]="form.controls.processorReference"
              [maxLength]="referenceLength"
              name="processorReference"
            />
            <bba-date-input
              [label]="'treasury.settlement.date' | translate"
              [control]="form.controls.date"
              name="date"
              [min]="data.min"
              [max]="data.max"
            />
            <bba-money-input
              [label]="'treasury.settlement.gross' | translate"
              [control]="form.controls.gross"
              name="gross"
              [hint]="'treasury.settlementDialog.grossHint' | translate"
            />
          </div>
          <dl class="fee" data-testid="settlement-fee">
            <dt>{{ 'treasury.settlement.fee' | translate }}</dt>
            <dd>{{ fee() === null ? '—' : 'Q ' + money(fee()) }}</dd>
            <dt>{{ 'treasury.settlement.net' | translate }}</dt>
            <dd>Q {{ money(data.net) }}</dd>
          </dl>
          @if (feeNegative()) {
            <p class="form-error text-caption" role="alert" data-testid="settlement-gross-low">
              {{ 'treasury.settlementDialog.grossBelowNet' | translate }}
            </p>
          }
          <bba-field
            [label]="'treasury.settlement.concept' | translate"
            [control]="form.controls.concept"
            [maxLength]="conceptLength"
            name="concept"
          />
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
          <p class="text-secondary text-caption note">{{ 'treasury.settlementDialog.entryNote' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="settlement-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
          @if (failed.systemAccounts) {
            <bba-button
              variant="text"
              icon="account_tree"
              [label]="'treasury.settlementDialog.systemAccounts' | translate"
              (clicked)="openSystemAccounts()"
            />
          }
        }
        @if (loadFailed()) {
          <bba-banner tone="danger">{{ 'treasury.movementDialog.loadFailed' | translate }}</bba-banner>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-settlement"
          [disabled]="afterToday"
          [label]="'treasury.settlementDialog.save' | translate"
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
    .fee {
      display: grid;
      grid-template-columns: auto auto;
      justify-content: start;
      gap: var(--space-1) var(--space-4);
      margin: 0;
    }
    .fee dt {
      color: var(--text-secondary);
    }
    .fee dd {
      margin: 0;
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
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
export class SettlementDialog implements OnInit {
  protected readonly data = inject<SettlementDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SettlementDialog, CardSettlementResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly coa = inject(CoaApi);
  private readonly fin = inject(FinApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();

  /** BR-TRE-015: a line dated after today has an empty window; the dialog says so and records nothing until that day. */
  protected readonly afterToday = lineWindowEmpty(this.data);
  protected readonly lineDateText = formatDate(this.data.lineDate);
  protected readonly processorLength = PROCESSOR_LENGTH;
  protected readonly referenceLength = PROCESSOR_REFERENCE_LENGTH;
  protected readonly conceptLength = CONCEPT_LENGTH;
  protected readonly canDimensions = this.session.can('dimension.read');
  protected readonly facts = [
    { label: this.translate.instant('treasury.settlement.bankAccount') as string, value: this.data.bankAccountName },
    { label: this.translate.instant('treasury.settlementDialog.lineDate') as string, value: formatDate(this.data.lineDate) },
    { label: this.translate.instant('treasury.settlementDialog.lineAmount') as string, value: `Q ${formatMoney(this.data.net)}` }
  ];

  protected readonly form = new FormGroup({
    date: new FormControl(this.data.min, { nonNullable: true, validators: [Validators.required] }),
    processor: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PROCESSOR_LENGTH)] }),
    processorReference: new FormControl(this.data.reference.slice(0, PROCESSOR_REFERENCE_LENGTH), {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(PROCESSOR_REFERENCE_LENGTH)]
    }),
    gross: new FormControl<number | null>(null, { validators: [Validators.required] }),
    concept: new FormControl(this.data.description.slice(0, CONCEPT_LENGTH), {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(CONCEPT_LENGTH)]
    }),
    branchId: new FormControl<string | null>(null),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });

  private readonly gross = toSignal(this.form.controls.gross.valueChanges.pipe(startWith(this.form.controls.gross.value)), {
    initialValue: null
  });
  protected readonly fee = computed(() => settlementFee(this.gross() ?? null, this.data.net));
  protected readonly feeNegative = computed(() => (this.fee() ?? 0) < 0);
  /** The card sales pending settlement in cents; undefined while unknown (no `report.read` or `account.read`, or unread). */
  protected readonly available = signal<number | undefined>(undefined);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly loadFailed = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; systemAccounts?: boolean } | null>(null);

  ngOnInit(): void {
    void this.loadChoices();
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected openSystemAccounts(): void {
    this.dialogRef.close();
    void this.router.navigate(['/contabilidad/cuentas-del-sistema']);
  }

  private async loadChoices(): Promise<void> {
    try {
      if (this.canDimensions) this.dimensions.set(await loadDimensionOptions(this.dim));
    } catch {
      this.loadFailed.set(true);
    }
    // The card sales pending settlement: the balance of the account the CARD_RECEIVABLES role names (UC-TRE-016).
    if (!this.session.can('report.read') || !this.session.can('account.read')) return;
    try {
      const roles = await firstValueFrom(this.coa.listSystemAccounts());
      const account = roles.items.find((role) => role.role === 'CARD_RECEIVABLES')?.account;
      if (account) this.available.set(bankBalance(await loadBankBalances(this.fin), account.code));
    } catch {
      // Without it the server still refuses a gross above it (E5), saying the amount.
    }
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.afterToday) return;
    this.form.markAllAsTouched();
    if (this.form.invalid || this.feeNegative()) return;
    const value = this.form.getRawValue();
    const body: CardSettlementRequest = {
      statementLineId: this.data.lineId,
      bankAccountId: this.data.bankAccountId,
      date: value.date,
      processor: value.processor.trim(),
      processorReference: value.processorReference.trim(),
      gross: value.gross!,
      fee: value.gross! - this.data.net,
      concept: value.concept.trim(),
      ...(value.branchId ? { branchId: value.branchId } : {}),
      ...(value.costCenterId ? { costCenterId: value.costCenterId } : {}),
      ...(value.businessLineId ? { businessLineId: value.businessLineId } : {}),
      ...(value.projectId ? { projectId: value.projectId } : {})
    };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.api.recordCardSettlement({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: reconciliationParams(first) });
      } else if (failure.code === 'TRE_SYSTEM_ACCOUNT_MISSING') {
        // E6: the role names no account; who may name it is pointed to "Cuentas del sistema" (UC-COA-007).
        const role = String(failure.params['role'] ?? '');
        this.failure.set({
          key: 'treasury.errors.TRE_SYSTEM_ACCOUNT_MISSING',
          params: { role: this.translate.instant(`treasury.roles.${role}`) },
          systemAccounts: this.session.can('account.update')
        });
      } else {
        if (failure.code === 'TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE' && typeof failure.params['available'] === 'number') {
          this.available.set(failure.params['available']);
        }
        this.failure.set(reconciliationError(failure));
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
