import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse } from '@bba/api';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from './benefits-api';
import { CASH_BENEFITS, type BenefitAccount, type BenefitApplication, type CashBenefit } from './benefits-models';
import { BENEFIT_LIMITS, amountFits, applicationCycleStart, availableFor, benefitErrorParams } from './benefits-rules';

export interface ApplicationDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Solicitar aplicación" (UC-PRL-067, BR-PRL-050): a cash application of the aguinaldo, Bono 14 or severance against the cycle the
 * date falls in, capped at the cycle's available balance (the account of UC-PRL-060 at that date, less the other authorised
 * applications). A request reserves nothing: another person approves it (UC-PRL-069) and Treasury pays it (UC-PRL-071). Vacation has
 * no cash application. Severance may be asked for at any time, whatever the file's status (T-PRL D-2, the user's decision), and the
 * dialog says the three things that stand with it. Closes with the application as the API answered it.
 */
@Component({
  selector: 'bba-application-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.benefits.application.title' | translate: { code: file.employeeCode } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-select
            data-testid="application-benefit"
            [label]="'payroll.benefits.columns.benefit' | translate"
            [control]="form.controls.benefit"
            [options]="benefitOptions"
          />
          <bba-date-input
            data-testid="application-date"
            name="date"
            [label]="'payroll.benefits.columns.date' | translate"
            [control]="form.controls.date"
            [min]="file.hireDate"
            [max]="today"
          />
          @if (available() !== null) {
            <p class="text-secondary available" data-testid="application-available">
              {{ 'payroll.benefits.application.available' | translate: { amount: money(available()!) } }}
            </p>
          }
          <bba-money-input
            data-testid="application-amount"
            name="amount"
            [label]="'payroll.benefits.columns.amount' | translate"
            [control]="form.controls.amount"
          />
          <bba-field
            data-testid="application-reference"
            name="reference"
            [label]="'payroll.benefits.columns.reference' | translate"
            [hint]="'payroll.benefits.application.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="limits.reference.max"
          />
          @if (severance()) {
            <bba-banner tone="info" data-testid="severance-notes">
              <ul class="notes">
                <li>{{ 'payroll.benefits.application.severanceCap' | translate }}</li>
                <li>{{ 'payroll.benefits.application.severanceNet' | translate }}</li>
                <li>{{ 'payroll.benefits.application.severanceTax' | translate }}</li>
              </ul>
            </bba-banner>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="application-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-application"
          [label]="'payroll.benefits.application.confirm' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .available {
      margin: 0;
    }
    .notes {
      margin: 0;
      padding-inline-start: var(--space-4);
    }
  `
})
export class ApplicationDialog implements OnInit {
  private readonly data = inject<ApplicationDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ApplicationDialog, BenefitApplication>>(MatDialogRef);
  private readonly api = inject(BenefitApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private generation = 0;

  protected readonly file = this.data.file;
  protected readonly today = todayInGuatemala();
  protected readonly limits = BENEFIT_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The accounts at the chosen date; null while unread or when the read failed (the API decides then). */
  private readonly accounts = signal<readonly BenefitAccount[] | null>(null);
  protected readonly benefitOptions: SelectOption[] = CASH_BENEFITS.map((value) => ({
    value,
    label: this.translate.instant(`payroll.benefits.kind.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    benefit: new FormControl<string | null>('INDEMNIZACION', [Validators.required]),
    date: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    amount: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(BENEFIT_LIMITS.maxAmount)]),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(BENEFIT_LIMITS.reference.min),
        Validators.maxLength(BENEFIT_LIMITS.reference.max)
      ]
    })
  });

  private readonly benefit = toSignal(this.form.controls.benefit.valueChanges, { initialValue: this.form.controls.benefit.value });
  private readonly date = toSignal(this.form.controls.date.valueChanges, { initialValue: this.form.controls.date.value });
  protected readonly severance = computed(() => this.benefit() === 'INDEMNIZACION');
  /** What the cycle of the chosen benefit and date has available; null when the accounts are not known. */
  protected readonly available = computed<number | null>(() => {
    const accounts = this.accounts();
    const date = this.date();
    if (accounts === null || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return null;
    const benefit = this.benefit() as CashBenefit;
    return availableFor(accounts, benefit, applicationCycleStart(benefit, date, this.file.hireDate));
  });

  ngOnInit(): void {
    void this.refresh();
    this.form.controls.benefit.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refresh());
    this.form.controls.date.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.refresh());
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** The accounts at the date, to show the cap (UC-PRL-060); a date that is not one yet waits. */
  private async refresh(): Promise<void> {
    const date = this.form.controls.date.value;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || date > this.today) return;
    const generation = ++this.generation;
    try {
      const answer = await firstValueFrom(this.api.accounts(this.file.id, date));
      if (generation === this.generation) this.accounts.set(answer.accounts);
    } catch {
      if (generation === this.generation) this.accounts.set(null);
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    const available = this.available();
    if (available !== null && !amountFits(v.amount, available)) {
      this.failure.set({
        key: errorKey('PRL_BENEFIT_BALANCE_EXCEEDED'),
        params: { available: formatMoney(available), requested: formatMoney(v.amount ?? 0) }
      });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const application = await firstValueFrom(
        this.api.requestApplication(this.file.id, this.key.current(), {
          benefit: v.benefit as CashBenefit,
          amount: v.amount as number,
          date: v.date,
          reference: v.reference.trim()
        })
      );
      this.dialogRef.close(application);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: benefitErrorParams(failure) });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
