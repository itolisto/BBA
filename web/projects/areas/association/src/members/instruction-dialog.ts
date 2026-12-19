import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { InstructionResponse, MemberResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, startWith } from 'rxjs';
import {
  EXTRA_MODES,
  type ExtraMode,
  INSTRUCTION_STATES,
  type InstructionState,
  bpsToPercent,
  formatMonth,
  parsePercent
} from './member-rules';

export interface InstructionDialogData {
  readonly member: MemberResponse;
}

const MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

/**
 * "Instrucción de descuento" (UC-ASO-009): what the employer deducts from the associate's pay from a month on: the base salary, the
 * ordinary deduction as a rate, the extraordinary one as a rate or an amount, and another fixed amount with its label. An instruction
 * is never edited (BR-ASO-005): saving appends a new one. The limits are the server's; a refused limit says which. Closes with the
 * recorded instruction.
 */
@Component({
  selector: 'bba-instruction-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.instruction.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <div class="row">
            <bba-field
              name="effectiveMonth"
              [label]="'association.instruction.dialog.month' | translate"
              [hint]="'association.instruction.dialog.monthHint' | translate"
              [control]="form.controls.effectiveMonth"
              [maxLength]="7"
            />
            <bba-select
              data-testid="instruction-state"
              [label]="'association.instruction.dialog.state' | translate"
              [control]="form.controls.state"
              [options]="stateOptions"
            />
          </div>
          <div class="row">
            <bba-money-input
              name="baseSalary"
              [label]="'association.instruction.fields.baseSalary' | translate"
              [control]="form.controls.baseSalary"
            />
            <bba-field
              name="ordinaryPercent"
              inputMode="decimal"
              [label]="'association.instruction.fields.ordinaryPercent' | translate"
              [hint]="'association.instruction.dialog.ordinaryHint' | translate"
              [control]="form.controls.ordinaryPercent"
            />
          </div>
          <bba-select
            data-testid="extra-mode"
            [label]="'association.instruction.fields.extraMode' | translate"
            [control]="form.controls.extraMode"
            [options]="modeOptions"
          />
          @if (extraMode() === 'PORCENTAJE') {
            <bba-field
              name="extraPercent"
              inputMode="decimal"
              [label]="'association.instruction.fields.extraPercent' | translate"
              [hint]="'association.instruction.dialog.extraHint' | translate"
              [control]="form.controls.extraPercent"
            />
          }
          @if (extraMode() === 'MONTO_FIJO') {
            <bba-money-input
              name="extraAmount"
              [label]="'association.instruction.fields.extraAmount' | translate"
              [control]="form.controls.extraAmount"
            />
          }
          <div class="row">
            <bba-money-input
              name="otherAmount"
              [label]="'association.instruction.fields.otherAmount' | translate"
              [control]="form.controls.otherAmount"
            />
            <bba-field
              name="otherLabel"
              [label]="'association.instruction.fields.otherLabel' | translate"
              [control]="form.controls.otherLabel"
              [maxLength]="80"
            />
          </div>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.members.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-instruction"
          [label]="'association.members.dialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    form {
      display: contents;
    }
    .row {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class InstructionDialog {
  private readonly data = inject<InstructionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<InstructionDialog, InstructionResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly stateOptions: SelectOption[] = INSTRUCTION_STATES.map((value) => ({
    value,
    label: this.translate.instant(`association.instruction.state.${value}`) as string
  }));
  protected readonly modeOptions: SelectOption[] = EXTRA_MODES.map((value) => ({
    value,
    label: this.translate.instant(`association.instruction.mode.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    effectiveMonth: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(MONTH)] }),
    state: new FormControl<string | null>('HABILITADA', { validators: [Validators.required] }),
    baseSalary: new FormControl<number | null>(null),
    ordinaryPercent: new FormControl('3', { nonNullable: true }),
    extraMode: new FormControl<string | null>('NO_APLICA', { validators: [Validators.required] }),
    extraPercent: new FormControl('', { nonNullable: true }),
    extraAmount: new FormControl<number | null>(null),
    otherAmount: new FormControl<number | null>(null),
    otherLabel: new FormControl('', { nonNullable: true })
  });
  protected readonly extraMode = toSignal(
    this.form.controls.extraMode.valueChanges.pipe(
      startWith(this.form.controls.extraMode.value),
      map((value) => value ?? 'NO_APLICA')
    ),
    { initialValue: 'NO_APLICA' }
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    // The default month is the current one, or the member's last instruction's when it is later (the month never goes backwards).
    const current = todayInGuatemala().slice(0, 7);
    const last = this.data.member.instruction?.effectiveMonth ?? '';
    this.form.controls.effectiveMonth.setValue(last > current ? last : current);
    const latest = this.data.member.instruction;
    if (latest) {
      this.form.patchValue({
        baseSalary: latest.baseSalary,
        ordinaryPercent: bpsToPercent(latest.ordinaryBps),
        extraMode: latest.extraMode,
        extraPercent: latest.extraBps == null ? '' : bpsToPercent(latest.extraBps),
        extraAmount: latest.extraAmount ?? null,
        otherAmount: latest.otherAmount || null,
        otherLabel: latest.otherLabel ?? ''
      });
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const ordinary = parsePercent(raw.ordinaryPercent);
    if (ordinary === null || ordinary === undefined) this.form.controls.ordinaryPercent.setErrors({ pattern: true });
    const mode = (raw.extraMode ?? 'NO_APLICA') as ExtraMode;
    const extra = mode === 'PORCENTAJE' ? parsePercent(raw.extraPercent) : undefined;
    if (mode === 'PORCENTAJE' && (extra === null || extra === undefined)) this.form.controls.extraPercent.setErrors({ pattern: true });
    if (mode === 'MONTO_FIJO' && !raw.extraAmount) this.form.controls.extraAmount.setErrors({ required: true });
    if (raw.state === 'HABILITADA' && !raw.baseSalary) this.form.controls.baseSalary.setErrors({ required: true });
    if (this.form.invalid) return;
    const body = {
      effectiveMonth: raw.effectiveMonth,
      state: raw.state as InstructionState,
      baseSalary: raw.baseSalary ?? 0,
      ordinaryBps: ordinary!,
      extraMode: mode,
      ...(mode === 'PORCENTAJE' ? { extraBps: extra! } : {}),
      ...(mode === 'MONTO_FIJO' ? { extraAmount: raw.extraAmount! } : {}),
      otherAmount: raw.otherAmount ?? 0,
      ...(raw.otherLabel.trim() !== '' ? { otherLabel: raw.otherLabel.trim() } : {})
    };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.createAssociationInstruction(
          { path: { id: this.data.member.id }, header: { 'Idempotency-Key': this.key.current() } },
          body
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'ASO_INSTRUCTION_LIMITS') {
        this.failure.set({ key: `association.instruction.limit.${String(failure.params['limit'])}`, params: {} });
      } else if (failure.code === 'ASO_INSTRUCTION_MONTH_BACKWARDS') {
        this.failure.set({ key: 'association.instruction.backwards', params: { last: formatMonth(String(failure.params['last'] ?? '')) } });
      } else if (failure.code === 'ASO_MEMBER_DATES_INVALID') {
        this.failure.set({ key: 'association.instruction.beforeAffiliation', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
