import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashFlowCommitmentResponse, CashFlowRubroResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { COUNTERPARTY_LENGTH, DESCRIPTION_LENGTH, MAX_COMMITMENT, REASON_LENGTH, commitmentChanges } from '../cash-flow-plan-rules';

export interface CommitmentDialogData {
  /** The commitment to change, or null to plan one. */
  readonly commitment: CashFlowCommitmentResponse | null;
  /** The active rubros, read by the page. */
  readonly rubros: readonly CashFlowRubroResponse[];
}

/**
 * "Nuevo compromiso" (UC-TRE-037) and "Editar compromiso" (UC-TRE-038): direction (create only), rubro, description, counterparty,
 * amount and expected date; a change of the amount or the date asks its reason (BR-TRE-021) and keeps it in the commitment's history.
 * A create carries one `Idempotency-Key` for the dialog's life; a change sends only what changed with the version it opened with, and a
 * `412` keeps what was typed and says so. Closes with the saved commitment.
 */
@Component({
  selector: 'bba-commitment-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (baseline() ? 'treasury.plan.dialog.editTitle' : 'treasury.plan.dialog.newTitle') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (conflict()) {
            <bba-banner tone="warning" data-testid="conflict">{{ 'treasury.plan.dialog.conflict' | translate }}</bba-banner>
          }
          <bba-select
            [label]="'treasury.plan.fields.direction' | translate"
            [control]="form.controls.direction"
            [options]="directions"
            data-testid="commitment-direction"
          />
          <bba-select
            [label]="'treasury.plan.fields.rubro' | translate"
            [control]="form.controls.rubroId"
            [options]="rubroOptions"
            data-testid="commitment-rubro"
          />
          <bba-field
            [label]="'treasury.plan.fields.description' | translate"
            [control]="form.controls.description"
            [maxLength]="descriptionLength"
            name="description"
          />
          <bba-field
            [label]="'treasury.plan.fields.counterparty' | translate"
            [control]="form.controls.counterparty"
            [maxLength]="counterpartyLength"
            [hint]="'treasury.plan.dialog.counterpartyHint' | translate"
            name="counterparty"
          />
          <bba-money-input [label]="'treasury.plan.fields.amount' | translate" [control]="form.controls.amount" name="amount" />
          <bba-date-input
            [label]="'treasury.plan.fields.expectedDate' | translate"
            [control]="form.controls.expectedDate"
            name="expectedDate"
          />
          @if (needsReason()) {
            <bba-field
              [label]="'treasury.plan.fields.reason' | translate"
              [control]="form.controls.reason"
              [maxLength]="reasonLength"
              [multiline]="true"
              [hint]="'treasury.plan.dialog.reasonHint' | translate"
              name="reason"
            />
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
        <bba-button variant="text" [label]="'treasury.plan.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="baseline() ? 'check' : 'add'"
          data-testid="save-commitment"
          [label]="(baseline() ? 'treasury.plan.dialog.save' : 'treasury.plan.dialog.create') | translate"
          [loading]="saving()"
          [disabled]="conflict()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CommitmentDialog implements OnInit {
  private readonly data = inject<CommitmentDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CommitmentDialog, CashFlowCommitmentResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly descriptionLength = DESCRIPTION_LENGTH;
  protected readonly counterpartyLength = COUNTERPARTY_LENGTH;
  protected readonly reasonLength = REASON_LENGTH;
  protected readonly baseline = signal<CashFlowCommitmentResponse | null>(this.data.commitment);
  protected readonly directions: SelectOption[] = (['ENTRADA', 'SALIDA'] as const).map((value) => ({
    value,
    label: this.translate.instant(`treasury.plan.direction.${value}`) as string
  }));
  protected readonly rubroOptions: SelectOption[] = this.data.rubros.map((rubro) => ({
    value: rubro.id,
    label: `${rubro.code} · ${rubro.name}`
  }));

  protected readonly form = new FormGroup({
    direction: new FormControl<string | null>('SALIDA', { validators: [Validators.required] }),
    rubroId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    description: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(DESCRIPTION_LENGTH)] }),
    counterparty: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(COUNTERPARTY_LENGTH)] }),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(1), Validators.max(MAX_COMMITMENT)] }),
    expectedDate: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(REASON_LENGTH)] })
  });

  private readonly values = signal(this.form.getRawValue());
  protected readonly needsReason = computed(() => {
    const current = this.baseline();
    const value = this.values();
    return !!current && (value.amount !== current.amount || value.expectedDate !== current.expectedDate);
  });

  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly conflict = signal(false);

  ngOnInit(): void {
    const commitment = this.baseline();
    if (commitment) {
      this.form.setValue({
        direction: commitment.direction,
        rubroId: commitment.rubro.id,
        description: commitment.description,
        counterparty: commitment.counterparty ?? '',
        amount: commitment.amount,
        expectedDate: commitment.expectedDate,
        reason: ''
      });
      this.form.controls.direction.disable();
    }
    this.values.set(this.form.getRawValue());
    this.form.valueChanges.subscribe(() => this.values.set(this.form.getRawValue()));
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    if (this.needsReason() && this.form.controls.reason.value.trim() === '') {
      this.form.controls.reason.setErrors({ required: true });
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const value = this.form.getRawValue();
    const typed = {
      rubroId: value.rubroId!,
      description: value.description.trim(),
      counterparty: value.counterparty.trim() || null,
      amount: value.amount!,
      expectedDate: value.expectedDate
    };
    const changes = current ? commitmentChanges(current, typed, value.reason.trim()) : null;
    if (current && changes && Object.keys(changes).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(
            this.api.updateCashFlowCommitment({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, changes!)
          )
        : await firstValueFrom(
            this.api.createCashFlowCommitment(
              { header: { 'Idempotency-Key': this.key.current() } },
              { direction: value.direction as 'ENTRADA' | 'SALIDA', ...typed }
            )
          );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-TRE-038 E: another person changed it; the page reloads the list when this dialog closes.
        this.conflict.set(true);
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: fieldErrorKey(failure.fieldErrors[0].code), params: failure.fieldErrors[0].params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
