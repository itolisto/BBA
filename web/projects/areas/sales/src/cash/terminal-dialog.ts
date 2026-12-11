import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CashTerminalResponse } from '@bba/api';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { TERMINAL_CODE_MAX, TERMINAL_NAME_MAX, terminalCodeValidator } from '../cash-rules';

export interface TerminalDialogData {
  /** The company's active branches, for a new terminal. */
  readonly branches: readonly SelectOption[];
  /** The branch to propose for a new one (the page's filter), when it is offered. */
  readonly branchId?: string | null;
  /** The terminal to rename; absent for a new one. */
  readonly terminal?: CashTerminalResponse;
}

/**
 * "Nueva caja" (UC-POS-013) and "Cambiar nombre" (UC-POS-014) of "Cajas", `cash.configure`: a new terminal's branch, code (1 to 20
 * of A-Z, 0-9 and dashes, unique at its branch, never changed) and name; a rename sends the name alone with the version read. A new
 * one keeps one `Idempotency-Key` for the dialog's life (a refusal stores nothing, so a new try takes a new key). Closes with the
 * terminal as saved.
 */
@Component({
  selector: 'bba-terminal-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (data.terminal ? 'sales.terminals.renameTitle' : 'sales.terminals.createTitle') | translate: { code: data.terminal?.code } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (!data.terminal) {
            <bba-select
              data-testid="terminal-branch"
              [label]="'sales.cash.branch' | translate"
              [control]="form.controls.branchId"
              [options]="data.branches"
            />
            <bba-field
              data-testid="terminal-code"
              [label]="'sales.terminals.code' | translate"
              [hint]="'sales.terminals.codeHint' | translate"
              [control]="form.controls.code"
              [maxLength]="codeMax"
              name="code"
            />
          }
          <bba-field
            data-testid="terminal-name"
            [label]="'sales.terminals.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameMax"
            name="name"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="terminal-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.cash.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-terminal"
          [label]="'sales.terminals.save' | translate"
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
export class TerminalDialog {
  protected readonly data = inject<TerminalDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<TerminalDialog, CashTerminalResponse>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly key = new IdempotencyKey();

  protected readonly codeMax = TERMINAL_CODE_MAX;
  protected readonly nameMax = TERMINAL_NAME_MAX;
  protected readonly form = new FormGroup({
    branchId: new FormControl<string | null>(
      this.data.terminal ? null : (this.data.branches.find((branch) => branch.value === this.data.branchId)?.value ?? null),
      this.data.terminal ? [] : [Validators.required]
    ),
    code: new FormControl('', {
      nonNullable: true,
      validators: this.data.terminal ? [] : [Validators.required, terminalCodeValidator]
    }),
    name: new FormControl(this.data.terminal?.name ?? '', { nonNullable: true, validators: [Validators.required] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const terminal = this.data.terminal;
      const saved = terminal
        ? await firstValueFrom(
            this.api.updateCashTerminal(
              { path: { id: terminal.id }, header: { 'If-Match': `"${terminal.version}"` } },
              { name: value.name.trim() }
            )
          )
        : await firstValueFrom(
            this.api.createCashTerminal(
              { header: { 'Idempotency-Key': this.key.current() } },
              { branchId: value.branchId!, code: value.code.trim().toUpperCase(), name: value.name.trim() }
            )
          );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: 'sales.cash.invalid', params: {} });
      } else if (failure.code === 'POS_TERMINAL_CODE_TAKEN') {
        this.form.controls.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.key.renew();
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
