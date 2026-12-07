import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface StopDialogData {
  readonly customer: CustomerResponse;
}

const REASON_LENGTH = 500;

/**
 * "Inactivar o bloquear" (UC-CLI-008), as the supplier's: inactive allows no new sales; blocked is a concern, and the customer comes
 * back only through a new approval (BR-CLI-008). A reason is required; the confirm button says the verb of the choice. A refusal for
 * an open receivables balance (E5, with UC-SAL) shows it formatted. Closes with the customer.
 */
@Component({
  selector: 'bba-customer-stop-dialog',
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
    <h2 mat-dialog-title>{{ 'partners.customers.stop.title' | translate: { name: data.customer.legalName } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'partners.customers.stop.note' | translate }}</p>
          <bba-select [label]="'partners.deactivate.kind' | translate" [control]="form.controls.status" [options]="kinds" />
          <bba-field
            [label]="'partners.deactivate.reason' | translate"
            [control]="form.controls.reason"
            [multiline]="true"
            [maxLength]="reasonLength"
            name="reason"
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
        <bba-button variant="text" [label]="'partners.deactivate.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          tone="warn"
          icon="block"
          data-testid="confirm-stop"
          [label]="
            (form.controls.status.value === 'BLOQUEADO' ? 'partners.deactivate.confirmBLOQUEADO' : 'partners.deactivate.confirmINACTIVO')
              | translate
          "
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    p {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class StopDialog {
  protected readonly data = inject<StopDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<StopDialog, CustomerResponse>>(MatDialogRef);
  private readonly api = inject(CliApi);
  private readonly translate = inject(TranslateService);

  protected readonly reasonLength = REASON_LENGTH;
  protected readonly kinds: SelectOption[] = ['INACTIVO', 'BLOQUEADO'].map((value) => ({
    value,
    label: this.translate.instant(`partners.customers.stop.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    status: new FormControl<string | null>('INACTIVO', { validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.controls.reason.value.trim() === '') this.form.controls.reason.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.stopCustomer(
          { path: { id: this.data.customer.id }, header: { 'If-Match': `"${this.data.customer.version}"` } },
          { status: this.form.controls.status.value as 'INACTIVO' | 'BLOQUEADO', reason: this.form.controls.reason.value.trim() }
        )
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      // UC-CLI-008 E5: the balance that holds the customer comes in cents.
      const balance = failure.params['balance'];
      this.failure.set({
        key: errorKey(failure.code),
        params: typeof balance === 'number' ? { ...failure.params, balance: formatMoney(balance) } : failure.params
      });
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
