import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { sendToStore } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, FileUploadComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from './dialog-failure';
import { PROMISSORY_EXTENSIONS, PROMISSORY_MAX_BYTES, PROMISSORY_TYPES, REFERENCE_MAX, promissoryTypeAllowed } from './request-rules';

export interface SignedPromissoryDialogData {
  readonly loan: AssociationLoanResponse;
}

/** Refusals after which the upload asked is spent or unusable: the next try asks again and sends the file again. */
const SPENT = ['FILE_UPLOAD_NOT_FOUND', 'FILE_NOT_UPLOADED', 'FILE_TYPE_NOT_ALLOWED', 'FILE_TOO_LARGE', 'ASO_PROMISSORY_DUPLICATE'];

/**
 * "Adjuntar pagaré firmado" (UC-ASO-059 asks, UC-ASO-049 confirms; BR-ASO-019): a PDF, JPEG or PNG of up to 8 MB, the day it was
 * signed and the reference of the signed contract. The browser sends the file to the store with the presigned `PUT` the ask
 * answered, exactly as the product photo does, then confirms; the confirm moves the loan to its release. A refusal of the
 * confirm that leaves the upload valid (a wrong date, a reference already used) keeps it, so the person corrects the form without
 * sending the file again. Closes with the loan, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-signed-promissory-dialog',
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.requests.signed.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.requests.signed.note' | translate }}</p>
          <bba-file-upload
            data-testid="signed-file"
            [label]="'association.requests.signed.file' | translate"
            [hint]="'association.requests.signed.fileHint' | translate"
            [accept]="accept"
            [extensions]="extensions"
            [maxBytes]="max"
            (fileChange)="chosen($event)"
          />
          <bba-date-input
            name="signedOn"
            data-testid="signed-on"
            [label]="'association.requests.signed.signedOn' | translate"
            [max]="today"
            [control]="form.controls.signedOn"
          />
          <bba-field
            name="contractSignedReference"
            data-testid="signed-reference"
            [label]="'association.requests.signed.reference' | translate"
            [hint]="'association.requests.signed.referenceHint' | translate"
            [control]="form.controls.contractSignedReference"
            [maxLength]="referenceMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="signed-error">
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
          data-testid="save-signed"
          [label]="'association.requests.signed.save' | translate"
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
export class SignedPromissoryDialog {
  private readonly data = inject<SignedPromissoryDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SignedPromissoryDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);

  protected readonly accept = PROMISSORY_TYPES.join(',');
  protected readonly extensions = PROMISSORY_EXTENSIONS;
  protected readonly max = PROMISSORY_MAX_BYTES;
  protected readonly referenceMax = REFERENCE_MAX;
  protected readonly today = todayInGuatemala();
  protected readonly form = new FormGroup({
    signedOn: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    contractSignedReference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REFERENCE_MAX)]
    })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private file: File | null = null;
  /** The upload the store already has for [file]: asked and sent, waiting for the confirm. */
  private upload: { readonly id: string; readonly file: File } | null = null;

  protected chosen(file: File): void {
    this.file = file;
    this.upload = null;
    this.failure.set(promissoryTypeAllowed(file.type) ? null : { key: 'association.requests.signed.wrongType', params: {}, code: 'LOCAL' });
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.contractSignedReference.trim() === '') this.form.controls.contractSignedReference.setErrors({ required: true });
    const file = this.file;
    if (!file) {
      this.failure.set({ key: 'association.requests.signed.noFile', params: {}, code: 'LOCAL' });
      return;
    }
    if (!promissoryTypeAllowed(file.type)) {
      this.failure.set({ key: 'association.requests.signed.wrongType', params: {}, code: 'LOCAL' });
      return;
    }
    if (this.form.invalid) return;
    const loan = this.data.loan;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      if (!this.upload || this.upload.file !== file) {
        const asked = await firstValueFrom(
          this.api.askAssociationLoanPromissoryUpload(
            { path: { id: loan.id } },
            { contentType: file.type as 'application/pdf' | 'image/jpeg' | 'image/png', size: file.size }
          )
        );
        try {
          await sendToStore(asked.pagare.url, asked.pagare.headers, file);
        } catch {
          this.failure.set({ key: 'association.requests.signed.sendFailed', params: {}, code: 'LOCAL' });
          this.saving.set(false);
          this.dialogRef.disableClose = false;
          return;
        }
        this.upload = { id: asked.uploadId, file };
      }
      const saved = await firstValueFrom(
        this.api.confirmAssociationLoanPromissoryNote(
          { path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } },
          { uploadId: this.upload.id, signedOn: raw.signedOn, contractSignedReference: raw.contractSignedReference.trim() }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      if (SPENT.includes(failure.code)) this.upload = null;
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
