import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, CONFIRM_REFRESH_LIMIT_MS, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';

export interface CommentDialogData {
  readonly title: string;
  readonly message: string;
  readonly params?: Record<string, unknown>;
  readonly confirmLabel: string;
  /** The request to run with the comment (empty, or the trimmed text): it answers when it succeeded. */
  readonly action: (comment: string | null) => Observable<unknown>;
  /** The read that brings the screen up to date after `action` succeeded: the dialog stays open and loading until it settles. */
  readonly refresh: () => Promise<unknown>;
}

/** The longest comment an authorisation takes (UC-PRL-053, UC-PRL-117). */
export const COMMENT_MAX = 300;

/**
 * The confirmation of an authorisation with its optional comment (BR-PRL-077; UC-PRL-053, UC-PRL-117): the approver may say why. The
 * request runs inside the dialog, so a refusal (the stale values, a locked run) shows in it and the dialog stays open. After a
 * success it waits for the screen's `refresh`, as the shared confirmation does, so the old buttons are never pressed (GEN-10).
 */
@Component({
  selector: 'bba-comment-dialog',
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
    <h2 mat-dialog-title>{{ data.title | translate: data.params }}</h2>
    <mat-dialog-content>
      <p>{{ data.message | translate: data.params }}</p>
      <bba-field
        name="note"
        data-testid="approve-comment"
        [multiline]="true"
        [label]="'payroll.requests.comment' | translate"
        [hint]="'payroll.requests.commentHint' | translate"
        [control]="control"
        [maxLength]="max"
      />
      @if (failure(); as failure) {
        <div class="form-error" role="alert" data-testid="comment-error">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="running()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="task_alt"
        data-testid="confirm-comment"
        [label]="data.confirmLabel | translate"
        [loading]="running()"
        (clicked)="accept()"
      />
    </mat-dialog-actions>
  `
})
export class CommentDialog {
  protected readonly data = inject<CommentDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<CommentDialog, boolean>>(MatDialogRef);
  protected readonly max = COMMENT_MAX;
  protected readonly control = new FormControl('', { nonNullable: true, validators: [Validators.maxLength(COMMENT_MAX)] });
  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.running()) this.ref.close(false);
  }

  protected async accept(): Promise<void> {
    if (this.running() || this.control.invalid) return;
    this.running.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const text = this.control.value.trim();
      await firstValueFrom(this.data.action(text === '' ? null : text), { defaultValue: undefined });
    } catch (error) {
      const failure = toApiError(error);
      const first = failure.fieldErrors[0];
      this.failure.set(
        first ? { key: fieldErrorKey(first.code), params: first.params } : { key: errorKey(failure.code), params: failure.params }
      );
      this.running.set(false);
      this.ref.disableClose = false;
      return;
    }
    await this.refreshed();
    this.ref.close(true);
  }

  /** The screen's read, for no longer than the confirmation's own limit; a failed read is the screen's to show. */
  private async refreshed(): Promise<void> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const limit = new Promise<void>((resolve) => (timer = setTimeout(resolve, CONFIRM_REFRESH_LIMIT_MS)));
    try {
      await Promise.race([this.data.refresh(), limit]);
    } catch {
      // The authorisation was made.
    } finally {
      clearTimeout(timer);
    }
  }
}
