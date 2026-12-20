import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AssociationLoanResponse, LoanQuotePatchRequest } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ButtonComponent, DateInputComponent, FieldComponent, MoneyInputComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, startWith } from 'rxjs';
import { type Failure, failureOf } from './dialog-failure';
import { DAY_BASES, INSTALMENT_METHODS, VEHICLE_NOTE_MAX, parseTerm } from './loan-rules';
import { PURPOSE_MAX, type QuoteValues, quotePatch, quoteValuesOf } from './request-rules';

export interface TermsDialogData {
  readonly loan: AssociationLoanResponse;
}

/** The rate policies a quote takes (a free rate is for simulating only, BR-ASO-012). */
const QUOTE_POLICIES = ['TARIFARIO', 'VEHICULO'] as const;

/**
 * "Cambiar condiciones" of a quote (UC-ASO-041): the merge patch of what changed, with the loan's version as `If-Match`. The member
 * and the product do not change here (a changed product is a new quote). The server recomputes the band and the rate at the new
 * amount and date and refuses what the simulation refuses; a `412` reloads the loan and asks the person to review. Closes with the
 * saved loan, or `conflict` after a `412`.
 */
@Component({
  selector: 'bba-terms-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.requests.terms.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="text-secondary">{{ 'association.requests.terms.note' | translate }}</p>
          <div class="row">
            <bba-money-input
              name="amount"
              data-testid="terms-amount"
              [label]="'association.requests.fields.amount' | translate"
              [control]="form.controls.amount"
            />
            <bba-date-input
              name="disbursedOn"
              data-testid="terms-disbursed"
              [label]="'association.requests.fields.disbursedOn' | translate"
              [control]="form.controls.disbursedOn"
            />
          </div>
          @if (single) {
            <div class="row">
              <bba-date-input
                name="maturity"
                data-testid="terms-maturity"
                [label]="'association.requests.fields.maturity' | translate"
                [control]="form.controls.maturity"
              />
              <bba-select
                data-testid="terms-daybase"
                [label]="'association.requests.fields.dayBase' | translate"
                [control]="form.controls.dayBase"
                [options]="dayBaseOptions"
              />
            </div>
          } @else {
            <div class="row">
              <bba-field
                name="term"
                inputMode="numeric"
                data-testid="terms-term"
                [label]="'association.requests.fields.term' | translate"
                [control]="form.controls.term"
                [maxLength]="3"
              />
              <bba-select
                data-testid="terms-method"
                [label]="'association.requests.fields.method' | translate"
                [control]="form.controls.method"
                [options]="methodOptions"
              />
            </div>
            @if (method() === 'PLAN_VARIABLE') {
              <bba-money-input
                name="fee"
                data-testid="terms-fee"
                [label]="'association.requests.fields.fee' | translate"
                [control]="form.controls.fee"
              />
            }
          }
          <bba-select
            data-testid="terms-policy"
            [label]="'association.requests.fields.policy' | translate"
            [control]="form.controls.policy"
            [options]="policyOptions"
          />
          @if (policy() === 'VEHICULO') {
            <bba-field
              name="vehicleNote"
              data-testid="terms-vehicle-note"
              [multiline]="true"
              [label]="'association.requests.fields.vehicleNote' | translate"
              [control]="form.controls.vehicleNote"
              [maxLength]="vehicleNoteMax"
            />
          }
          <bba-field
            name="purpose"
            data-testid="terms-purpose"
            [multiline]="true"
            [label]="'association.requests.fields.purpose' | translate"
            [control]="form.controls.purpose"
            [maxLength]="purposeMax"
          />
          @if (loan().customInstalments.length > 0) {
            <p class="text-secondary" data-testid="terms-overrides">{{ 'association.requests.terms.overrides' | translate }}</p>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="terms-error">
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
          data-testid="save-terms"
          [label]="'association.requests.terms.save' | translate"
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
export class TermsDialog {
  private readonly data = inject<TermsDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<TermsDialog, AssociationLoanResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);

  protected readonly vehicleNoteMax = VEHICLE_NOTE_MAX;
  protected readonly purposeMax = PURPOSE_MAX;
  protected readonly loan = signal(this.data.loan);
  protected readonly single = this.data.loan.termMonths == null;
  private readonly before: QuoteValues = quoteValuesOf(this.data.loan);

  protected readonly methodOptions: SelectOption[] = INSTALMENT_METHODS.map((value) => ({
    value,
    label: this.translate.instant(`association.simulator.method.${value}`) as string
  }));
  protected readonly dayBaseOptions: SelectOption[] = DAY_BASES.map((value) => ({
    value,
    label: this.translate.instant(`association.simulator.dayBase.${value}`) as string
  }));
  protected readonly policyOptions: SelectOption[] = QUOTE_POLICIES.map((value) => ({
    value,
    label: this.translate.instant(`association.simulator.policy.${value}`) as string
  }));

  protected readonly form = new FormGroup({
    amount: new FormControl<number | null>(this.before.amount, { validators: [Validators.required] }),
    disbursedOn: new FormControl(this.before.disbursedOn, { nonNullable: true, validators: [Validators.required] }),
    term: new FormControl(this.before.termMonths == null ? '' : String(this.before.termMonths), { nonNullable: true }),
    method: new FormControl<string | null>(this.before.method),
    fee: new FormControl<number | null>(this.before.fee),
    policy: new FormControl<string | null>(this.before.policy),
    vehicleNote: new FormControl(this.before.vehicleNote, { nonNullable: true }),
    maturity: new FormControl(this.before.maturity, { nonNullable: true }),
    dayBase: new FormControl<string | null>(this.before.dayBase == null ? null : String(this.before.dayBase)),
    purpose: new FormControl(this.before.purpose, {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(PURPOSE_MAX)]
    })
  });
  private readonly values = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map(() => this.form.getRawValue())
    ),
    {
      initialValue: this.form.getRawValue()
    }
  );
  protected readonly method = computed(() => this.values().method);
  protected readonly policy = computed(() => this.values().policy);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    const term = parseTerm(raw.term);
    if (!this.single && (term === undefined || term === null || term < 1)) this.form.controls.term.setErrors({ pattern: true });
    if (raw.purpose.trim() === '') this.form.controls.purpose.setErrors({ required: true });
    if (raw.amount === null || raw.amount <= 0) this.form.controls.amount.setErrors({ required: true });
    if (this.form.invalid || raw.amount === null) return;
    const after: QuoteValues = {
      amount: raw.amount,
      disbursedOn: raw.disbursedOn,
      termMonths: this.single ? null : (term ?? null),
      method: raw.method ?? this.before.method,
      fee: raw.fee,
      policy: raw.policy ?? this.before.policy,
      vehicleNote: raw.vehicleNote,
      maturity: raw.maturity,
      dayBase: raw.dayBase == null ? null : Number(raw.dayBase),
      purpose: raw.purpose
    };
    const patch = quotePatch(this.before, after, this.single);
    if (Object.keys(patch).length === 0) {
      this.dialogRef.close(this.loan());
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const current = this.loan();
      const saved = await firstValueFrom(
        this.api.updateAssociationLoanQuote(
          { path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } },
          patch as LoanQuotePatchRequest
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = failureOf(error, (field) => this.form.get(field === 'termMonths' ? 'term' : field));
      if (failure.code === 'VERSION_CONFLICT') {
        // UC-ASO-041 E3: the page reloads what is stored and the person reviews before saving again.
        this.dialogRef.close('conflict');
        return;
      }
      this.failure.set(failure);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
