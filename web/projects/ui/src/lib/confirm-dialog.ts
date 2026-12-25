import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, Injectable, computed, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialog, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { FormControl, Validators } from '@angular/forms';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import { type ApiError, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { Observable, firstValueFrom, from, isObservable, map } from 'rxjs';
import { ButtonComponent } from './button';
import { DateInputComponent } from './date-input';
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
  readonly action?: (reason: string, date: string | null) => Promise<unknown> | Observable<unknown>;
  /**
   * The read that brings the page up to date, run after `action` succeeded (ignored without `action`). The dialog stays open,
   * loading and not closable until it settles, so the buttons behind it are never pressed on the old record, then answers `true`.
   * A failure is ignored, since the action did succeed and the page shows its own read error; the wait ends at
   * `CONFIRM_REFRESH_LIMIT_MS`.
   */
  readonly refresh?: () => Promise<unknown>;
  /**
   * Asks for a written reason first (a void, a reopen). The field is marked required and says "Obligatorio: queda en la bitácora"; the
   * confirm button stays enabled (UX-1) and, pressed with the text empty or shorter than `minLength`, shows the error under the field
   * and does not run `action`. The reason, trimmed, is handed to `action`.
   */
  readonly reason?: {
    readonly label: string;
    readonly maxLength: number;
    /** The least characters, trimmed, the reason needs; 3 by default. */
    readonly minLength?: number;
    /** The hint under the field, a translation key; "Obligatorio: queda en la bitácora" by default. */
    readonly hint?: string;
    /**
     * A one-line input instead of the text area, for a reason the API keeps on one line (it answers `INVALID_FORMAT` on a line
     * break: a deposit correction's void, UC-POS-011).
     */
    readonly singleLine?: boolean;
  };
  /**
   * Asks for a date too, prefilled (a manual entry's reversal date, UC-JRN-004 A3: the original's date by default). The confirm
   * button stays disabled while it is not a valid date on or after `min`; the date is handed to `action`. A refusal shows in the
   * dialog's error line, as any other.
   */
  readonly date?: {
    readonly label: string;
    readonly initial: string;
    readonly min?: string;
    readonly hint?: string;
  };
  /**
   * The params a refusal's text is translated with; by default the API's own `params`. A screen formats here what the text shows
   * as money or a date (the API sends cents and ISO dates).
   */
  readonly errorParams?: (error: ApiError) => Record<string, unknown>;
  /**
   * The key of a refusal's text when the screen says more than the code's own, or null for the code's: a code whose meaning its
   * `params` narrow (UC-SAL-004's `SAL_HAS_COLLECTIONS` with its `reason`).
   */
  readonly errorKey?: (error: ApiError) => string | null;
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
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    TranslatePipe,
    ButtonComponent,
    FieldComponent,
    DateInputComponent
  ],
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
          [hint]="reason.hint ?? 'ui.confirm.reasonHint' | translate"
          [required]="true"
          [autofocus]="true"
        />
      }
      @if (data.date; as date) {
        <bba-date-input
          class="date"
          data-testid="confirm-date"
          [label]="date.label | translate"
          [control]="dateControl"
          [required]="true"
          [min]="date.min ?? null"
          [hint]="date.hint ? (date.hint | translate) : null"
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
        [disabled]="!!data.date && !dateValid()"
        (clicked)="accept()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    p + p {
      margin-top: var(--space-2);
    }
    .form-error,
    .reason,
    .date {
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
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly running = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown>; link: ConfirmErrorLink | null } | null>(null);
  protected readonly reasonControl = new FormControl('', {
    nonNullable: true,
    validators: [Validators.maxLength(this.data.reason?.maxLength ?? 0)]
  });
  protected readonly reasonText = toSignal(this.reasonControl.valueChanges.pipe(map((value) => value.trim())), { initialValue: '' });
  protected readonly dateControl = new FormControl(this.data.date?.initial ?? '', { nonNullable: true });
  private readonly dateValue = toSignal(this.dateControl.valueChanges, { initialValue: this.dateControl.value });
  /** An ISO date the date input accepted, not before `min`. */
  protected readonly dateValid = computed(() => {
    const value = this.dateValue();
    return value.length === 10 && !this.dateControl.errors && value >= (this.data.date?.min ?? '');
  });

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

  /** The reason is asked and the text, trimmed, is too short: the error shows under the field and nothing runs (UX-1: validate on submit). */
  private reasonRefused(): boolean {
    const reason = this.data.reason;
    if (!reason) return false;
    const minLength = reason.minLength ?? MIN_REASON_LENGTH;
    const length = this.reasonText().length;
    if (length >= minLength) return false;
    this.reasonControl.setErrors(length === 0 ? { required: true } : { minlength: { requiredLength: minLength, actualLength: length } });
    this.reasonControl.markAsTouched();
    this.host.nativeElement.querySelector<HTMLElement>('.reason textarea, .reason input')?.focus();
    return true;
  }

  protected async accept(): Promise<void> {
    if (this.running() || this.reasonRefused()) return;
    const action = this.data.action;
    if (!action) {
      this.ref.close(true);
      return;
    }
    this.running.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const result = action(this.reasonText(), this.data.date ? this.dateControl.value : null);
      await firstValueFrom(isObservable(result) ? result : from(result), { defaultValue: undefined });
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
        key: this.data.errorKey?.(failure) ?? errorKey(failure.code),
        params: this.data.errorParams?.(failure) ?? { ...failure.params },
        link: this.data.errorLink?.(failure) ?? null
      });
      this.running.set(false);
      this.ref.disableClose = false;
      return;
    }
    await this.refreshed();
    this.ref.close(true);
  }

  /** Waits for the screen's `refresh`, if any, for no longer than the limit: a read that hangs must not trap the person. */
  private async refreshed(): Promise<void> {
    const refresh = this.data.refresh;
    if (!refresh) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const limit = new Promise<void>((resolve) => (timer = setTimeout(resolve, CONFIRM_REFRESH_LIMIT_MS)));
    try {
      await Promise.race([refresh(), limit]);
    } catch {
      // The action succeeded: the failed read is the page's to show.
    } finally {
      clearTimeout(timer);
    }
  }
}

/** The most the confirmation waits for `refresh` before it closes anyway. */
export const CONFIRM_REFRESH_LIMIT_MS = 10_000;

/** The least characters a required reason has, trimmed (UX-1); a screen may ask for more with `reason.minLength`. */
export const MIN_REASON_LENGTH = 3;

/** A title longer than this (translated, with its params) opens the confirmation at `md`, so it does not wrap over three lines at 440 px. */
export const LONG_CONFIRM_TITLE = 46;

/** Asks before something destructive (destructive-actions.md). The answer is `true` only when the user confirmed. */
@Injectable({ providedIn: 'root' })
export class ConfirmDialogService {
  private readonly dialog = inject(MatDialog);
  private readonly document = inject(DOCUMENT);
  private readonly translate = inject(TranslateService);

  confirm(options: ConfirmOptions): Observable<boolean> {
    // A confirmation asked on a navy-workspace screen, or from its dialog, wears the navy look (ADR-0024, stage 5b; dialogs.md).
    const look = this.document.querySelector('.navy-workspace, .navy-dialog') ? 'navy' : 'default';
    // design-audit-ignore: the documented method name (destructive-actions.md), not window.confirm
    return this.dialog
      .open<ConfirmDialogComponent, ConfirmOptions, boolean>(ConfirmDialogComponent, {
        ...dialogSize(this.sizeOf(options), { look }),
        data: options
      })
      .afterClosed()
      .pipe(map((answer) => answer === true));
  }

  /** `sm` (440 px) for a short title, `md` (640 px) for a long one: the record's number in a title is never cut or wrapped to a corner. */
  private sizeOf(options: ConfirmOptions): 'sm' | 'md' {
    const title = this.translate.instant(options.title, options.params) as string;
    return title.length > LONG_CONFIRM_TITLE ? 'md' : 'sm';
  }
}
