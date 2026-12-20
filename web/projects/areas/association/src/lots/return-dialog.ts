import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLotResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, sendToStore } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, FileUploadComponent, MoneyInputComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { LOT_REFERENCE_MAX, RETURN_EXTENSIONS, RETURN_MAX_BYTES, RETURN_TYPE } from './lot-rules';

export interface ReturnDialogData {
  readonly lot: Pick<AssociationLotResponse, 'id' | 'number' | 'month'>;
}

/** What the dialog answers: the upload was made (the lot is reloaded to show the return and its errors), or nothing. */
export type ReturnResult = 'uploaded';

/** Refusals after which the upload asked is spent: the next try asks again and sends the file again (UC-ASO-065). */
const SPENT = [
  'FILE_UPLOAD_NOT_FOUND',
  'FILE_NOT_UPLOADED',
  'FILE_TYPE_NOT_ALLOWED',
  'FILE_TOO_LARGE',
  'ASO_LOT_RETURN_INVALID',
  'ASO_LOT_FILE_ALREADY_APPLIED'
];

/**
 * "Subir retorno de RR. HH." (UC-ASO-074 asks, UC-ASO-065 confirms; BR-ASO-025): the XLSX HR answers with, up to 12 MB, and the
 * payroll entry it was deducted in (reference, date, total). The browser sends the file to the store with the presigned `PUT` the ask
 * answered, then confirms. A return with errors is kept by the server with its cell list (`ASO_LOT_RETURN_INVALID`): the dialog
 * closes and the lot's page shows it. Any other refusal stays here with its text; one that leaves the upload valid (a wrong date, a
 * reference used) keeps it, so the person corrects the entry without sending the file again. One `Idempotency-Key` per confirm.
 */
@Component({
  selector: 'bba-lot-return-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    FileUploadComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.lots.return.title' | translate: { number: data.lot.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.lots.return.note' | translate }}</p>
          <bba-file-upload
            data-testid="return-file"
            [label]="'association.lots.return.file' | translate"
            [hint]="'association.lots.return.fileHint' | translate"
            [accept]="accept"
            [extensions]="extensions"
            [maxBytes]="max"
            (fileChange)="chosen($event)"
          />
          <bba-field
            name="payrollEntryReference"
            data-testid="return-reference"
            [label]="'association.lots.return.reference' | translate"
            [hint]="'association.lots.return.referenceHint' | translate"
            [control]="form.controls.payrollEntryReference"
            [maxLength]="referenceMax"
          />
          <div class="row">
            <bba-date-input
              name="payrollEntryDate"
              data-testid="return-date"
              [label]="'association.lots.return.date' | translate"
              [max]="today"
              [control]="form.controls.payrollEntryDate"
            />
            <bba-money-input
              name="payrollEntryTotal"
              data-testid="return-total"
              [label]="'association.lots.return.total' | translate"
              [control]="form.controls.payrollEntryTotal"
            />
          </div>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="return-error">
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
          icon="upload"
          data-testid="save-return"
          [label]="'association.lots.return.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
    }
    .row > * {
      flex: 1 1 12rem;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ReturnDialog {
  protected readonly data = inject<ReturnDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReturnDialog, ReturnResult>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly key = new IdempotencyKey();
  protected readonly accept = RETURN_TYPE;
  protected readonly extensions = RETURN_EXTENSIONS;
  protected readonly max = RETURN_MAX_BYTES;
  protected readonly referenceMax = LOT_REFERENCE_MAX;
  protected readonly today = todayInGuatemala();
  protected readonly form = new FormGroup({
    payrollEntryReference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(LOT_REFERENCE_MAX)]
    }),
    payrollEntryDate: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    payrollEntryTotal: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(0)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private file: File | null = null;
  /** The upload the store already has for [file]: asked and sent, waiting for the confirm. */
  private upload: { readonly id: string; readonly file: File } | null = null;

  protected chosen(file: File): void {
    this.file = file;
    this.upload = null;
    this.failure.set(null);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.payrollEntryReference.trim() === '') this.form.controls.payrollEntryReference.setErrors({ required: true });
    const file = this.file;
    if (!file) {
      this.failure.set({ key: 'association.lots.return.noFile', params: {}, code: 'LOCAL' });
      return;
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      if (!this.upload || this.upload.file !== file) {
        const asked = await firstValueFrom(
          this.api.askAssociationLotReturnUpload({ path: { id: this.data.lot.id } }, { contentType: RETURN_TYPE, size: file.size })
        );
        try {
          await sendToStore(asked.retorno.url, asked.retorno.headers, file);
        } catch {
          this.failure.set({ key: 'association.lots.return.sendFailed', params: {}, code: 'LOCAL' });
          this.saving.set(false);
          this.dialogRef.disableClose = false;
          return;
        }
        this.upload = { id: asked.uploadId, file };
      }
      await firstValueFrom(
        this.api.confirmAssociationLotReturn(
          { path: { id: this.data.lot.id }, header: { 'Idempotency-Key': this.key.current() } },
          {
            uploadId: this.upload.id,
            payrollEntryReference: raw.payrollEntryReference.trim(),
            payrollEntryDate: raw.payrollEntryDate,
            payrollEntryTotal: raw.payrollEntryTotal!
          }
        )
      );
      this.key.renew();
      this.dialogRef.close('uploaded');
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      // A return with errors is kept: the lot's page lists them, so the dialog hands over.
      if (failure.code === 'ASO_LOT_RETURN_INVALID') {
        this.dialogRef.close('uploaded');
        return;
      }
      if (SPENT.includes(failure.code)) this.upload = null;
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
