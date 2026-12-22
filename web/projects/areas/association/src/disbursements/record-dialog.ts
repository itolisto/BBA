import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AccountResponse, BankAccountResponse, DisbursementOrder, DisbursementResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { CoaApi } from '@bba/api/coa';
import { TreApi } from '@bba/api/tre';
import { IdempotencyKey } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CheckboxComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  type SelectOption,
  SelectComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { type DisbursementMethod, allowedMethods, methodRefusal, payeeState, referenceError } from './disbursement-rules';

export interface RecordDialogData {
  readonly order: DisbursementOrder;
}

/** What the dialog answers once the receipt was seen: the disbursement and whether the order is to be printed next. */
export interface RecordResult {
  readonly disbursement: DisbursementResponse;
  readonly print: boolean;
}

type Step = 'form' | 'review' | 'receipt';

/** The longest text of a reference the API keeps (BR-PAY-016: a transfer's 3 to 40 characters). */
const REFERENCE_MAX = 40;

/** The most pages of the chart read to find the receivable group (200 accounts each). */
const RECEIVABLE_PAGES = 10;

/**
 * "Registrar desembolso" (UC-ASO-053, BR-ASO-021): the order, then the method, the paying bank account and the reference; a review
 * that shows the document, the amount and the payee with "Confirmo el documento, el monto y el beneficiario" (V338 L28381), which
 * must be ticked; the record, and the receipt with the `DS-` number. A transfer is offered only while the member's bank details
 * are verified and still the order's (the reasons are shown for the ones not offered); the amount and the date sent are the
 * order's own, so the server's refusal of another is never this form's doing. One `Idempotency-Key` per intention, kept on every
 * retry. The server decides everything else (the recorder signed neither side, the destination bank, the open period) and its
 * refusal is shown. Closes with the disbursement once the receipt was seen.
 */
@Component({
  selector: 'bba-record-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    CheckboxComponent,
    FieldComponent,
    KeyValueComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ (step() === 'receipt' ? 'association.disbursements.record.receiptTitle' : 'association.disbursements.record.title') | translate }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="next()" novalidate>
      <mat-dialog-content>
        @switch (step()) {
          @case ('form') {
            <div class="form-stack">
              <bba-key-value data-testid="record-order" [items]="orderItems()" />
              @for (refusal of refusals(); track refusal.method) {
                <bba-banner tone="warning" [attr.data-testid]="'method-refused-' + refusal.method">{{
                  'association.disbursements.record.refused.' + refusal.reason
                    | translate: { method: ('association.requests.disbursement.methods.' + refusal.method | translate) }
                }}</bba-banner>
              }
              <bba-select
                data-testid="record-method"
                [label]="'association.disbursements.record.method' | translate"
                [control]="form.controls.method"
                [options]="methodOptions"
              />
              <bba-select
                data-testid="record-account"
                [label]="'association.disbursements.record.account' | translate"
                [control]="form.controls.bankAccountId"
                [options]="accountOptions()"
                [hint]="accountsFailed() ? ('association.disbursements.record.accountsFailed' | translate) : null"
              />
              <bba-select
                data-testid="record-receivable"
                [label]="'association.disbursements.record.receivable' | translate"
                [control]="form.controls.receivableAccountId"
                [options]="receivableOptions()"
                [emptyLabel]="'association.disbursements.record.receivableDefault' | translate"
                [hint]="
                  (receivablesFailed()
                    ? 'association.disbursements.record.receivableFailed'
                    : 'association.disbursements.record.receivableHint'
                  ) | translate
                "
              />
              <bba-field
                name="reference"
                data-testid="record-reference"
                [label]="'association.disbursements.record.reference' | translate"
                [hint]="
                  'association.disbursements.record.referenceHint.' + (form.controls.method.value === 'CHEQUE' ? 'CHEQUE' : 'TRANSFER')
                    | translate
                "
                [control]="form.controls.reference"
                [maxLength]="referenceMax"
              />
            </div>
          }
          @case ('review') {
            <div class="form-stack">
              <p class="text-secondary">{{ 'association.disbursements.record.reviewNote' | translate }}</p>
              <bba-key-value data-testid="record-review" [items]="reviewItems()" />
              <bba-checkbox
                data-testid="record-confirm"
                [label]="'association.disbursements.record.confirm' | translate"
                [checked]="confirmed()"
                (checkedChange)="confirmed.set($event)"
              />
            </div>
          }
          @default {
            @if (recorded(); as done) {
              <div class="form-stack" data-testid="record-receipt">
                <bba-banner tone="success">{{ 'association.disbursements.record.done' | translate }}</bba-banner>
                <bba-key-value [items]="receiptItems(done)" />
              </div>
            }
          }
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="record-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        @switch (step()) {
          @case ('form') {
            <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" (clicked)="cancel()" />
            <bba-button
              type="submit"
              variant="filled"
              data-testid="record-next"
              [label]="'association.disbursements.record.review' | translate"
            />
          }
          @case ('review') {
            <bba-button
              variant="text"
              [label]="'association.disbursements.record.back' | translate"
              [disabled]="saving()"
              (clicked)="step.set('form')"
            />
            <bba-button
              type="submit"
              variant="filled"
              icon="payments"
              data-testid="record-save"
              [label]="'association.disbursements.record.save' | translate"
              [disabled]="!confirmed()"
              [loading]="saving()"
            />
          }
          @default {
            <bba-button
              variant="outlined"
              icon="print"
              data-testid="record-print"
              [label]="'association.disbursements.record.print' | translate"
              (clicked)="print()"
            />
            <bba-button
              variant="filled"
              data-testid="record-close"
              [label]="'association.disbursements.record.close' | translate"
              (clicked)="close()"
            />
          }
        }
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
export class RecordDialog {
  private readonly data = inject<RecordDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<RecordDialog, RecordResult | undefined>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly bank = inject(TreApi);
  private readonly chart = inject(CoaApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly order = this.data.order;
  protected readonly referenceMax = REFERENCE_MAX;
  private readonly state = payeeState(this.order.payee);
  protected readonly methodOptions: SelectOption[] = allowedMethods(this.state).map((value) => ({
    value,
    label: this.translate.instant(`association.requests.disbursement.methods.${value}`) as string
  }));
  /** The transfers the order cannot use now, each with why (UC-ASO-053: verified details that are still the order's). */
  protected readonly refusals = computed(() =>
    (['ACH', 'ELECTRONICO'] as const).flatMap((method) => {
      const reason = methodRefusal(method, this.state);
      return reason ? [{ method, reason }] : [];
    })
  );
  protected readonly accounts = signal<BankAccountResponse[]>([]);
  protected readonly accountsFailed = signal(false);
  protected readonly accountOptions = computed<SelectOption[]>(() =>
    this.accounts().map((account) => ({ value: account.id, label: `${account.name} · ${account.bankName}` }))
  );
  /** The posting accounts of the receivable group (112) a disbursement may debit (UC-ASO-053, E3). */
  protected readonly receivables = signal<AccountResponse[]>([]);
  protected readonly receivablesFailed = signal(false);
  protected readonly receivableOptions = computed<SelectOption[]>(() =>
    this.receivables().map((account) => ({ value: account.id, label: `${account.code} · ${account.name}` }))
  );
  protected readonly form = new FormGroup({
    receivableAccountId: new FormControl<string | null>(null),
    method: new FormControl<string | null>(this.methodOptions[0]?.value ?? 'CHEQUE', { validators: [Validators.required] }),
    bankAccountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(REFERENCE_MAX)] })
  });
  protected readonly step = signal<Step>('form');
  protected readonly confirmed = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  protected readonly recorded = signal<DisbursementResponse | null>(null);
  protected readonly orderItems = computed<KeyValueItem[]>(() => {
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    return [
      { label: t('order'), value: this.order.orderNumber, mono: true },
      { label: t('member'), value: `${this.order.memberName} · ${this.order.memberNumber}` },
      { label: t('amount'), value: `Q ${formatMoney(this.order.amount)}` },
      { label: t('disbursedOn'), value: formatDate(this.order.disbursedOn) }
    ];
  });

  constructor() {
    firstValueFrom(this.bank.listBankAccounts({ query: { active: true, size: 200 } }))
      .then((page) => this.accounts.set(page.items.filter((account) => account.currency === 'GTQ')))
      .catch(() => this.accountsFailed.set(true));
    void this.loadReceivables();
    // Once recorded, Escape and the backdrop answer the record too, so the page reads again however the dialog closes.
    this.dialogRef.keydownEvents().subscribe((event) => {
      if (event.key === 'Escape' && this.recorded()) this.close();
    });
    this.dialogRef.backdropClick().subscribe(() => {
      if (this.recorded()) this.close();
    });
  }

  /** The chart's assets, page by page, kept to the receivable group's active posting accounts (the API has no filter by code). */
  private async loadReceivables(): Promise<void> {
    try {
      const found: AccountResponse[] = [];
      for (let page = 1; page <= RECEIVABLE_PAGES; page++) {
        const answer = await firstValueFrom(this.chart.listAccounts({ query: { family: ['ASSET'], page, size: 200, sort: 'code' } }));
        found.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      this.receivables.set(
        found.filter((account) => account.code.startsWith('112') && account.role === 'POSTING' && account.status === 'ACTIVE')
      );
    } catch {
      this.receivablesFailed.set(true);
    }
  }

  /** The review's facts, read from the form when the review opens (the form is not a signal, so this is a method). */
  protected reviewItems(): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    const raw = this.form.getRawValue();
    const account = this.accounts().find((item) => item.id === raw.bankAccountId);
    const receivable = this.receivables().find((item) => item.id === raw.receivableAccountId);
    const payee = this.order.payee;
    const items: KeyValueItem[] = [
      ...this.orderItems(),
      { label: t('loan'), value: this.order.loanNumber, mono: true },
      { label: t('method'), value: this.translate.instant(`association.requests.disbursement.methods.${raw.method}`) as string },
      { label: t('account'), value: account ? `${account.name} · ${account.bankName}` : null },
      ...(receivable ? [{ label: t('receivable'), value: `${receivable.code} · ${receivable.name}` }] : []),
      { label: t('reference'), value: raw.reference.trim(), mono: true }
    ];
    // The payee of a transfer: the bank and the account the money goes to (the number as the server gives it to this caller).
    if (raw.method !== 'CHEQUE' && payee)
      items.push({
        label: t('payee'),
        value: `${payee.bankName} · ${this.translate.instant(`association.members.bank.type.${payee.accountType}`) as string} · ${payee.accountNumber}`,
        mono: true
      });
    else items.push({ label: t('payee'), value: this.order.memberName });
    return items;
  }

  protected receiptItems(done: DisbursementResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.disbursements.fields.${key}`) as string;
    return [
      { label: t('number'), value: done.number, mono: true },
      { label: t('order'), value: done.orderNumber, mono: true },
      { label: t('amount'), value: `Q ${formatMoney(done.amount)}` },
      { label: t('disbursedOn'), value: formatDate(done.disbursedOn) },
      { label: t('reference'), value: done.reference, mono: true }
    ];
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected close(): void {
    this.dialogRef.close({ disbursement: this.recorded()!, print: false });
  }

  protected print(): void {
    this.dialogRef.close({ disbursement: this.recorded()!, print: true });
  }

  /** Submit moves the form to its review, and the review to the record. */
  protected async next(): Promise<void> {
    if (this.saving()) return;
    if (this.step() === 'form') return this.review();
    if (this.step() === 'review') return this.record();
  }

  private review(): void {
    this.form.markAllAsTouched();
    this.failure.set(null);
    const raw = this.form.getRawValue();
    const problem = raw.method ? referenceError(raw.method as DisbursementMethod, raw.reference) : null;
    if (problem) {
      this.form.controls.reference.setErrors(
        problem === 'REQUIRED'
          ? { required: true }
          : { server: { key: `association.disbursements.record.referenceError.${problem}`, params: {} } }
      );
    }
    if (this.form.invalid) return;
    this.confirmed.set(false);
    this.step.set('review');
  }

  private async record(): Promise<void> {
    if (this.saving() || !this.confirmed()) return;
    const raw = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const done = await firstValueFrom(
        this.api.createAssociationDisbursement(
          { header: { 'Idempotency-Key': this.key.current() } },
          {
            loanId: this.order.loanId,
            method: raw.method as DisbursementMethod,
            bankAccountId: raw.bankAccountId!,
            reference: raw.reference.trim(),
            // What the review showed and the treasurer confirmed: the order's own amount and planned date (UC-ASO-053).
            amount: this.order.amount,
            disbursedOn: this.order.disbursedOn,
            ...(raw.receivableAccountId ? { receivableAccountId: raw.receivableAccountId } : {})
          }
        )
      );
      this.key.renew();
      this.recorded.set(done);
      this.step.set('receipt');
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      this.failure.set(failure);
      // A refusal of the field the form owns sends the person back to correct it; any other stays on the review.
      if (this.form.invalid) this.step.set('form');
    } finally {
      this.saving.set(false);
      // With the disbursement recorded the dialog closes only through close() or print().
      this.dialogRef.disableClose = this.recorded() !== null;
    }
  }
}
