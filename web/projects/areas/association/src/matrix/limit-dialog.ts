import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AuthorisationMatrixResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, MoneyInputComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface LimitDialogData {
  readonly matrix: AuthorisationMatrixResponse;
}

const ACT_LENGTH = 80;

/**
 * "Cambiar límite" (UC-ASO-014): the Board moves the amount up to which the Gerencia approves a credit, with the act that decided
 * it. A limit of Q 0.00 sends every credit to the Junta. The version of the settings goes as `If-Match`; a `412` asks to reload.
 * Closes with the matrix as it is now.
 */
@Component({
  selector: 'bba-limit-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.matrix.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-banner tone="info">{{ 'association.matrix.dialog.note' | translate }}</bba-banner>
          <bba-money-input
            name="approvalLimit"
            [label]="'association.matrix.dialog.limit' | translate"
            [hint]="'association.matrix.dialog.limitHint' | translate"
            [control]="form.controls.approvalLimit"
          />
          <bba-field
            name="actReference"
            [label]="'association.matrix.dialog.act' | translate"
            [control]="form.controls.actReference"
            [maxLength]="actLength"
          />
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
          data-testid="save-limit"
          [label]="'association.matrix.dialog.save' | translate"
          [loading]="saving()"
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
export class LimitDialog {
  private readonly data = inject<LimitDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<LimitDialog, AuthorisationMatrixResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);

  protected readonly actLength = ACT_LENGTH;
  protected readonly form = new FormGroup({
    approvalLimit: new FormControl<number | null>(this.data.matrix.limit.amount, { validators: [Validators.required] }),
    actReference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(ACT_LENGTH)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.approvalLimit === null) this.form.controls.approvalLimit.setErrors({ required: true });
    if (raw.actReference.trim() === '') this.form.controls.actReference.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.changeAssociationLimit(
          { header: { 'If-Match': `"${this.data.matrix.version}"` } },
          { approvalLimit: raw.approvalLimit!, actReference: raw.actReference.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set({ key: 'association.matrix.dialog.conflict', params: {} });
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
