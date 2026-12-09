import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PriceSettingsResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_RATE_BP, REASON_MAX, REASON_MIN, formatPercent, parsePercent, percentText, reasonLength } from './pricing-rules';

/** The segments that carry a discount rate (BR-SAL-024). */
export type DiscountSegment = 'SOCIO' | 'EMPLEADO' | 'INSTITUCIONAL';

export interface SegmentRateDialogData {
  readonly segment: DiscountSegment;
  /** The segment's rate now, in basis points, to start from. */
  readonly rateBp: number;
  /** The settings' version as UC-INV-027 gave it: the `If-Match`. */
  readonly version: number;
}

/** A percentage with at most two decimals, from 0 to 50 (BR-SAL-024). */
function rateValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const bp = parsePercent(text);
  if (bp === null) return { server: { key: 'inventory.pricing.settings.rateInvalid', params: {} } };
  return bp > MAX_RATE_BP ? { server: { key: 'inventory.pricing.settings.rateRange', params: { max: percentText(MAX_RATE_BP) } } } : null;
}

/**
 * "Cambiar tasa" of "Descuentos por segmento" (UC-INV-028, `sale_price.update`): one segment's rate typed as a percentage and sent
 * as basis points, with a reason that goes to the history, and the settings' version as `If-Match` (`"0"` while the company never
 * set one). A `412` says another person changed a rate: the settings are read again, the dialog keeps what was typed and says the
 * rate now. Closes with the settings as saved.
 */
@Component({
  selector: 'bba-segment-rate-dialog',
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
    <h2 mat-dialog-title>
      {{
        'inventory.pricing.settings.changeTitle' | translate: { segment: 'inventory.pricing.settings.segments.' + data.segment | translate }
      }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field
            data-testid="segment-rate"
            [label]="'inventory.pricing.settings.segmentRate' | translate"
            [hint]="'inventory.pricing.settings.rateHint' | translate: { max: maxRate }"
            [control]="rate"
            inputMode="decimal"
            [maxLength]="8"
            name="rateBp"
          />
          <bba-field
            data-testid="segment-reason"
            [label]="'inventory.pricing.settings.reason' | translate"
            [hint]="'inventory.pricing.settings.reasonHint' | translate: { min: reasonMin, max: reasonMax }"
            [control]="reason"
            [maxLength]="reasonMax"
            name="reason"
          />
          <p class="text-secondary note">{{ 'inventory.pricing.settings.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="settings-failure">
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
          data-testid="save-settings"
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
export class SegmentRateDialog {
  protected readonly data = inject<SegmentRateDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SegmentRateDialog, PriceSettingsResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  /** The version the page read; a conflict reads the settings again and moves it. */
  private version = this.data.version;

  protected readonly maxRate = percentText(MAX_RATE_BP);
  protected readonly reasonMin = REASON_MIN;
  protected readonly reasonMax = REASON_MAX;
  protected readonly rate = new FormControl(percentText(this.data.rateBp), {
    nonNullable: true,
    validators: [Validators.required, rateValidator]
  });
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, reasonLength] });
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ rate: this.rate, reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const bp = parsePercent(this.rate.value);
    if (this.form.invalid || bp === null) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.updatePriceSettings(
          { header: { 'If-Match': `"${this.version}"` } },
          { segment: this.data.segment, rateBp: bp, reason: this.reason.value.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E2: another person changed a rate (or set the first): read the settings again and say the rate now; the user decides again.
        try {
          const now = await firstValueFrom(this.api.getPriceSettings());
          this.version = now.version;
          const rateNow =
            this.data.segment === 'SOCIO' ? now.socioBp : this.data.segment === 'EMPLEADO' ? now.empleadoBp : now.institucionalBp;
          this.failure.set({ key: 'inventory.pricing.settings.conflict', params: { rate: formatPercent(rateNow) } });
        } catch {
          this.failure.set({ key: 'inventory.pricing.settings.conflict', params: {} });
        }
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = field.field === 'rateBp' ? this.rate : field.field === 'reason' ? this.reason : null;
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
