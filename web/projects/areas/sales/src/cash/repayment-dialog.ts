import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { CashSessionResponse, CashShortageRepaymentResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatMoney
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REPAYMENT_REASON_LENGTH, repaymentBody } from '../repayment-rules';
import { myOpenSessions } from './cash-choices';

export interface RepaymentDialogData {
  /** The cashiers who owe now, never the recorder (`repayableCashiers`). */
  readonly cashiers: readonly { readonly id: string; readonly name: string; readonly balance: number }[];
  /** The cashier to propose (the row's "Registrar reintegro"). */
  readonly cashierId?: string | null;
}

/**
 * "Registrar reintegro" of "Faltantes de cajeros" (UC-POS-017, BR-POS-014; `cash.read` with `cash.operate`): the cashier who owes
 * (never the recorder), the recorder's own open session the cash is counted in (it is deposited with that session's cash), the
 * amount from Q0.01 up to what the cashier owes, an optional reason and the entry's dimensions. Without an open session of one's
 * own it says so and offers "Caja". One `Idempotency-Key` per body. Closes with the repayment as recorded.
 */
@Component({
  selector: 'bba-repayment-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.shortages.record.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-select
            data-testid="repayment-cashier"
            [label]="'sales.shortages.cashier' | translate"
            [control]="form.controls.cashierId"
            [options]="cashierOptions"
          />
          @if (owed() !== null) {
            <p class="owed" data-testid="repayment-owed">
              {{ 'sales.shortages.record.owed' | translate: { amount: money(owed()!) } }}
            </p>
          }
          @if (sessionsLoaded() && sessions().length === 0) {
            <bba-banner tone="warning" data-testid="repayment-no-session">
              {{ 'sales.shortages.record.noSession' | translate }}
            </bba-banner>
            <bba-button
              variant="text"
              icon="point_of_sale"
              [label]="'sales.shortages.record.goToDesk' | translate"
              (clicked)="goToDesk()"
            />
          } @else {
            <bba-select
              data-testid="repayment-session"
              [label]="'sales.shortages.record.session' | translate"
              [hint]="'sales.shortages.record.sessionHint' | translate"
              [control]="form.controls.sessionId"
              [options]="sessionOptions()"
            />
          }
          <bba-money-input
            data-testid="repayment-amount"
            [label]="'sales.shortages.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          <bba-field
            data-testid="repayment-reason"
            [label]="'sales.shortages.record.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="reasonLength"
            name="reason"
          />
          <fieldset class="dimensions">
            <legend class="text-caption">{{ 'sales.shortages.record.dimensions' | translate }}</legend>
            <bba-select
              data-testid="repayment-cost-center"
              [label]="'sales.sale.costCenter' | translate"
              [control]="form.controls.costCenterId"
              [options]="dimensions()['cost-centers']"
            />
            <bba-select
              data-testid="repayment-business-line"
              [label]="'sales.sale.businessLine' | translate"
              [control]="form.controls.businessLineId"
              [options]="dimensions()['business-lines']"
            />
            <bba-select
              data-testid="repayment-project"
              [label]="'sales.sale.project' | translate"
              [control]="form.controls.projectId"
              [options]="dimensions().projects"
            />
          </fieldset>
          <p class="text-secondary note">{{ 'sales.shortages.record.note' | translate }}</p>
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="repayment-failure">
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
          icon="payments"
          data-testid="confirm-repayment"
          [label]="'sales.shortages.record.confirm' | translate"
          [disabled]="sessions().length === 0"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .owed,
    .note {
      margin: 0;
    }
    .owed {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .dimensions {
      display: grid;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      border: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class RepaymentDialog implements OnInit {
  protected readonly data = inject<RepaymentDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<RepaymentDialog, CashShortageRepaymentResponse>>(MatDialogRef);
  private readonly api = inject(PosApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;

  protected readonly reasonLength = REPAYMENT_REASON_LENGTH;
  protected readonly cashierOptions: SelectOption[] = this.data.cashiers.map((cashier) => ({
    value: cashier.id,
    label: `${cashier.name} · Q ${formatMoney(cashier.balance)}`
  }));
  protected readonly sessions = signal<CashSessionResponse[]>([]);
  protected readonly sessionsLoaded = signal(false);
  protected readonly sessionOptions = signal<SelectOption[]>([]);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  protected readonly owed = signal<number | null>(null);
  protected readonly form = new FormGroup({
    cashierId: new FormControl<string | null>(
      this.data.cashiers.find((cashier) => cashier.id === this.data.cashierId)?.id ?? null,
      Validators.required
    ),
    sessionId: new FormControl<string | null>(null, Validators.required),
    amount: new FormControl<number | null>(null, [
      Validators.required,
      (control: AbstractControl<number | null>) => this.amountRange(control)
    ]),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(REPAYMENT_REASON_LENGTH)] }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null)
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  ngOnInit(): void {
    this.showOwed();
    this.form.controls.cashierId.valueChanges.subscribe(() => {
      this.showOwed();
      this.form.controls.amount.updateValueAndValidity();
    });
    void this.loadChoices();
  }

  private async loadChoices(): Promise<void> {
    try {
      const [sessions, dimensions] = await Promise.all([myOpenSessions(this.api), loadDimensionOptions(this.dim)]);
      this.sessions.set(sessions);
      this.sessionOptions.set(sessions.map((s) => ({ value: s.id, label: `${s.number} · ${s.branch.code} ${s.branch.name}` })));
      if (sessions.length === 1) this.form.controls.sessionId.setValue(sessions[0].id);
      this.dimensions.set(dimensions);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.sessionsLoaded.set(true);
    }
  }

  private showOwed(): void {
    const id = this.form.controls.cashierId.value;
    this.owed.set(this.data.cashiers.find((cashier) => cashier.id === id)?.balance ?? null);
  }

  /** UC-POS-017 E5: from 1 cent up to what the cashier owes as the page read it (the server checks it again under its lock). */
  private amountRange(control: AbstractControl<number | null>): ValidationErrors | null {
    const value = control.value;
    if (value === null) return null;
    if (value < 1) return { server: { key: 'sales.shortages.record.amountPositive', params: {} } };
    const owed = this.owed?.();
    return owed !== null && owed !== undefined && value > owed
      ? { server: { key: 'sales.shortages.record.aboveOwed', params: { owed: formatMoney(owed) } } }
      : null;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected goToDesk(): void {
    this.dialogRef.close();
    void this.router.navigate(['/ventas/caja']);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const value = this.form.getRawValue();
    const body = repaymentBody({
      cashierId: value.cashierId!,
      sessionId: value.sessionId!,
      amount: value.amount!,
      reason: value.reason,
      costCenterId: value.costCenterId,
      businessLineId: value.businessLineId,
      projectId: value.projectId
    });
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.api.recordCashShortageRepayment({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: 'sales.cash.invalid', params: {} });
      } else if (failure.code === 'POS_REPAYMENT_ABOVE_OWED') {
        const owed = Number(failure.params['owed'] ?? 0);
        this.owed.set(owed);
        this.failure.set({ key: errorKey(failure.code), params: { ...failure.params, owed: formatMoney(owed) } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.key.renew();
      this.sentBody = null;
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
