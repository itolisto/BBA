import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLotResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ButtonComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { LOT_REFERENCE_MAX } from './lot-rules';

export interface SendDialogData {
  readonly lot: Pick<AssociationLotResponse, 'id' | 'number' | 'version'>;
}

/**
 * "Registrar envío a RR. HH." (UC-ASO-064, BR-ASO-024): the reference under which HR received the file. The sending is recorded
 * before a return is accepted; the server holds the rest. Closes with the lot as saved, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-lot-send-dialog',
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
    <h2 mat-dialog-title>{{ 'association.lots.send.title' | translate: { number: data.lot.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.lots.send.note' | translate }}</p>
          <bba-field
            name="reference"
            data-testid="send-reference"
            [label]="'association.lots.send.reference' | translate"
            [hint]="'association.lots.send.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceMax"
            [autofocus]="true"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="send-error">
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
          icon="send"
          data-testid="save-send"
          [label]="'association.lots.send.save' | translate"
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
export class SendDialog {
  protected readonly data = inject<SendDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SendDialog, AssociationLotResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  protected readonly referenceMax = LOT_REFERENCE_MAX;
  protected readonly form = new FormGroup({
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LOT_REFERENCE_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const reference = this.form.getRawValue().reference.trim();
    if (reference === '') this.form.controls.reference.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.sendAssociationLot({ path: { id: this.data.lot.id }, header: { 'If-Match': `"${this.data.lot.version}"` } }, { reference })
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
