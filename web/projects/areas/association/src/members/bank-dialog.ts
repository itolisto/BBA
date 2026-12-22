import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MemberResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { bankOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ACCOUNT_TYPES, type AccountType } from './member-rules';

export interface BankDialogData {
  readonly member: MemberResponse;
}

/** The server's shape of an account number (UC-ASO-007): 6 to 34 characters of digits, spaces and hyphens, none at either end. */
const ACCOUNT_NUMBER = /^[0-9][0-9 -]{4,32}[0-9]$/;

/**
 * "Datos bancarios" (UC-ASO-007): the bank, the kind of account and the number the association pays the associate to, all three or
 * none. Whoever may read the whole number sees the stored one to correct it; anyone else types it again. A change clears the
 * verification and another person must verify the details again (BR-ASO-004): the dialog says so. "Quitar datos" clears all three.
 * Closes with the saved member.
 */
@Component({
  selector: 'bba-bank-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.members.bank.dialogTitle' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary note">{{ 'association.members.bank.note' | translate }}</p>
          <bba-select
            data-testid="bank-code"
            [label]="'association.members.bank.bank' | translate"
            [control]="form.controls.bankCode"
            [options]="banks"
            [emptyLabel]="'association.members.bank.noBank' | translate"
          />
          <bba-select
            data-testid="account-type"
            [label]="'association.members.bank.accountType' | translate"
            [control]="form.controls.accountType"
            [options]="accountTypes"
            [emptyLabel]="'association.members.bank.noAccountType' | translate"
          />
          <bba-field
            name="accountNumber"
            inputMode="numeric"
            [label]="'association.members.bank.accountNumber' | translate"
            [hint]="'association.members.bank.numberHint' | translate"
            [control]="form.controls.accountNumber"
            [maxLength]="34"
          />
          @if (member.bank?.verified) {
            <bba-banner tone="warning" data-testid="clears-verification">{{
              'association.members.bank.clearsVerification' | translate
            }}</bba-banner>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        @if (member.bank) {
          <bba-button
            variant="text"
            tone="warn"
            data-testid="clear-bank"
            [label]="'association.members.bank.clear' | translate"
            [disabled]="saving()"
            (clicked)="clear()"
          />
        }
        <bba-button variant="text" [label]="'association.members.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-bank"
          [label]="'association.members.dialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class BankDialog {
  private readonly data = inject<BankDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<BankDialog, MemberResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly member = this.data.member;
  protected readonly banks: SelectOption[] = bankOptions();
  protected readonly accountTypes: SelectOption[] = ACCOUNT_TYPES.map((value) => ({
    value,
    label: this.translate.instant(`association.members.bank.type.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    bankCode: new FormControl<string | null>(null),
    accountType: new FormControl<string | null>(null),
    accountNumber: new FormControl('', { nonNullable: true, validators: [Validators.pattern(ACCOUNT_NUMBER)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    const bank = this.member.bank;
    if (bank) {
      this.form.setValue(
        { bankCode: bank.bankCode, accountType: bank.accountType, accountNumber: bank.accountNumber },
        { emitEvent: false }
      );
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const number = raw.accountNumber.trim();
    // All three or none (UC-ASO-007): a missing one asks for itself.
    if (!raw.bankCode) this.form.controls.bankCode.setErrors({ required: true });
    if (!raw.accountType) this.form.controls.accountType.setErrors({ required: true });
    if (number === '') this.form.controls.accountNumber.setErrors({ required: true });
    // A masked number (`****1234`) read by someone without the whole one is not a number to send back.
    else if (!ACCOUNT_NUMBER.test(number)) this.form.controls.accountNumber.setErrors({ pattern: true });
    if (this.form.invalid) return;
    await this.send({ bankCode: raw.bankCode, bankAccountType: raw.accountType as AccountType, bankAccountNumber: number });
  }

  protected async clear(): Promise<void> {
    if (this.saving()) return;
    await this.send({ bankCode: null, bankAccountType: null, bankAccountNumber: null });
  }

  private async send(body: {
    bankCode: string | null;
    bankAccountType: AccountType | null;
    bankAccountNumber: string | null;
  }): Promise<void> {
    if (this.saving()) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setAssociationMemberBank({ path: { id: this.member.id }, header: { 'If-Match': `"${this.member.version}"` } }, body)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set({ key: 'association.members.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(
            field.field === 'bankAccountType' ? 'accountType' : field.field === 'bankAccountNumber' ? 'accountNumber' : field.field
          );
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
