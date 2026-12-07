import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashSettingsResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, MoneyInputComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_DIFFERENCE_LIMIT } from '../cash-rules';

export interface LimitDialogResult {
  readonly saved: CashSettingsResponse;
}

function limitRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  if (value === null) return null;
  if (value < 0) return { server: { key: 'sales.cash.sessions.limitNegative', params: {} } };
  return value > MAX_DIFFERENCE_LIMIT
    ? { server: { key: 'sales.cash.sessions.limitTooHigh', params: { max: formatMoney(MAX_DIFFERENCE_LIMIT) } } }
    : null;
}

/**
 * "Límite de diferencias de caja" (UC-POS-009, `cash.configure`): the amount above which a close's difference waits for a second
 * person's review (BR-POS-007). Saves with the version UC-POS-008 gave (`"0"` when the company never set it), the singleton's
 * `If-Match` sent here; a conflict reads the limit again, says it and keeps the dialog.
 */
@Component({
  selector: 'bba-limit-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cash.sessions.limitTitle' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-money-input
            data-testid="limit-amount"
            [label]="'sales.cash.sessions.limitField' | translate"
            [control]="amount"
            name="differenceLimit"
          />
          <p class="text-secondary note">{{ 'sales.cash.sessions.limitNote' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="limit-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-limit"
          [label]="'sales.cash.sessions.limitSave' | translate"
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
export class LimitDialog {
  private readonly dialogRef = inject<MatDialogRef<LimitDialog, LimitDialogResult>>(MatDialogRef);
  private readonly api = inject(PosApi);
  /** The settings as last read: their version is the `If-Match`. */
  private current = inject<CashSettingsResponse>(MAT_DIALOG_DATA);

  protected readonly amount = new FormControl<number | null>(this.current.differenceLimit, [Validators.required, limitRange]);
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ amount: this.amount });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.amount.markAsTouched();
    if (this.amount.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setCashSettings({ header: { 'If-Match': `"${this.current.version}"` } }, { differenceLimit: this.amount.value! })
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E2: another person changed it: read it again and say what it is now; the user decides again.
        try {
          this.current = await firstValueFrom(this.api.getCashSettings());
        } catch {
          // The next save answers again.
        }
        this.failure.set({ key: 'sales.cash.sessions.limitConflict', params: { limit: formatMoney(this.current.differenceLimit) } });
      } else if (failure.fieldErrors.length > 0) {
        const field = failure.fieldErrors[0];
        this.amount.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        this.failure.set({ key: 'sales.cash.invalid', params: {} });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
