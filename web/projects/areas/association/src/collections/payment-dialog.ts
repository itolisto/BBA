import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse, AssociationPaymentResponse, AssociationRemainingPlanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import {
  PAYMENT_KINDS,
  PAYMENT_REASON_MAX,
  PAYMENT_REFERENCE_MAX,
  type PaymentKind,
  needsReason,
  nextInstalment
} from './collections-rules';

export interface PaymentDialogData {
  readonly loan: AssociationLoanResponse;
  /** The live plan, read by the page: the next instalment's amount is the form's planned amount. */
  readonly plan: AssociationRemainingPlanResponse | null;
}

/**
 * "Registrar pago" (UC-ASO-069, BR-ASO-022, BR-ASO-023): an instalment (up to its planned amount; below it, with a reason), a
 * recovery of arrears or an extra payment to capital, on a date and with the receipt's reference. The form shows the planned amount
 * and what the loan owes; the server applies the payment (interest first, oldest instalment first) and the dialog then shows the
 * split it made and the loan's standing after. One `Idempotency-Key` per intention, kept on a retry. Closes once the result was seen.
 */
@Component({
  selector: 'bba-payment-dialog',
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
    KeyValueComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.collections.payment.title' | translate: { number: data.loan.loanNumber ?? data.loan.folio } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (result(); as done) {
          <div class="form-stack" data-testid="payment-result">
            <bba-banner tone="success">{{ 'association.collections.payment.done' | translate: { number: done.number } }}</bba-banner>
            <bba-key-value [items]="resultItems(done)" />
          </div>
        } @else {
          <div class="form-stack">
            <bba-key-value data-testid="payment-owed" [items]="owedItems()" />
            <bba-select
              data-testid="payment-kind"
              [label]="'association.collections.payment.kind' | translate"
              [control]="form.controls.kind"
              [options]="kindOptions"
            />
            <div class="row">
              <bba-money-input
                name="amount"
                data-testid="payment-amount"
                [label]="'association.collections.payment.amount' | translate"
                [hint]="amountHint()"
                [control]="form.controls.amount"
              />
              <bba-date-input
                name="paidOn"
                data-testid="payment-date"
                [label]="'association.collections.payment.paidOn' | translate"
                [max]="today"
                [control]="form.controls.paidOn"
              />
            </div>
            <bba-field
              name="reference"
              data-testid="payment-reference"
              [label]="'association.collections.payment.reference' | translate"
              [hint]="'association.collections.payment.referenceHint' | translate"
              [control]="form.controls.reference"
              [maxLength]="referenceMax"
            />
            @if (reasonShown()) {
              <bba-field
                name="reason"
                data-testid="payment-reason"
                [label]="'association.collections.payment.reason' | translate"
                [hint]="'association.collections.payment.reasonHint' | translate"
                [control]="form.controls.reason"
                [multiline]="true"
                [maxLength]="reasonMax"
              />
            }
          </div>
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="payment-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        @if (result()) {
          <bba-button
            variant="filled"
            data-testid="payment-close"
            [label]="'association.collections.payment.close' | translate"
            (clicked)="close()"
          />
        } @else {
          <bba-button
            variant="text"
            [label]="'association.requests.dialog.cancel' | translate"
            [disabled]="saving()"
            (clicked)="cancel()"
          />
          <bba-button
            type="submit"
            variant="filled"
            icon="payments"
            data-testid="save-payment"
            [label]="'association.collections.payment.save' | translate"
            [loading]="saving()"
          />
        }
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-4);
    }
    .row > * {
      flex: 1 1 12rem;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class PaymentDialog {
  protected readonly data = inject<PaymentDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PaymentDialog, AssociationPaymentResponse | undefined>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  protected readonly today = todayInGuatemala();
  protected readonly referenceMax = PAYMENT_REFERENCE_MAX;
  protected readonly reasonMax = PAYMENT_REASON_MAX;
  protected readonly kindOptions: SelectOption[] = PAYMENT_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`association.collections.payment.kinds.${value}`) as string
  }));
  private readonly next = nextInstalment(this.data.plan);
  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('CUOTA', { validators: [Validators.required] }),
    amount: new FormControl<number | null>(this.next?.payment ?? null, { validators: [Validators.required, Validators.min(1)] }),
    paidOn: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PAYMENT_REFERENCE_MAX)] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(PAYMENT_REASON_MAX)] })
  });
  private readonly changes = toSignal(this.form.valueChanges.pipe(startWith(this.form.getRawValue())), {
    initialValue: this.form.getRawValue()
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  protected readonly result = signal<AssociationPaymentResponse | null>(null);
  /** Only an instalment below the planned amount is explained (UC-ASO-069): the field appears then. */
  protected readonly reasonShown = computed(() => {
    const value = this.changes();
    return needsReason(value.kind ?? null, value.amount ?? null, this.next?.payment ?? null);
  });
  protected readonly amountHint = computed(() => {
    const kind = this.changes().kind;
    const standing = this.data.loan.standing;
    if (kind === 'CUOTA' && this.next)
      return this.translate.instant('association.collections.payment.plannedHint', {
        amount: formatMoney(this.next.payment),
        date: formatDate(this.next.dueOn)
      }) as string;
    if (kind === 'RECUPERACION' && standing)
      return this.translate.instant('association.collections.payment.arrearsHint', { amount: formatMoney(standing.arrears) }) as string;
    if (kind === 'ABONO_CAPITAL' && standing)
      return this.translate.instant('association.collections.payment.capitalHint', { amount: formatMoney(standing.balance) }) as string;
    return null;
  });
  protected readonly owedItems = computed<KeyValueItem[]>(() => {
    const standing = this.data.loan.standing;
    const t = (key: string) => this.translate.instant(`association.collections.standing.${key}`) as string;
    return standing
      ? [
          { label: t('balance'), value: `Q ${formatMoney(standing.balance)}` },
          { label: t('interestDue'), value: `Q ${formatMoney(standing.interestDue)}` },
          { label: t('arrears'), value: `Q ${formatMoney(standing.arrears)}` }
        ]
      : [];
  });

  constructor() {
    // Once recorded, Escape and the backdrop answer the payment too, so the page reads the loan again however the dialog closes.
    this.dialogRef.keydownEvents().subscribe((event) => {
      if (event.key === 'Escape' && this.result()) this.close();
    });
    this.dialogRef.backdropClick().subscribe(() => {
      if (this.result()) this.close();
    });
  }

  protected resultItems(done: AssociationPaymentResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.collections.result.${key}`) as string;
    const s = done.standing;
    return [
      { label: t('amount'), value: `Q ${formatMoney(done.amount)}` },
      { label: t('interest'), value: `Q ${formatMoney(done.interest)}` },
      { label: t('capital'), value: `Q ${formatMoney(done.capital)}` },
      { label: t('balance'), value: `Q ${formatMoney(s.balanceBefore)} → Q ${formatMoney(s.balanceAfter)}` },
      { label: t('interestDue'), value: `Q ${formatMoney(s.interestDueBefore)} → Q ${formatMoney(s.interestDueAfter)}` },
      { label: t('arrears'), value: `Q ${formatMoney(s.arrearsBefore)} → Q ${formatMoney(s.arrearsAfter)}` },
      { label: t('status'), value: this.translate.instant(`association.requests.status.${done.loan.status}`) as string }
    ];
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected close(): void {
    this.dialogRef.close(this.result() ?? undefined);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (raw.reference.trim() === '') this.form.controls.reference.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const done = await firstValueFrom(
        this.api.createAssociationPayment(
          { path: { id: this.data.loan.id }, header: { 'Idempotency-Key': this.key.current() } },
          {
            kind: raw.kind as PaymentKind,
            amount: raw.amount!,
            paidOn: raw.paidOn,
            reference: raw.reference.trim(),
            ...(this.reasonShown() && raw.reason.trim() !== '' ? { reason: raw.reason.trim() } : {})
          }
        )
      );
      this.key.renew();
      this.result.set(done);
    } catch (error) {
      this.failure.set(failureOf(error, (field) => this.form.get(field)));
    } finally {
      this.saving.set(false);
      // With a payment recorded the dialog closes only through close().
      this.dialogRef.disableClose = this.result() !== null;
    }
  }
}
