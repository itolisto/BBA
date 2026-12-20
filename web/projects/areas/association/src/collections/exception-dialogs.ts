import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationExceptionResponse, AssociationLoanResponse, AssociationRemainingPlanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent, formatDate, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type Failure, failureOf } from '../loans/dialog-failure';
import { EXCEPTION_DECISION_MAX, EXCEPTION_REASONS, EXCEPTION_REFERENCE_MAX, nextInstalment } from './collections-rules';

export interface ExceptionRequestData {
  readonly loan: Pick<AssociationLoanResponse, 'id' | 'loanNumber' | 'folio'>;
  readonly plan: AssociationRemainingPlanResponse | null;
}

/**
 * "Solicitar excepción" (UC-ASO-071, BR-ASO-028): for the loan's next due instalment, an amount below the planned one (0 is a
 * suspension), a listed reason and the member's written request (unique in the company). One `Idempotency-Key` per intention.
 * Closes with the exception asked.
 */
@Component({
  selector: 'bba-exception-request-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ 'association.collections.exception.title' | translate: { number: data.loan.loanNumber ?? data.loan.folio } }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary" data-testid="exception-next">{{ nextText }}</p>
          <bba-money-input
            name="amount"
            data-testid="exception-amount"
            [label]="'association.collections.exception.amount' | translate"
            [hint]="'association.collections.exception.amountHint' | translate"
            [control]="form.controls.amount"
          />
          <bba-select
            data-testid="exception-reason"
            [label]="'association.collections.exception.reason' | translate"
            [control]="form.controls.reason"
            [options]="reasonOptions"
          />
          <bba-field
            name="reference"
            data-testid="exception-reference"
            [label]="'association.collections.exception.reference' | translate"
            [hint]="'association.collections.exception.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="exception-error">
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
          icon="rule"
          data-testid="save-exception"
          [label]="'association.collections.exception.save' | translate"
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
export class ExceptionRequestDialog {
  protected readonly data = inject<ExceptionRequestData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ExceptionRequestDialog, AssociationExceptionResponse | undefined>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();
  protected readonly referenceMax = EXCEPTION_REFERENCE_MAX;
  protected readonly reasonOptions: SelectOption[] = EXCEPTION_REASONS.map((value) => ({
    value,
    label: this.translate.instant(`association.collections.exception.reasons.${value}`) as string
  }));
  protected readonly nextText = this.nextLabel();
  protected readonly form = new FormGroup({
    amount: new FormControl<number | null>(null, { validators: [Validators.required, Validators.min(0)] }),
    reason: new FormControl<string | null>(null, { validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(EXCEPTION_REFERENCE_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  private nextLabel(): string {
    const next = nextInstalment(this.data.plan);
    return next
      ? (this.translate.instant('association.collections.exception.next', {
          number: next.number,
          date: formatDate(next.dueOn),
          amount: formatMoney(next.payment)
        }) as string)
      : (this.translate.instant('association.collections.exception.noNext') as string);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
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
        this.api.createAssociationException(
          { path: { id: this.data.loan.id }, header: { 'Idempotency-Key': this.key.current() } },
          { amount: raw.amount!, reason: raw.reason as (typeof EXCEPTION_REASONS)[number], reference: raw.reference.trim() }
        )
      );
      this.key.renew();
      this.dialogRef.close(done);
    } catch (error) {
      this.failure.set(failureOf(error, (field) => this.form.get(field)));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}

export interface ExceptionDecideData {
  readonly exception: Pick<AssociationExceptionResponse, 'id' | 'number' | 'loanNumber' | 'version' | 'amount' | 'planned'>;
}

/**
 * "Decidir excepción" (UC-ASO-072, BR-ASO-028): authorise or reject with the minute or note that decides it. The route (the
 * Gerencia's or the Junta's) and the bar on the requester are the server's: its refusal is shown. Closes with the exception as
 * decided, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-exception-decide-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.collections.decide.title' | translate: { number: data.exception.number } }}</h2>
    <form [formGroup]="form" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">
            {{
              'association.collections.decide.note'
                | translate: { planned: money(data.exception.planned), amount: money(data.exception.amount) }
            }}
          </p>
          <bba-field
            name="reference"
            data-testid="decide-reference"
            [label]="'association.collections.decide.reference' | translate"
            [hint]="'association.collections.decide.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceMax"
            [autofocus]="true"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="decide-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.requests.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          variant="outlined"
          icon="block"
          data-testid="save-reject"
          [label]="'association.collections.decide.reject' | translate"
          [disabled]="saving()"
          (clicked)="decide('RECHAZAR')"
        />
        <bba-button
          variant="filled"
          icon="check"
          data-testid="save-authorise"
          [label]="'association.collections.decide.authorise' | translate"
          [disabled]="saving()"
          (clicked)="decide('AUTORIZAR')"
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
export class ExceptionDecideDialog {
  protected readonly data = inject<ExceptionDecideData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ExceptionDecideDialog, AssociationExceptionResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  protected readonly referenceMax = EXCEPTION_DECISION_MAX;
  protected readonly form = new FormGroup({
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(EXCEPTION_DECISION_MAX)] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async decide(decision: 'AUTORIZAR' | 'RECHAZAR'): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const reference = this.form.getRawValue().reference.trim();
    if (reference === '') this.form.controls.reference.setErrors({ required: true });
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const done = await firstValueFrom(
        this.api.decideAssociationException(
          { path: { id: this.data.exception.id }, header: { 'If-Match': `"${this.data.exception.version}"` } },
          { decision, reference }
        )
      );
      this.dialogRef.close(done);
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
