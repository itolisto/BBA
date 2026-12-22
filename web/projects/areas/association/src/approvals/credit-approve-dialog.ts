import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  SpinnerComponent,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { bpsToPercent } from '../members/member-rules';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { PLACE_MAX } from '../loans/request-rules';

export interface CreditApproveDialogData {
  readonly loanId: string;
  /** The loan's version as the screen read it: sent as `If-Match`. */
  readonly version: number;
  readonly folio: string;
  readonly memberName: string;
  /** Cents. */
  readonly amount: number;
}

/**
 * "Aprobar crédito" (UC-ASO-045, BR-ASO-017): the approver confirms the loan's planned disbursement date (the server refuses a
 * date that is not the loan's, `ASO_TERMS_CHANGED`, or one that has passed, `ASO_DATE_PASSED`) and may give the pagaré's places
 * of issue and payment, both or neither, so the pagaré is issued with the approval. The date is prefilled from the loan so the
 * approver reads it before confirming; a date typed over it is the confirmation the server checks. The decider's right to
 * approve (the route's code, not the creator nor the analyst) is the server's: its refusal is shown here. Closes with the loan, or
 * `conflict` after a `412`.
 */
@Component({
  selector: 'bba-credit-approve-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.approvals.approve.title' | translate: { folio: data.folio } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (!loaded()) {
          <bba-spinner [label]="'association.approvals.approve.loading' | translate" />
        } @else {
          <div class="form-stack">
            <p class="text-secondary" data-testid="approve-summary">
              {{ 'association.approvals.approve.note' | translate: { member: data.memberName, amount: money(data.amount) } }}
            </p>
            <bba-key-value data-testid="approve-terms" [items]="terms()" />
            <bba-date-input
              name="disbursementDate"
              data-testid="approve-date"
              [label]="'association.approvals.approve.date' | translate"
              [hint]="'association.approvals.approve.dateHint' | translate"
              [control]="form.controls.disbursementDate"
            />
            <bba-field
              name="issuePlace"
              data-testid="approve-issue-place"
              [label]="'association.approvals.approve.issuePlace' | translate"
              [hint]="'association.approvals.approve.placesHint' | translate"
              [control]="form.controls.issuePlace"
              [maxLength]="placeMax"
            />
            <bba-field
              name="paymentPlace"
              data-testid="approve-payment-place"
              [label]="'association.approvals.approve.paymentPlace' | translate"
              [control]="form.controls.paymentPlace"
              [maxLength]="placeMax"
            />
          </div>
        }
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="approve-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-approve"
          [label]="'association.approvals.approve.save' | translate"
          [disabled]="!loaded()"
          [loading]="saving()"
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
export class CreditApproveDialog {
  protected readonly data = inject<CreditApproveDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CreditApproveDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly placeMax = PLACE_MAX;
  protected readonly form = new FormGroup({
    disbursementDate: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    issuePlace: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(PLACE_MAX)] }),
    paymentPlace: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(PLACE_MAX)] })
  });
  protected readonly loaded = signal(false);
  private readonly loan = signal<AssociationLoanResponse | null>(null);
  /** The terms the approver decides on (ASO-10): term, rate, instalment and who decides. */
  protected readonly terms = computed<KeyValueItem[]>(() => {
    const loan = this.loan();
    if (!loan) return [];
    const t = (key: string, params?: Record<string, unknown>) =>
      this.translate.instant(`association.approvals.approve.${key}`, params) as string;
    const first = loan.plan?.instalments?.[0];
    return [
      { label: t('term'), value: loan.termMonths != null ? t('termValue', { count: loan.termMonths }) : null },
      { label: t('rate'), value: `${bpsToPercent(loan.rateBps)} %` },
      { label: t('instalment'), value: first ? this.money(first.payment) : null },
      {
        label: t('route'),
        value:
          (loan.route ?? loan.approvalRoute)
            ? (this.translate.instant(`association.approvals.route.${loan.route ?? loan.approvalRoute}`) as string)
            : null
      }
    ];
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  constructor() {
    // The loan's planned date is what the approver confirms. A reader who cannot open the loan types it: the server compares.
    firstValueFrom(this.api.getAssociationLoan({ path: { id: this.data.loanId } }))
      .then((loan) => {
        this.loan.set(loan);
        this.form.controls.disbursementDate.setValue(loan.disbursedOn);
      })
      .catch(() => undefined)
      .finally(() => this.loaded.set(true));
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.loaded()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const issuePlace = raw.issuePlace.trim();
    const paymentPlace = raw.paymentPlace.trim();
    // Both places or neither (UC-ASO-045): one alone is refused before it is sent.
    if ((issuePlace === '') !== (paymentPlace === ''))
      (issuePlace === '' ? this.form.controls.issuePlace : this.form.controls.paymentPlace).setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.approveAssociationLoanCredit(
          { path: { id: this.data.loanId }, header: { 'If-Match': `"${this.data.version}"` } },
          { disbursementDate: raw.disbursementDate, ...(issuePlace !== '' ? { issuePlace, paymentPlace } : {}) }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field));
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
