import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { BankStatementResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { MAX_CLOSING_BALANCE, closeFigures, parseSignedMoney, proposedClosing, reconciliationError } from '../reconciliation-rules';

export interface CloseDialogData {
  readonly statement: BankStatementResponse;
  /** The month in words ("noviembre de 2026"). */
  readonly periodLabel: string;
}

/** UC-TRE-013 E2: a signed amount within ±1 000 000 000 000.00, in the field's own words. */
function closingBalance(control: AbstractControl<string>): ValidationErrors | null {
  const value = parseSignedMoney(control.value);
  if (control.value.trim() === '') return null;
  return value !== null && Math.abs(value) <= MAX_CLOSING_BALANCE
    ? null
    : { server: { key: 'treasury.closeDialog.balanceFormat', params: {} } };
}

/**
 * "Cerrar conciliación" (UC-TRE-013): the month's figures (the opening balance, the lines, the final balance they give, the book
 * balance and what is outstanding on each side) and "Saldo final según el banco", prefilled with the last line's running balance;
 * as it is typed, the two checks of the close in words: the opening plus the lines must give it (E5), and the book balance less the
 * outstanding book items plus the outstanding bank lines must give it too (E6). What stays outstanding is said: the pending lines
 * and book items are frozen as items in transit. Sends the version on screen as `If-Match`; a `412` reads the figures again and
 * asks to confirm them, keeping the typed balance. The holds (a voided match, a sale waiting for the certifier) are said with what
 * to do. Closes with the closed statement.
 */
@Component({
  selector: 'bba-close-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'treasury.closeDialog.title' | translate: { period: data.periodLabel } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (refreshed()) {
            <bba-banner tone="warning" data-testid="close-refreshed">{{ 'treasury.closeDialog.refreshed' | translate }}</bba-banner>
          }
          <dl class="figures" data-testid="close-figures">
            <div>
              <dt>{{ 'treasury.statement.opening' | translate }}</dt>
              <dd>{{ money(figures().opening) }}</dd>
            </div>
            <div>
              <dt>{{ 'treasury.closeDialog.plusLines' | translate: { count: statement().lineCount } }}</dt>
              <dd>{{ money(figures().linesTotal) }}</dd>
            </div>
            <div class="total">
              <dt>{{ 'treasury.statement.computed' | translate }}</dt>
              <dd data-testid="close-computed">{{ money(figures().computed) }}</dd>
            </div>
            <div>
              <dt>{{ 'treasury.statement.bookBalance' | translate }}</dt>
              <dd>{{ money(figures().bookBalance) }}</dd>
            </div>
            <div>
              <dt>{{ 'treasury.closeDialog.lessOutstandingBook' | translate }}</dt>
              <dd>{{ money(figures().outstandingBook) }}</dd>
            </div>
            <div>
              <dt>{{ 'treasury.closeDialog.plusOutstandingBank' | translate }}</dt>
              <dd>{{ money(figures().outstandingBank) }}</dd>
            </div>
            <div class="total">
              <dt>{{ 'treasury.closeDialog.adjustedBook' | translate }}</dt>
              <dd data-testid="close-adjusted">{{ money(figures().adjustedBook) }}</dd>
            </div>
          </dl>
          <bba-field
            data-testid="closing-balance"
            [label]="'treasury.closeDialog.balance' | translate"
            [control]="balance"
            inputMode="decimal"
            name="closingBalance"
            [hint]="'treasury.closeDialog.balanceHint' | translate"
            [autofocus]="true"
          />
          @if (figures().linesDifference !== null && figures().linesDifference !== 0) {
            <p class="check warn" data-testid="close-lines-difference">
              <mat-icon aria-hidden="true">warning</mat-icon>
              {{ 'treasury.closeDialog.linesDifference' | translate: { difference: plain(figures().linesDifference) } }}
            </p>
          } @else if (figures().linesDifference === 0) {
            <p class="check ok" data-testid="close-lines-ok">
              <mat-icon aria-hidden="true">check_circle</mat-icon>{{ 'treasury.closeDialog.linesOk' | translate }}
            </p>
          }
          @if (figures().bookDifference !== null && figures().bookDifference !== 0) {
            <p class="check warn" data-testid="close-book-difference">
              <mat-icon aria-hidden="true">warning</mat-icon>
              {{ 'treasury.closeDialog.bookDifference' | translate: { difference: plain(figures().bookDifference) } }}
            </p>
          } @else if (figures().bookDifference === 0) {
            <p class="check ok" data-testid="close-book-ok">
              <mat-icon aria-hidden="true">check_circle</mat-icon>{{ 'treasury.closeDialog.bookOk' | translate }}
            </p>
          }
          <p class="text-secondary text-caption note">
            {{ 'treasury.closeDialog.outstandingNote' | translate: { lines: statement().unmatchedCount } }}
          </p>
          <p class="text-secondary text-caption note">{{ 'treasury.closeDialog.lockNote' | translate }}</p>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="close-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'treasury.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="lock"
          data-testid="confirm-close"
          [label]="'treasury.closeDialog.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .figures {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      gap: var(--space-1) var(--space-4);
      margin: 0;
    }
    .figures div {
      display: contents;
    }
    .figures dt {
      color: var(--text-secondary);
    }
    .figures dd {
      margin: 0;
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .figures .total dt,
    .figures .total dd {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .check {
      display: flex;
      align-items: flex-start;
      gap: var(--space-2);
      margin: 0;
    }
    .check mat-icon {
      flex: none;
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    .check.ok mat-icon {
      color: var(--success);
    }
    .check.warn mat-icon {
      color: var(--warning);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CloseDialog {
  protected readonly data = inject<CloseDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CloseDialog, BankStatementResponse>>(MatDialogRef);
  private readonly api = inject(TreApi);

  protected readonly statement = signal(this.data.statement);
  protected readonly balance = new FormControl(this.initial(), { nonNullable: true, validators: [Validators.required, closingBalance] });
  protected readonly form = new FormGroup({ balance: this.balance });
  private readonly typed = toSignal(this.balance.valueChanges.pipe(startWith(this.balance.value)), { initialValue: this.balance.value });
  protected readonly figures = computed(() => closeFigures(this.statement(), parseSignedMoney(this.typed())));
  protected readonly saving = signal(false);
  protected readonly refreshed = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  private initial(): string {
    const proposed = proposedClosing(this.data.statement);
    return proposed === null ? '' : formatMoney(proposed);
  }

  protected money(cents: number | null): string {
    return cents === null ? '—' : `Q ${formatMoney(cents)}`;
  }

  protected plain(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.balance.markAsTouched();
    if (this.balance.invalid) return;
    const closing = parseSignedMoney(this.balance.value)!;
    const s = this.statement();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const closed = await firstValueFrom(
        this.api.closeBankStatement({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { closingBalance: closing })
      );
      this.dialogRef.close(closed);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E9: a match or an import moved the figures; they are read again and the user confirms them.
        try {
          this.statement.set(await firstValueFrom(this.api.getBankStatement({ path: { id: s.id } })));
          this.refreshed.set(true);
        } catch {
          this.failure.set(reconciliationError(failure));
        }
      } else if (failure.fieldErrors.length > 0) {
        this.balance.setErrors({ server: { key: 'treasury.closeDialog.balanceFormat', params: {} } });
      } else {
        this.failure.set(reconciliationError(failure));
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
