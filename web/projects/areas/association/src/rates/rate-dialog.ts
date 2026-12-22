import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { RateAgreementResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { RATE_BANDS, bpsToPercent, parsePercent } from '../members/member-rules';

const ACT_LENGTH = 80;
const REASON_LENGTH = 500;

/**
 * "Registrar acuerdo de tasa" (UC-ASO-012): the Board's agreement, with its act and its reason, for a band from a date that is not
 * past. The rate is typed as a percent and sent as basis points (no float). A rate equal to the one in force, a later agreement and a
 * repeated act each say so (BR-ASO-010). Closes with the recorded agreement.
 */
@Component({
  selector: 'bba-rate-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.rates.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary note">{{ 'association.rates.dialog.note' | translate }}</p>
          <bba-select
            data-testid="rate-band"
            [label]="'association.rates.fields.band' | translate"
            [control]="form.controls.band"
            [options]="bandOptions"
          />
          @if (current(); as current) {
            <p class="text-secondary current" data-testid="rate-current">
              {{
                current.rate === null
                  ? ('association.rates.dialog.currentNone' | translate)
                  : ('association.rates.dialog.current' | translate: current)
              }}
            </p>
          }
          <div class="row">
            <bba-field
              name="rate"
              inputMode="decimal"
              [label]="'association.rates.fields.rate' | translate"
              [hint]="'association.rates.dialog.rateHint' | translate"
              [control]="form.controls.rate"
            />
            <bba-date-input
              name="effectiveOn"
              [label]="'association.rates.fields.effectiveOn' | translate"
              [min]="today"
              [control]="form.controls.effectiveOn"
            />
          </div>
          <bba-field
            name="actReference"
            [label]="'association.rates.fields.actReference' | translate"
            [control]="form.controls.actReference"
            [maxLength]="actLength"
          />
          <bba-field
            name="reason"
            [multiline]="true"
            [label]="'association.rates.fields.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="reasonLength"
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
        <bba-button variant="text" [label]="'association.members.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-rate"
          [label]="'association.rates.dialog.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .current {
      margin: calc(-1 * var(--space-2)) 0 0;
    }
    .row {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class RateDialog {
  private readonly dialogRef = inject<MatDialogRef<RateDialog, RateAgreementResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly actLength = ACT_LENGTH;
  protected readonly reasonLength = REASON_LENGTH;
  protected readonly today = todayInGuatemala();
  protected readonly bandOptions: SelectOption[] = RATE_BANDS.map((value) => ({
    value,
    label: this.translate.instant(`association.rates.band.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    band: new FormControl<string | null>(null, { validators: [Validators.required] }),
    rate: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    effectiveOn: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    actReference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(ACT_LENGTH)] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REASON_LENGTH)] })
  });
  /** The rates in force today: the chosen band shows its current rate under the field (ASO-20). */
  private readonly inForce = toSignal(this.api.getAssociationRates({ query: { date: todayInGuatemala() } }), { initialValue: null });
  private readonly band = toSignal(this.form.controls.band.valueChanges, { initialValue: null });
  protected readonly current = computed(() => {
    const band = this.band();
    const found = band ? this.inForce()?.bands.find((item) => item.band === band) : null;
    if (!found) return null;
    return found.rateBps == null
      ? { rate: null, since: '' }
      : { rate: `${bpsToPercent(found.rateBps)} %`, since: found.effectiveOn ? formatDate(found.effectiveOn) : '' };
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const bps = parsePercent(raw.rate);
    // 1 to 10 000 basis points (UC-ASO-012): a rate of 0 or over 100 % is not an agreement.
    if (bps === null || bps === undefined || bps < 1 || bps > 10_000) this.form.controls.rate.setErrors({ pattern: true });
    if (raw.actReference.trim() === '') this.form.controls.actReference.setErrors({ required: true });
    if (raw.reason.trim() === '') this.form.controls.reason.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.createAssociationRate(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            band: raw.band!,
            rateBps: bps!,
            effectiveOn: raw.effectiveOn,
            actReference: raw.actReference.trim(),
            reason: raw.reason.trim()
          }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field === 'rateBps' ? 'rate' : field.field);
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
