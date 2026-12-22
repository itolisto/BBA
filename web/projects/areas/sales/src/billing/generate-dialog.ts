import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { GenerateResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, ReasonComponent, type SelectOption, SelectComponent, formatDate, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Half, billableMonths, billingPeriod, periodEnded, previousMonth } from '../billing-rules';

const MONTH_NAMES = 'sales.billing.month.';
const WHOLE = 'MES';

/**
 * "Generar pre-facturas" (UC-BIL-004, A4; BR-BIL-008, BR-BIL-013): the month and the period, "Mes" for the contracts billed monthly
 * or a quincena for those billed by quincena; the dialog names the period's dates and the invoice date (its last day, BR-BIL-003)
 * and refuses a period that has not ended. Every due contract is billed (`contractIds` null, never an empty list: the API refuses
 * one); picking some contracts is not offered. One `Idempotency-Key` per intention. Closes with the API's answer, a batch or none
 * (`200` with `batch` null when every contract was skipped, A3), the skipped contracts listed by the page.
 */
@Component({
  selector: 'bba-billing-generate-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ReasonComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.billing.generate.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'sales.billing.generate.intro' | translate }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="generate-month"
            [label]="'sales.billing.generate.month' | translate"
            [control]="form.controls.month"
            [options]="months"
          />
          <bba-select
            data-testid="generate-half"
            [label]="'sales.billing.generate.half' | translate"
            [hint]="'sales.billing.generate.halfHint' | translate"
            [control]="form.controls.half"
            [options]="halves"
          />
        </div>
        @if (period(); as p) {
          <p class="period" data-testid="generate-period">
            {{ 'sales.billing.generate.period' | translate: { from: date(p.start), to: date(p.end), invoice: date(p.invoiceDate) } }}
          </p>
          @if (!ended()) {
            <div data-testid="generate-not-ended"><bba-reason text="sales.billing.generate.notEnded" /></div>
          }
        }
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="generate-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.billing.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="add"
          data-testid="confirm-generate"
          [label]="'sales.billing.generate.confirm' | translate"
          [disabled]="!ended()"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .intro {
      margin: 0 0 var(--space-3);
    }
    .period {
      margin: var(--space-3) 0 0;
      font-weight: var(--font-weight-semibold);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class GenerateDialog {
  private readonly dialogRef = inject<MatDialogRef<GenerateDialog, GenerateResponse>>(MatDialogRef);
  private readonly api = inject(BilApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;
  private readonly today = todayInGuatemala();

  protected readonly months: SelectOption[] = billableMonths(this.today).map((month) => ({
    value: month,
    label: `${this.translate.instant(MONTH_NAMES + Number(month.slice(5)))} ${month.slice(0, 4)}`
  }));
  protected readonly halves: SelectOption[] = [WHOLE, 'Q1', 'Q2'].map((half) => ({
    value: half,
    label: this.translate.instant(`sales.billing.half.${half}`) as string
  }));
  protected readonly form = new FormGroup({
    month: new FormControl<string | null>(previousMonth(this.today), Validators.required),
    half: new FormControl<string | null>(WHOLE, Validators.required)
  });
  private readonly value = toSignal(this.form.valueChanges, { initialValue: this.form.getRawValue() });
  protected readonly period = computed(() => {
    const value = this.value();
    return value.month ? billingPeriod(value.month, this.half(value.half ?? WHOLE)) : null;
  });
  protected readonly ended = computed(() => {
    const period = this.period();
    return !!period && periodEnded(period.end, this.today);
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected date(iso: string): string {
    return formatDate(iso);
  }

  private half(value: string): Half {
    return value === 'Q1' || value === 'Q2' ? value : null;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ended()) return;
    const value = this.form.getRawValue();
    // `contractIds` null asks for every due contract; an empty list is refused (TOO_SHORT).
    const body = { month: value.month!, half: this.half(value.half ?? WHOLE), contractIds: null };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      // The client types the `201` alone; a `200` with `batch` null (nothing to bill, A3) has the same body.
      const answer = await firstValueFrom(this.api.generateBillingBatch({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(answer);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'BIL_HOURS_NOT_VALIDATED') {
        const from = String(failure.params['from'] ?? '');
        const to = String(failure.params['to'] ?? '');
        this.failure.set({
          key: 'sales.billing.generate.notValidated',
          params: { from: from ? formatDate(from) : '—', to: to ? formatDate(to) : '—' }
        });
      } else if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      if (failure.code !== 'IDEMPOTENCY_IN_PROGRESS') {
        this.key.renew();
        this.sentBody = null;
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
