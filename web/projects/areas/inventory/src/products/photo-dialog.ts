import { ChangeDetectionStrategy, Component, OnDestroy, inject, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { ProductResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, FileUploadComponent, ThumbnailComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PHOTO_EXTENSIONS, PHOTO_MAX, PHOTO_TYPES, makeThumbnail, photoTypeAllowed, sendToStore } from './photo';

export interface PhotoDialogData {
  product: ProductResponse;
}

/** What the dialog closes with: the product with its new photo, or `conflict` when it changed meanwhile (UC-INV-017 E2). */
export type PhotoDialogResult = ProductResponse | 'conflict';

type Chosen = { file: File; thumbnail: Blob; preview: string };

/**
 * "Agregar foto" / "Cambiar foto" (UC-INV-016, UC-INV-017; BR-INV-019): the file picked, its thumbnail drawn here and shown, then on
 * "Guardar" the two links asked, both files sent to the store, and the photo set with the version on screen.
 */
@Component({
  selector: 'bba-photo-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ButtonComponent,
    FileUploadComponent,
    ThumbnailComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (data.product.photo ? 'inventory.photo.change' : 'inventory.photo.add') | translate }}</h2>
    <mat-dialog-content>
      <div class="form-stack">
        <p class="text-secondary">{{ 'inventory.photo.note' | translate }}</p>
        <bba-file-upload
          data-testid="photo-file"
          [label]="'inventory.photo.file' | translate"
          [hint]="'inventory.photo.hint' | translate"
          [accept]="accept"
          [extensions]="extensions"
          [maxBytes]="max"
          (fileChange)="chosen($event)"
        />
        @if (preparing()) {
          <p class="text-secondary" role="status">{{ 'inventory.photo.preparing' | translate }}</p>
        }
        @if (choice(); as c) {
          <div class="preview" data-testid="photo-preview">
            <bba-thumbnail size="lg" [src]="c.preview" [alt]="data.product.name" />
            <span class="text-secondary">{{ 'inventory.photo.ready' | translate }}</span>
          </div>
        }
      </div>
      @if (failure(); as failure) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure | translate }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="upload"
        data-testid="save-photo"
        [label]="'inventory.photo.save' | translate"
        [disabled]="!choice()"
        [loading]="saving()"
        (clicked)="save()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    .preview {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class PhotoDialog implements OnDestroy {
  protected readonly data = inject<PhotoDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PhotoDialog, PhotoDialogResult>>(MatDialogRef);
  private readonly api = inject(InvApi);

  protected readonly accept = PHOTO_TYPES.join(',');
  protected readonly extensions = PHOTO_EXTENSIONS;
  protected readonly max = PHOTO_MAX;
  protected readonly choice = signal<Chosen | null>(null);
  protected readonly preparing = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);
  /** The latest pick: a slower thumbnail of an earlier pick never replaces a later one. */
  private pick = 0;

  ngOnDestroy(): void {
    this.release();
  }

  /** The picked file, checked and its thumbnail drawn (BR-INV-019; V136's "Seleccione JPG, PNG o WebP de hasta 10 MB."). */
  protected async chosen(file: File): Promise<void> {
    const pick = ++this.pick;
    this.release();
    this.failure.set(null);
    if (!photoTypeAllowed(file.type)) {
      this.failure.set('inventory.photo.wrongType');
      return;
    }
    this.preparing.set(true);
    try {
      const thumbnail = await makeThumbnail(file);
      if (pick !== this.pick) return;
      this.choice.set({ file, thumbnail, preview: URL.createObjectURL(thumbnail) });
    } catch {
      if (pick === this.pick) this.failure.set('inventory.photo.unreadable');
    } finally {
      if (pick === this.pick) this.preparing.set(false);
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    const choice = this.choice();
    if (this.saving() || !choice) return;
    const product = this.data.product;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const upload = await firstValueFrom(
        this.api.askProductPhotoUpload(
          { path: { id: product.id } },
          {
            photo: { contentType: choice.file.type, size: choice.file.size },
            thumbnail: { contentType: 'image/jpeg', size: choice.thumbnail.size }
          }
        )
      );
      try {
        await sendToStore(upload.photo.url, upload.photo.headers, choice.file);
        await sendToStore(upload.thumbnail.url, upload.thumbnail.headers, choice.thumbnail);
      } catch {
        this.fail('inventory.photo.sendFailed');
        return;
      }
      const saved = await firstValueFrom(
        this.api.setProductPhoto(
          { path: { id: product.id }, header: { 'If-Match': `"${product.version}"` } },
          { uploadId: upload.uploadId }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.fail(errorKey(failure.code));
    }
  }

  private fail(key: string): void {
    this.failure.set(key);
    this.saving.set(false);
    this.dialogRef.disableClose = false;
  }

  private release(): void {
    const preview = this.choice()?.preview;
    if (preview) URL.revokeObjectURL(preview);
    this.choice.set(null);
  }
}
