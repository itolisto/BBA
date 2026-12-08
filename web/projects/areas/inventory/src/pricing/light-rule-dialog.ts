import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LightRuleResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_MARGIN_BP, REASON_MAX, REASON_MIN, parsePercent, percentText, reasonLength } from './pricing-rules';

export interface LightRuleDialogData {
  /** The node's id, or `root` for the company's rule. */
  readonly id: string;
  /** What the rule covers: "Toda la empresa" or the node's path and name. */
  readonly scope: string;
  /** The thresholds in force now (the node's own, else the rule it inherits), to start from. */
  readonly startBp: number;
  readonly endBp: number;
  /** The rule's own version, 0 when the node has none: the `If-Match`. */
  readonly version: number;
}

/** A threshold typed as a percentage with at most two decimals, from 0 to 99.99 (BR-INV-027). */
function thresholdValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const bp = parsePercent(text);
  if (bp === null) return { server: { key: 'inventory.pricing.margin.invalid', params: {} } };
  return bp > MAX_MARGIN_BP ? { server: { key: 'inventory.pricing.margin.range', params: { max: percentText(MAX_MARGIN_BP) } } } : null;
}

/**
 * "Editar regla" of "Semáforo de márgenes" (UC-INV-040, `sale_price.update`): the start and the end of the yellow band, typed as
 * percentages and sent as basis points, the start below the end, with a reason; the rule's version as `If-Match` (`"0"` when the
 * node has no rule of its own). A `412` says another person changed it and closes nothing: the page reloads after. Closes with the
 * rule as saved.
 */
@Component({
  selector: 'bba-light-rule-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.pricing.lights.editTitle' | translate: { scope: data.scope } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary note">{{ 'inventory.pricing.lights.editNote' | translate }}</p>
          <bba-field
            data-testid="light-start"
            [label]="'inventory.pricing.lights.start' | translate"
            [hint]="'inventory.pricing.lights.startHint' | translate"
            [control]="start"
            inputMode="decimal"
            [maxLength]="8"
            name="startBp"
          />
          <bba-field
            data-testid="light-end"
            [label]="'inventory.pricing.lights.end' | translate"
            [hint]="'inventory.pricing.lights.endHint' | translate"
            [control]="end"
            inputMode="decimal"
            [maxLength]="8"
            name="endBp"
          />
          <bba-field
            data-testid="light-reason"
            [label]="'inventory.pricing.dialog.reason' | translate"
            [hint]="'inventory.pricing.dialog.reasonHint' | translate: { min: reasonMin, max: reasonMax }"
            [control]="reason"
            [maxLength]="reasonMax"
            name="reason"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="light-rule-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-light-rule"
          [label]="'inventory.dialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class LightRuleDialog {
  protected readonly data = inject<LightRuleDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<LightRuleDialog, LightRuleResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);

  protected readonly reasonMin = REASON_MIN;
  protected readonly reasonMax = REASON_MAX;
  protected readonly start = new FormControl(percentText(this.data.startBp), {
    nonNullable: true,
    validators: [Validators.required, thresholdValidator]
  });
  protected readonly end = new FormControl(percentText(this.data.endBp), {
    nonNullable: true,
    validators: [Validators.required, thresholdValidator]
  });
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, reasonLength] });
  protected readonly form = new FormGroup({ start: this.start, end: this.end, reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const startBp = parsePercent(this.start.value)!;
    const endBp = parsePercent(this.end.value)!;
    if (startBp >= endBp) {
      this.end.setErrors({ server: { key: 'inventory.pricing.lights.order', params: {} } });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setMarginLightRule(
          { path: { id: this.data.id }, header: { 'If-Match': `"${this.data.version}"` } },
          { startBp, endBp, reason: this.reason.value.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set({ key: 'inventory.pricing.lights.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control =
            field.field === 'startBp' ? this.start : field.field === 'endBp' ? this.end : field.field === 'reason' ? this.reason : null;
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
