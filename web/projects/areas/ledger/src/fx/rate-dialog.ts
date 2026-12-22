import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { ExchangeRateResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type RadioOption,
  RadioGroupComponent,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BANGUAT_PAGE, NOTE_LENGTH, RATE_SOURCES, type RateSource, formatRate, rateOf } from './fx-rules';

function rateValid(control: FormControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  return rateOf(text) === null ? { server: { key: 'ledger.fx.rateInvalid', params: {} } } : null;
}

/**
 * "Registrar tipo de cambio" (UC-INT-010, BR-INT-003): the currency (US$, read only), the date (today in Guatemala by default, never
 * later), the rate in quetzales per US$1 (a point or a comma, up to 6 places), the source (Banguat's reference or another one) and
 * the note of the source, required for "Otra fuente". "Abrir fuente oficial" opens Banguat's page in a new tab. One
 * `Idempotency-Key` for the dialog's intention; closes with the stored rate. A date that already has a rate (`INT_RATE_EXISTS`)
 * names the stored one: a rate is recorded once and never changed.
 */
@Component({
  selector: 'bba-rate-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    RadioGroupComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'ledger.fx.record' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="currency" data-testid="rate-currency">
            <span class="text-overline">{{ 'ledger.fx.currency' | translate }}</span>
            {{ 'ledger.fx.usd' | translate }}
          </p>
          <bba-date-input data-testid="rate-date" [label]="'ledger.fx.date' | translate" [control]="form.controls.rateDate" [max]="today" />
          <bba-field
            data-testid="rate-value"
            inputMode="decimal"
            [label]="'ledger.fx.rate' | translate"
            [hint]="'ledger.fx.rateHint' | translate"
            [control]="form.controls.rate"
          />
          <bba-radio-group
            data-testid="rate-source"
            [label]="'ledger.fx.source' | translate"
            [control]="form.controls.source"
            [options]="sources"
          />
          <bba-field
            data-testid="rate-note"
            [label]="(manual() ? 'ledger.fx.noteRequired' : 'ledger.fx.note') | translate"
            [hint]="'ledger.fx.noteHint' | translate"
            [maxLength]="noteLength"
            [control]="form.controls.sourceNote"
          />
          <a class="link official" [href]="banguat" target="_blank" rel="noopener noreferrer" data-testid="rate-official">
            {{ 'ledger.fx.official' | translate }}
          </a>
          @if (failure(); as text) {
            <bba-banner tone="danger" data-testid="rate-failure">{{ text }}</bba-banner>
          }
        </div>
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'ledger.fx.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="rate-save"
          [label]="'ledger.fx.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .official {
      align-self: flex-start;
    }
    .currency {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      align-items: baseline;
      margin: 0;
    }
  `
})
export class RateDialog {
  private readonly ref = inject<MatDialogRef<RateDialog, ExchangeRateResponse | undefined>>(MatDialogRef);
  private readonly api = inject(IntApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly banguat = BANGUAT_PAGE;
  protected readonly noteLength = NOTE_LENGTH;
  protected readonly form = new FormGroup({
    rateDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    rate: new FormControl('', { nonNullable: true, validators: [Validators.required, rateValid] }),
    source: new FormControl<string | null>('BANGUAT', Validators.required),
    sourceNote: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(NOTE_LENGTH)] })
  });
  private readonly source = toSignal(this.form.controls.source.valueChanges, { initialValue: this.form.controls.source.value });
  protected readonly manual = computed(() => this.source() === 'MANUAL');
  protected readonly sources: RadioOption[] = RATE_SOURCES.map((value) => ({
    value,
    label: this.t(`sources.${value}`),
    hint: this.t(`sourceHint.${value}`)
  }));
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    // The errors this method or the API set last time go: a note no longer required (the source changed back) never blocks.
    for (const control of Object.values(this.form.controls)) control.updateValueAndValidity();
    const { rateDate, source } = this.form.getRawValue();
    const note = this.form.controls.sourceNote.value.trim();
    // BR-INT-003: another source is named; checked here with the API's own text so it costs no request.
    if (source === 'MANUAL' && note === '') this.form.controls.sourceNote.setErrors({ required: true });
    if (rateDate > this.today) {
      this.form.controls.rateDate.setErrors({ server: { key: fieldErrorKey('OUT_OF_RANGE'), params: {} } });
    }
    const rate = rateOf(this.form.controls.rate.value);
    if (this.form.invalid || rate === null || !source) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    try {
      const created = await firstValueFrom(
        this.api.createExchangeRate(
          { header: { 'Idempotency-Key': this.key.current() } },
          { currency: 'USD', rateDate, rate, source: source as RateSource, sourceNote: note === '' ? null : note }
        )
      );
      this.ref.close(created);
    } catch (error) {
      const refused = toApiError(error);
      if (refused.code === 'INT_RATE_EXISTS') {
        const params = refused.params;
        this.failure.set(
          this.translate.instant(errorKey(refused.code), {
            rateDate: formatDate(String(params['rateDate'])),
            rate: formatRate(String(params['rate'])),
            source: this.t(`sources.${String(params['source'])}`)
          }) as string
        );
      } else if (refused.code === 'VALIDATION_FAILED' && refused.fieldErrors.length > 0) {
        for (const item of refused.fieldErrors) {
          const control = this.form.get(item.field);
          if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set(this.translate.instant(fieldErrorKey(item.code), item.params) as string);
        }
      } else {
        this.failure.set(this.translate.instant(errorKey(refused.code), refused.params) as string);
      }
      // A refused request did nothing, so the next attempt is a new one; after a lost answer the same key is sent again.
      if (refused.status >= 400 && refused.status < 500) this.key.renew();
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  private t(key: string): string {
    return this.translate.instant(`ledger.fx.${key}`) as string;
  }
}
