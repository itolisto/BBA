import { ChangeDetectionStrategy, Component, Injectable, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { FormControl, Validators } from '@angular/forms';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import { type ApiError, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, firstValueFrom, from, isObservable, map } from 'rxjs';
import { ButtonComponent } from './button';
import { FieldComponent } from './field';
import { dialogSize } from './dialog';

/** What a confirmation says and does (destructive-actions.md). Every text is a translation key. */
export interface ConfirmOptions {
  /** A question naming the verb and the object: "¿Anular la partida 2026-000418?". */
  readonly title: string;
  /** What will happen, concretely. */
  readonly message: string;
  /** Optional: irreversibility or a side effect. */
  readonly warning?: string;
  readonly params?: Record<string, unknown>;
  /** `warn` for anything that removes access, loses data or changes the books. */
  readonly tone?: 'default' | 'warn';
  /** The same verb as the title: "Anular", never "OK" or "Confirmar". */
  readonly confirmLabel: string;
  /** Defaults to "Cancelar". */
  readonly cancelLabel?: string;
  /** Material Symbols name on the confirm button. */
  readonly icon?: string;
  /**
   * The request to run when the user confirms. With it, the dialog shows the progress, blocks Escape and the backdrop while it
   * runs, shows the API's error code inline on failure and stays open, and answers `true` only after it succeeded. Without it the
   * dialog answers `true` as soon as the user confirms.
   */
  readonly action?: (reason: string) => Promise<unknown> | Observable<unknown>;
  /**
   * Asks for a written reason first (a void, a reopen). The confirm button stays disabled until the text, trimmed, is not empty;
   * the reason is handed to `action`.
   */
  readonly reason?: {
    readonly label: string;
    readonly maxLength: number;
    /**
     * A one-line input instead of the text area, for a reason the API keeps on one line (it answers `INVALID_FORMAT` on a line
     * break: a deposit correction's void, UC-POS-011).
     */
    readonly singleLine?: boolean;
  };
  /**
   * The params a refusal's text is translated with; by default the API's own `params`. A screen formats here what the text shows
   * as money or a date (the API sends cents and ISO dates).
   */
  readonly errorParams?: (error: ApiError) => Record<string, unknown>;
  /**
   * A link under a refusal's text to where it is resolved (the month's bank reconciliation of `TRE_ENTRY_RECONCILED`), or null for
   * none. Following it closes the dialog, answering `false`, and navigates.
   */
  readonly errorLink?: (error: ApiError) => ConfirmErrorLink | null;
}

/** Where a refusal is resolved: a translation key for the link's text, its params, and the route it opens. */
export interface ConfirmErrorLink {
  readonly label: string;
  readonly params?: Record<string, unknown>;
  readonly route: readonly (string | number)[];
  readonly queryParams?: Readonly<Record<string, string>>;
}

@Component({
  selector: 'bba-confirm-dialog',
  imports: [MatDialogTitle, MatDialogContent, MatDialogActions, MatIcon, TranslatePipe, ButtonComponent, FieldComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ data.title | translate: data.params }}</h2>
    <mat-dialog-content>
      <p>{{ data.message | translate: data.params }}</p>
      @if (data.warning) {
        <p class="text-secondary">{{ data.warning | translate: data.params }}</p>
      }
      @if (data.reason; as reason) {
        <bba-field
          class="reason"
          [label]="reason.label | translate"
          [control]="reasonControl"
          [multiline]="!reason.singleLine"
          [maxLength]="reason.maxLength"
          [autofocus]="true"
        />
      }
      @if (failure(); as failed) {
        <div class="form-error" role="alert">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failed.key | translate: failed.params }}</span>
        </div>
        @if (failed.link; as link) {
          <a class="error-link" data-testid="confirm-error-link" [href]="href(link)" (click)="follow($event, link)">{{
            link.label | translate: link.params
          }}</a>
        }
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button
        variant="text"
        [label]="data.cancelLabel ?? 'ui.confirm.cancel' | translate"
        [disabled]="running()"
        (clicked)="cancel()"
      />
      <bba-button
        variant="filled"
        [tone]="data.tone ?? 'default'"
        [icon]="data.icon ?? null"
        [label]="data.confirmLabel | translate"
        [loading]="running()"
        [disabled]="!!data.reason && !reasonText()"
        (clicked)="accept()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p + p {
      margin-top: var(--space-2);
    }
    .form-error,
    .reason {
      margin-top: var(--space-3);
    }
    .error-link {
      display: inline-block;
      margin-top: var(--space-2);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class ConfirmDialogComponent {
  protected readonly data = inject<ConfirmOptions>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ConfirmDialogComponent, boolean>>(MatDialogRef);
  private readonly router = inject(Router);
  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; link: ConfirmErrorLink | null } | null>(null);
  protected readonly reasonControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.maxLength(this.data.reason?.maxLength ?? 0)]
  });
  protected readonly reasonText = toSignal(this.reasonControl.valueChanges.pipe(map((value) => value.trim())), { initialValue: '' });

  protected href(link: ConfirmErrorLink): string {
    return this.router.serializeUrl(this.router.createUrlTree([...link.route], { queryParams: link.queryParams ?? {} }));
  }

  /** The refusal's way out: the dialog closes (nothing was done) and the app goes where it is resolved. */
  protected follow(event: MouseEvent, link: ConfirmErrorLink): void {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.button !== 0) return;
    event.preventDefault();
    this.ref.close(false);
    void this.router.navigate([...link.route], { queryParams: link.queryParams ?? {} });
  }

  protected cancel(): void {
    if (!this.running()) this.ref.close(false);
  }

  protected async accept(): Promise<void> {
    if (this.running()) return;
    const action = this.data.action;
    if (!action) {
      this.ref.close(true);
      return;
    }
    this.running.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const result = action(this.reasonText());
      await firstValueFrom(isObservable(result) ? result : from(result), { defaultValue: undefined });
      this.ref.close(true);
    } catch (error) {
      // The code's text with the API's params (the line and product of a refused void), shaped by the screen when it asks to.
      const failure = toApiError(error);
      // An API field error on the reason (too long, a line break in a one-line reason) is said under the field too.
      const onReason = failure.fieldErrors.find((field) => field.field === 'reason');
      if (onReason) {
        this.reasonControl.setErrors({ server: { key: fieldErrorKey(onReason.code), params: onReason.params } });
        this.reasonControl.markAsTouched();
      }
      this.failure.set({
        key: errorKey(failure.code),
        params: this.data.errorParams?.(failure) ?? { ...failure.params },
        link: this.data.errorLink?.(failure) ?? null
      });
      this.running.set(false);
      this.ref.disableClose = false;
    }
  }
}

/** Asks before something destructive (destructive-actions.md). The answer is `true` only when the user confirmed. */
@Injectable({ providedIn: 'root' })
export class ConfirmDialogService {
  private readonly dialog = inject(MatDialog);

  confirm(options: ConfirmOptions): Observable<boolean> {
    // design-audit-ignore: the documented method name (destructive-actions.md), not window.confirm
    return this.dialog
      .open<ConfirmDialogComponent, ConfirmOptions, boolean>(ConfirmDialogComponent, { ...dialogSize('sm'), data: options })
      .afterClosed()
      .pipe(map((answer) => answer === true));
  }
}
