import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { SupplierDocumentChange, SupplierDocumentUploadRequest } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, FileUploadComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { sendToStore } from '../common/file-store';
import { DOCUMENT_EXTENSIONS, DOCUMENT_MAX, DOCUMENT_NAME_MAX, DOCUMENT_TYPES, documentTypeAllowed } from './supplier-rules';

export interface DocumentDialogData {
  readonly supplierId: string;
  /** The supplier's version on screen, sent as `If-Match` (UC-SUP-022). */
  readonly version: number;
}

/** What the dialog closes with: the document attached, or `conflict` when the supplier changed meanwhile (UC-SUP-022 E2). */
export type DocumentDialogResult = SupplierDocumentChange | 'conflict';

type ContentType = SupplierDocumentUploadRequest['file']['contentType'];

/**
 * "Agregar documento" (UC-SUP-021, UC-SUP-022; BR-SUP-020): a name and a file, a PDF or an image of up to 10 MB checked here
 * before sending (the API checks again, and reads the file back). On "Guardar" the upload link is asked, the file sent to the
 * store, and the document attached with the supplier's version on screen.
 */
@Component({
  selector: 'bba-document-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    FileUploadComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'partners.documents.add' | translate }}</h2>
    <mat-dialog-content>
      <div class="form-stack">
        <bba-field
          data-testid="document-name"
          [label]="'partners.documents.name' | translate"
          [control]="name"
          [maxLength]="nameMax"
          name="documentName"
        />
        <bba-file-upload
          data-testid="document-file"
          [label]="'partners.documents.file' | translate"
          [hint]="'partners.documents.hint' | translate"
          [accept]="accept"
          [extensions]="extensions"
          [maxBytes]="max"
          (fileChange)="chosen($event)"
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
      <bba-button variant="text" [label]="'partners.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="upload"
        data-testid="save-document"
        [label]="'partners.documents.save' | translate"
        [disabled]="!file()"
        [loading]="saving()"
        (clicked)="save()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class DocumentDialog {
  protected readonly data = inject<DocumentDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<DocumentDialog, DocumentDialogResult>>(MatDialogRef);
  private readonly api = inject(SupApi);

  protected readonly accept = DOCUMENT_TYPES.join(',');
  protected readonly extensions = DOCUMENT_EXTENSIONS;
  protected readonly max = DOCUMENT_MAX;
  protected readonly nameMax = DOCUMENT_NAME_MAX;
  protected readonly name = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(DOCUMENT_NAME_MAX), Validators.pattern(/\S/)]
  });
  protected readonly file = signal<File | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  /** The picked file, its type checked (UC-SUP-021 E3 "Web"); the size is the picker's. The name defaults to the file's. */
  protected chosen(file: File): void {
    this.failure.set(null);
    if (!documentTypeAllowed(file.type)) {
      this.file.set(null);
      this.failure.set({ key: 'partners.documents.wrongType', params: {} });
      return;
    }
    this.file.set(file);
    if (this.name.value.trim() === '')
      this.name.setValue(
        file.name
          .replace(/\.[^.]+$/, '')
          .slice(0, DOCUMENT_NAME_MAX)
          .trim()
      );
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    const file = this.file();
    this.name.markAsTouched();
    if (this.saving() || !file || this.name.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    const id = this.data.supplierId;
    try {
      const upload = await firstValueFrom(
        this.api.askSupplierDocumentUpload({ path: { id } }, { file: { contentType: file.type as ContentType, size: file.size } })
      );
      try {
        await sendToStore(upload.file.url, upload.file.headers, file);
      } catch {
        this.fail('partners.documents.sendFailed');
        return;
      }
      const change = await firstValueFrom(
        this.api.attachSupplierDocument(
          { path: { id }, header: { 'If-Match': `"${this.data.version}"` } },
          { uploadId: upload.uploadId, name: this.name.value.trim().replace(/\s+/g, ' ') }
        )
      );
      this.dialogRef.close(change);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.fail(errorKey(failure.code), failure.params);
    }
  }

  private fail(key: string, params: Record<string, unknown> = {}): void {
    this.failure.set({ key, params });
    this.saving.set(false);
    this.dialogRef.disableClose = false;
  }
}
