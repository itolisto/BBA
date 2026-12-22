import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { CoSignatureResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_UNIT_PRICE } from '../sale-rules';

/** What the supervisor authorises (UC-AUTH-015's purposes of a sale, BR-SAL-023). */
export interface CoSignRequest {
  readonly purpose: 'PRICE_OVERRIDE' | 'SALE_DISCOUNT' | 'CREDIT_NOTE';
  readonly subject: Record<string, unknown>;
  /** The operation in words, shown above the fields: "Línea 2 · Agua pura 600 ml: Q 45.00 (lista Q 50.00)". */
  readonly summary: string;
  /**
   * The counter's "Cambiar precio" (slice 12d): the dialog also asks the new price, which goes into the subject as `unitPrice` and
   * must differ from [listPrice].
   */
  readonly askPrice?: { readonly listPrice: number };
}

/** The proof the sale names, with who signed it; `unitPrice` is the price typed in the dialog when it asked one. */
export type CoSignResult = CoSignatureResponse & { readonly unitPrice?: number };

/** A field error of the subject that means the list price moved under the page (`subject.unitPrice` at the list price). */
export interface CoSignStale {
  readonly stale: true;
  readonly listPrice: number | null;
}

const REASON_MIN = 5;
const REASON_MAX = 200;

/**
 * "Autorización del supervisor" (UC-AUTH-015, c-66 a): the supervisor types their email, their password and a reason on the seller's
 * screen. The password goes to `auth` once and is cleared at once, whatever the answer; the fields never let the browser store it
 * (`autocomplete` off and `new-password`). Closes with the proof, or with [CoSignStale] when the server says the price is the list
 * price now (the page reloads it).
 */
@Component({
  selector: 'bba-cosign-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.cosign.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="sign()" novalidate autocomplete="off">
      <mat-dialog-content>
        <div class="form-stack">
          <p class="summary" data-testid="cosign-summary">{{ data.summary }}</p>
          <p class="text-secondary note">{{ 'sales.cosign.note' | translate }}</p>
          @if (data.askPrice) {
            <bba-money-input
              data-testid="cosign-price"
              [label]="'sales.cosign.price' | translate"
              [control]="price"
              [required]="true"
              [hint]="'sales.cosign.priceHint' | translate: { list: listText }"
            />
          }
          <bba-field
            data-testid="cosign-email"
            type="email"
            autocomplete="off"
            name="cosign-email"
            [label]="'sales.cosign.email' | translate"
            [control]="email"
          />
          <bba-field
            data-testid="cosign-password"
            type="password"
            autocomplete="new-password"
            name="cosign-password"
            [label]="'sales.cosign.password' | translate"
            [control]="password"
          />
          <bba-field
            data-testid="cosign-reason"
            name="cosign-reason"
            [maxLength]="reasonMax"
            [label]="'sales.cosign.reason' | translate"
            [hint]="'sales.cosign.reasonHint' | translate"
            [control]="reason"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="cosign-failure">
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
          icon="verified"
          data-testid="cosign-submit"
          [label]="'sales.cosign.submit' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .summary {
      margin: 0;
      font-weight: var(--font-weight-semibold);
    }
    .note {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class CoSignDialog {
  private readonly dialogRef = inject<MatDialogRef<CoSignDialog, CoSignResult | CoSignStale>>(MatDialogRef);
  private readonly api = inject(AuthApi);
  protected readonly data = inject<CoSignRequest>(MAT_DIALOG_DATA);
  protected readonly reasonMax = REASON_MAX;

  protected readonly email = new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.email] });
  protected readonly password = new FormControl('', { nonNullable: true, validators: [Validators.required] });
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.minLength(REASON_MIN), Validators.maxLength(REASON_MAX)]
  });
  /** The new price, asked only with [CoSignRequest.askPrice]: above 0 and other than the list price. */
  protected readonly price = new FormControl<number | null>(null, (control) => {
    const list = this.data.askPrice?.listPrice;
    if (list === undefined) return null;
    const value = control.value as number | null;
    if (value === null) return { required: true };
    if (value < 1 || value > MAX_UNIT_PRICE) return { server: { key: 'sales.cosign.priceInvalid', params: {} } };
    return value === list ? { server: { key: 'sales.cosign.priceIsList', params: {} } } : null;
  });
  protected readonly form = new FormGroup({ email: this.email, password: this.password, reason: this.reason, price: this.price });
  protected readonly listText = formatMoney(this.data.askPrice?.listPrice ?? 0);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async sign(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    const password = this.password.value;
    // The password leaves the page once: the field is empty before the answer comes.
    this.password.reset('');
    try {
      const proof = await firstValueFrom(
        this.api.createCoSignature({
          purpose: this.data.purpose,
          subject: this.data.askPrice ? { ...this.data.subject, unitPrice: this.price.value } : this.data.subject,
          reason: this.reason.value.trim(),
          email: this.email.value.trim(),
          password
        })
      );
      this.dialogRef.close(this.data.askPrice ? { ...proof, unitPrice: this.price.value ?? undefined } : proof);
    } catch (error) {
      const failed = toApiError(error);
      const listPriceError = failed.fieldErrors.find((item) => item.field === 'subject.unitPrice' && item.code === 'NOT_ALLOWED_VALUE');
      if (listPriceError && this.data.askPrice) {
        this.price.setErrors({ server: { key: 'sales.cosign.priceIsList', params: {} } });
        this.saving.set(false);
        this.dialogRef.disableClose = false;
        return;
      }
      if (listPriceError) {
        const listPrice = (listPriceError.params as Record<string, unknown>)['listPrice'];
        this.dialogRef.close({ stale: true, listPrice: typeof listPrice === 'number' ? listPrice : null });
        return;
      }
      if (failed.code === 'AUTH_COSIGN_LOCKED') {
        const seconds = Number((failed.params as Record<string, unknown>)['retryAfterSeconds'] ?? 0);
        const scope = (failed.params as Record<string, unknown>)['scope'] === 'PAIR' ? 'PAIR' : 'REQUESTER';
        this.failure.set({ key: `sales.cosign.locked.${scope}`, params: { minutes: Math.max(1, Math.ceil(seconds / 60)) } });
      } else if (failed.fieldErrors.length > 0) {
        const reasonError = failed.fieldErrors.find((item) => item.field === 'reason');
        if (reasonError) this.reason.setErrors({ server: { key: fieldErrorKey(reasonError.code), params: reasonError.params } });
        this.failure.set({ key: reasonError ? 'sales.cosign.invalid' : 'sales.cosign.subjectInvalid', params: {} });
      } else {
        this.failure.set({ key: errorKey(failed.code), params: failed.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
