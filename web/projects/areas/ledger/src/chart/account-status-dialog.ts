import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { CoaApi } from '@bba/api/coa';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import type { Account } from './chart-tree';

/** What the card hands the dialog: the account and what to do with it. */
export interface AccountStatusDialogData {
  readonly account: Account;
  readonly action: 'deactivate' | 'reactivate';
}

/**
 * "Inactivar" and "Reactivar" (UC-COA-008, UC-COA-009; BR-COA-009): the reason an inactivation needs, or the confirmation of a
 * reactivation. A refusal names its holder, balance or parent through the API's own codes. It answers the saved account.
 */
@Component({
  selector: 'bba-account-status-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    TranslatePipe,
    ButtonComponent,
    FieldComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (deactivating ? 'ledger.status.deactivateTitle' : 'ledger.status.reactivateTitle') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p>
          {{
            (deactivating ? 'ledger.status.deactivateNote' : 'ledger.status.reactivateNote')
              | translate: { code: data.account.code, name: data.account.name }
          }}
        </p>
        @if (deactivating) {
          <div class="fields">
            <bba-field [label]="'ledger.status.reason' | translate" [control]="reason" [maxLength]="reasonLength" />
          </div>
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'ledger.status.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [label]="(deactivating ? 'ledger.status.deactivate' : 'ledger.status.reactivate') | translate"
          [loading]="saving()"
          data-testid="status-confirm"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .fields,
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class AccountStatusDialogComponent {
  protected readonly data = inject<AccountStatusDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<AccountStatusDialogComponent, Account>>(MatDialogRef);
  private readonly api = inject(CoaApi);
  private readonly translate = inject(TranslateService);

  protected readonly deactivating = this.data.action === 'deactivate';
  protected readonly reasonLength = 500;
  protected readonly reason = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(500)] });
  /**
   * The form's group: a `<form>` with no `formGroup` is not claimed by Angular, so the submit button would send the page's own form
   * (a full reload with the dialog's answer lost).
   */
  protected readonly form = new FormGroup({ reason: this.reason });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.reason.markAsTouched();
    if (this.deactivating && this.reason.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      // The version is the interceptor's: the one this app last saw for the account.
      const path = { id: this.data.account.id };
      const saved = await firstValueFrom(
        this.deactivating
          ? this.api.deactivateAccount({ path }, { reason: this.reason.value.trim() })
          : this.api.reactivateAccount({ path })
      );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        const item = failure.fieldErrors[0];
        this.reason.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
      } else if (failure.code === 'COA_INACTIVATION_HELD') {
        // The holder is named in words: a role's code, an item's, a bank account's, a supplier's...
        this.failure.set({
          key: errorKey(failure.code),
          params: { ...failure.params, holder: this.translate.instant(`ledger.status.holder.${String(failure.params['holder'])}`) }
        });
      } else if (failure.code === 'COA_ACCOUNT_HAS_BALANCE') {
        this.failure.set({
          key: errorKey(failure.code),
          params: {
            ...failure.params,
            balance: formatMoney(Number(failure.params['balance'])),
            side: this.translate.instant(`ledger.status.side.${String(failure.params['side'])}`)
          }
        });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
