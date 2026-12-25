import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { SaleNotePostingResponse, SaleNoteResponse } from '@bba/api';
import { ButtonComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { NotePosting } from './sale-note-posting';

export interface NoteReview {
  readonly posting: SaleNotePostingResponse;
  readonly refundForm: SaleNoteResponse['refundForm'];
  readonly sale: string;
  readonly customer: string;
  /** The reason's kind in words. */
  readonly reason: string;
}

/**
 * The review step of a credit note's request (V344 N-108, UC-SAL-070): what the note would post, then "Solicitar" or "Volver" to
 * the form, which keeps what was typed. It writes nothing; answers true to go on.
 */
@Component({
  selector: 'bba-sale-note-review-dialog',
  imports: [MatDialogTitle, MatDialogContent, MatDialogActions, ButtonComponent, NotePosting, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.notePosting.review.title' | translate }}</h2>
    <mat-dialog-content>
      <p data-testid="review-message">{{ 'sales.notePosting.review.message' | translate: data }}</p>
      <bba-note-posting [posting]="data.posting" [refundForm]="data.refundForm" />
      <p class="text-secondary" data-testid="review-warning">
        {{ (data.refundForm === 'EFECTIVO' ? 'sales.noteForm.confirm.warningCash' : 'sales.noteForm.confirm.warning') | translate }}
        {{ 'sales.notePosting.asOfNow' | translate }}
      </p>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" data-testid="review-back" [label]="'sales.notePosting.review.back' | translate" (clicked)="close(false)" />
      <bba-button variant="filled" icon="send" [label]="'sales.noteForm.confirm.confirm' | translate" (clicked)="close(true)" />
    </mat-dialog-actions>
  `,
  styles: `
    p {
      margin: 0 0 var(--space-3);
    }
    bba-note-posting + p {
      margin: var(--space-3) 0 0;
    }
  `
})
export class SaleNoteReviewDialog {
  protected readonly data = inject<NoteReview>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<SaleNoteReviewDialog, boolean>>(MatDialogRef);

  protected close(confirmed: boolean): void {
    this.ref.close(confirmed);
  }
}
