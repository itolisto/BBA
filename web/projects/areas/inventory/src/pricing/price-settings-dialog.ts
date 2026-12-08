import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PriceSettingsResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type KeyValueItem, KeyValueComponent, formatInstant } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_ASSOCIATE_BP, formatPercent, parsePercent, percentText } from './pricing-rules';

/** A percentage with at most two decimals, from 0 to 50 (BR-SAL-024). */
function rateValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '') return null;
  const bp = parsePercent(text);
  if (bp === null) return { server: { key: 'inventory.pricing.settings.rateInvalid', params: {} } };
  return bp > MAX_ASSOCIATE_BP
    ? { server: { key: 'inventory.pricing.settings.rateRange', params: { max: percentText(MAX_ASSOCIATE_BP) } } }
    : null;
}

/**
 * "Configuración de precios" (UC-INV-027 read with `product.read`, UC-INV-028 change with `sale_price.update`): the associate rate,
 * typed as a percentage and sent as basis points (BR-SAL-024), with the version the page read as `If-Match` (`"0"` while the
 * company never set it), sent here as the singleton's. A conflict reads the settings again, says the rate now and keeps the dialog.
 * Without `sale_price.update` it only shows the settings. Closes with the settings as saved.
 */
@Component({
  selector: 'bba-price-settings-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'inventory.pricing.settings.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (canEdit) {
            <bba-field
              data-testid="associate-rate"
              [label]="'inventory.pricing.settings.rate' | translate"
              [hint]="'inventory.pricing.settings.rateHint' | translate: { max: maxRate }"
              [control]="rate"
              inputMode="decimal"
              [maxLength]="8"
              name="associateDiscount"
            />
          }
          <bba-key-value data-testid="price-settings" [items]="facts()" />
          <p class="text-secondary note">{{ 'inventory.pricing.settings.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="settings-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        @if (canEdit) {
          <bba-button variant="text" [label]="'inventory.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
          <bba-button
            type="submit"
            variant="filled"
            icon="check"
            data-testid="save-settings"
            [label]="'inventory.dialog.save' | translate"
            [loading]="saving()"
          />
        } @else {
          <bba-button variant="filled" [label]="'inventory.pricing.settings.close' | translate" (clicked)="cancel()" />
        }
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
export class PriceSettingsDialog {
  private readonly dialogRef = inject<MatDialogRef<PriceSettingsDialog, PriceSettingsResponse>>(MatDialogRef);
  private readonly api = inject(InvApi);
  private readonly translate = inject(TranslateService);
  protected readonly canEdit = inject(SessionStore).can('sale_price.update');
  /** The settings as last read: their version is the `If-Match`. */
  private readonly current = signal(inject<PriceSettingsResponse>(MAT_DIALOG_DATA));

  protected readonly maxRate = percentText(MAX_ASSOCIATE_BP);
  protected readonly rate = new FormControl(percentText(this.current().associateDiscountBp), {
    nonNullable: true,
    validators: [Validators.required, rateValidator]
  });
  /** The form's group, so its submit is Angular's (a bare form would submit natively and reload the page). */
  protected readonly form = new FormGroup({ rate: this.rate });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly facts = computed<KeyValueItem[]>(() => {
    const settings = this.current();
    return [
      ...(this.canEdit ? [] : [{ label: this.t('inventory.pricing.settings.rate'), value: formatPercent(settings.associateDiscountBp) }]),
      {
        label: this.t('inventory.pricing.settings.updatedAt'),
        value: settings.updatedAt ? formatInstant(settings.updatedAt) : this.t('inventory.pricing.settings.never')
      }
    ];
  });

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.canEdit) return;
    this.rate.markAsTouched();
    const bp = parsePercent(this.rate.value);
    if (this.rate.invalid || bp === null) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.updatePriceSettings({ header: { 'If-Match': `"${this.current().version}"` } }, { associateDiscountBp: bp })
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E2: another person changed it (or set it first): read it again and say the rate now; the user decides again.
        try {
          this.current.set(await firstValueFrom(this.api.getPriceSettings()));
        } catch {
          // The next save answers again.
        }
        this.failure.set({
          key: 'inventory.pricing.settings.conflict',
          params: { rate: formatPercent(this.current().associateDiscountBp) }
        });
      } else if (failure.fieldErrors.length > 0) {
        const field = failure.fieldErrors[0];
        this.rate.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        this.failure.set({ key: fieldErrorKey(field.code), params: field.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
