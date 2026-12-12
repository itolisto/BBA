import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PaymentSettingsResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { errorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, SpinnerComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { parsePrefixes, prefixesText } from '../payment-rules';

/**
 * "Ajustes de pago" (UC-PAY-038, UC-PAY-039, `payment_setting.update`): the account code prefixes an adjustment line of a supplier
 * payment may not use (BR-PAY-043), typed separated by commas. Saves with the version UC-PAY-038 gave (`"0"` when never saved); a
 * conflict reads the settings again, says it and keeps the dialog.
 */
@Component({
  selector: 'bba-payment-settings-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.paymentSettings.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (loading()) {
          <bba-spinner [label]="'purchasing.paymentSettings.loading' | translate" />
        } @else {
          <div class="form-stack">
            <bba-field
              data-testid="excluded-prefixes"
              [label]="'purchasing.paymentSettings.prefixes' | translate"
              [control]="prefixes"
              [hint]="'purchasing.paymentSettings.hint' | translate"
              name="excludedPrefixes"
            />
          </div>
        }
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="settings-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed | translate }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.paymentSettings.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-settings"
          [label]="'purchasing.paymentSettings.save' | translate"
          [loading]="saving()"
          [disabled]="loading()"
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
export class PaymentSettingsDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<PaymentSettingsDialog, PaymentSettingsResponse>>(MatDialogRef);
  private readonly api = inject(PayApi);
  private current: PaymentSettingsResponse | null = null;

  protected readonly prefixes = new FormControl('', { nonNullable: true });
  protected readonly form = new FormGroup({ prefixes: this.prefixes });
  protected readonly loading = signal(true);
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);

  async ngOnInit(): Promise<void> {
    try {
      this.current = await firstValueFrom(this.api.getPaymentSettings());
      this.prefixes.setValue(prefixesText(this.current.excludedPrefixes));
    } catch (error) {
      this.failure.set(errorKey(toApiError(error).code));
    } finally {
      this.loading.set(false);
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.current === null) return;
    const parsed = parsePrefixes(this.prefixes.value);
    if (parsed === null) {
      this.failure.set('purchasing.paymentSettings.invalid');
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.setPaymentSettings({ header: { 'If-Match': `"${this.current.version}"` } }, { excludedPrefixes: parsed })
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        try {
          this.current = await firstValueFrom(this.api.getPaymentSettings());
          this.prefixes.setValue(prefixesText(this.current.excludedPrefixes));
        } catch {
          // The next save answers again.
        }
        this.failure.set('purchasing.paymentSettings.conflict');
      } else if (failure.fieldErrors.length > 0) {
        this.failure.set('purchasing.paymentSettings.invalid');
      } else {
        this.failure.set(errorKey(failure.code));
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
