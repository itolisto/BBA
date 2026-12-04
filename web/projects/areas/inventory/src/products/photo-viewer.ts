import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { ButtonComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';

export interface PhotoViewerData {
  name: string;
  url: string;
}

/** The photo as it was picked (BR-INV-019: the thumbnail on the page opens it), fitted to the dialog. */
@Component({
  selector: 'bba-photo-viewer',
  imports: [MatDialogTitle, MatDialogContent, MatDialogActions, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ data.name }}</h2>
    <mat-dialog-content>
      <img data-testid="photo-full" [src]="data.url" [alt]="'inventory.photo.alt' | translate: { name: data.name }" />
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'inventory.photo.close' | translate" (clicked)="dialogRef.close()" />
    </mat-dialog-actions>
  `,
  styles: `
    img {
      display: block;
      max-width: 100%;
      max-height: 70vh;
      margin: 0 auto;
      object-fit: contain;
    }
  `
})
export class PhotoViewer {
  protected readonly data = inject<PhotoViewerData>(MAT_DIALOG_DATA);
  protected readonly dialogRef = inject<MatDialogRef<PhotoViewer>>(MatDialogRef);
}
