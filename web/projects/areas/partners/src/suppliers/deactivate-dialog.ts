import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { SupplierResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Translate, openWorkMessage } from './supplier-rules';

export interface DeactivateDialogData {
  readonly supplier: SupplierResponse;
}

const REASON_LENGTH = 500;

/**
 * "Inactivar o bloquear" (UC-SUP-008): inactive stops new purchases; blocked is a concern, and the supplier comes back only through
 * a new approval (BR-SUP-005). A reason is required. The confirm button says the verb of the choice. Closes with the supplier.
 */
@Component({
  selector: 'bba-deactivate-dialog',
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
    <h2 mat-dialog-title>{{ 'partners.deactivate.title' | translate: { name: data.supplier.legalName } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'partners.deactivate.note' | translate }}</p>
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
            <span>{{ failure }}</span>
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
          data-testid="confirm-deactivate"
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
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class DeactivateDialog {
  protected readonly data = inject<DeactivateDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<DeactivateDialog, SupplierResponse>>(MatDialogRef);
  private readonly api = inject(SupApi);
  private readonly translate = inject(TranslateService);

  protected readonly reasonLength = REASON_LENGTH;
  protected readonly kinds: SelectOption[] = ['INACTIVO', 'BLOQUEADO'].map((value) => ({
    value,
    label: this.translate.instant(`partners.deactivate.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    status: new FormControl<string | null>('INACTIVO', { validators: [Validators.required] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] })
  });
  protected readonly saving = signal(false);
  /** The refusal's text, translated when it arrives. */
  protected readonly failure = signal<string | null>(null);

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
        this.api.deactivateSupplier(
          { path: { id: this.data.supplier.id }, header: { 'If-Match': `"${this.data.supplier.version}"` } },
          { status: this.form.controls.status.value as 'INACTIVO' | 'BLOQUEADO', reason: this.form.controls.reason.value.trim() }
        )
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      const t: Translate = (key, params) => this.translate.instant(key, params) as string;
      if (failure.code === 'SUP_HAS_OPEN_ORDERS') {
        // UC-SUP-008 E6: each part of the sentence only when its count is above 0.
        const count = (name: string) => (typeof failure.params[name] === 'number' ? (failure.params[name] as number) : 0);
        this.failure.set(openWorkMessage(count('orders'), count('waitingInvoices'), t));
      } else {
        // UC-SUP-008 E5: the balance that holds the supplier comes in cents.
        const balance = failure.params['balance'];
        this.failure.set(
          t(errorKey(failure.code), typeof balance === 'number' ? { ...failure.params, balance: formatMoney(balance) } : failure.params)
        );
      }
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
