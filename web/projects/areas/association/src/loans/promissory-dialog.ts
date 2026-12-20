import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ButtonComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from './dialog-failure';
import { PLACE_MAX } from './request-rules';

export interface PromissoryDialogData {
  readonly loan: AssociationLoanResponse;
}

/**
 * "Emitir pagaré" (UC-ASO-047): the two places the pagaré names, its number `PG-NNNNNN` given by the server, once. A second issue is
 * refused (`ASO_PROMISSORY_ALREADY_ISSUED`). Closes with the loan, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-promissory-dialog',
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
    <h2 mat-dialog-title>{{ 'association.requests.issue.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.requests.issue.note' | translate }}</p>
          <bba-field
            name="issuePlace"
            data-testid="issue-place"
            [label]="'association.requests.issue.issuePlace' | translate"
            [control]="form.controls.issuePlace"
            [maxLength]="placeMax"
          />
          <bba-field
            name="paymentPlace"
            data-testid="payment-place"
            [label]="'association.requests.issue.paymentPlace' | translate"
            [control]="form.controls.paymentPlace"
            [maxLength]="placeMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="issue-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-issue"
          [label]="'association.requests.issue.save' | translate"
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
export class PromissoryDialog {
  private readonly data = inject<PromissoryDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PromissoryDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);

  protected readonly placeMax = PLACE_MAX;
  protected readonly form = new FormGroup({
    issuePlace: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PLACE_MAX)] }),
    paymentPlace: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PLACE_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.issuePlace.trim() === '') this.form.controls.issuePlace.setErrors({ required: true });
    if (raw.paymentPlace.trim() === '') this.form.controls.paymentPlace.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const loan = this.data.loan;
      const saved = await firstValueFrom(
        this.api.issueAssociationLoanPromissoryNote(
          { path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } },
          { issuePlace: raw.issuePlace.trim(), paymentPlace: raw.paymentPlace.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
