import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { InstructionResponse, SavingResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, DateInputComponent, FieldComponent, MoneyInputComponent, formatMoney, monthName } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map, merge, startWith } from 'rxjs';
import { formatMonth } from '../members/member-rules';
import { MemberPicker } from './member-picker';
import { type Difference, differencesOf, expectedDifferences, instructionInForce, monthDates, proposeSaving } from './savings-rules';

export interface PayrollDialogData {
  /** `YYYY-MM`: the month the record is for; its days bound the date. */
  readonly month: string;
  /** Today, ISO: the record's date is not in the future (BR-ASO-007). */
  readonly today: string;
  /** The member named by `?socio=` (the member's card), or null to choose. */
  readonly memberId: string | null;
}

/**
 * "Registrar ahorro del mes" (UC-ASO-020): what HR confirms was deducted from a member's pay for the month and what the employer
 * contributed. The amounts are proposed from the member's instruction in force for the month (UC-ASO-009, UC-ASO-010); one that
 * differs from what is expected marks the record and asks for the reason before saving, and the server has the last word (it names
 * the differences it found, and refuses an employer amount over 300 bps of the salary). Closes with the recorded record.
 */
@Component({
  selector: 'bba-payroll-dialog',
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
    MemberPicker,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'association.savings.payroll.title' | translate: { month: monthTitle } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-member-picker
            data-testid="payroll-member"
            [label]="'association.savings.fields.member' | translate"
            [control]="form.controls.memberId"
            [preselected]="data.memberId"
          />
          @if (proposalNote(); as note) {
            <bba-banner tone="info" data-testid="payroll-proposal">{{ note.key | translate: note.params }}</bba-banner>
          }
          <div class="row">
            <bba-date-input
              name="date"
              [label]="'association.savings.fields.date' | translate"
              [min]="dates?.min ?? null"
              [max]="dates?.max ?? null"
              [control]="form.controls.date"
            />
            <bba-field
              name="reference"
              [label]="'association.savings.fields.reference' | translate"
              [hint]="'association.savings.payroll.referenceHint' | translate"
              [control]="form.controls.reference"
              [maxLength]="60"
            />
          </div>
          <bba-money-input name="salary" [label]="'association.savings.fields.salary' | translate" [control]="form.controls.salary" />
          <div class="row">
            <bba-money-input
              name="ordinary"
              [label]="'association.savings.fields.ordinary' | translate"
              [control]="form.controls.ordinary"
            />
            <bba-money-input
              name="extraordinary"
              [label]="'association.savings.fields.extraordinary' | translate"
              [control]="form.controls.extraordinary"
            />
          </div>
          <bba-money-input
            name="employer"
            [label]="'association.savings.fields.employer' | translate"
            [hint]="'association.savings.payroll.employerHint' | translate"
            [control]="form.controls.employer"
          />
          @if (differences().length > 0) {
            <bba-banner tone="warning" data-testid="payroll-differences">
              {{ 'association.savings.payroll.differs' | translate }}
              <ul class="differences">
                @for (difference of differences(); track difference) {
                  <li [attr.data-difference]="difference">{{ 'association.savings.difference.' + difference | translate }}</li>
                }
              </ul>
            </bba-banner>
            <bba-field
              name="reason"
              [multiline]="true"
              [label]="'association.savings.fields.reason' | translate"
              [hint]="'association.savings.payroll.reasonHint' | translate"
              [control]="form.controls.reason"
              [maxLength]="300"
            />
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="payroll-error">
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
          data-testid="save-payroll"
          [label]="'association.savings.payroll.save' | translate"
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
    .differences {
      margin: var(--space-1) 0 0;
      padding-left: var(--space-5);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class PayrollDialog {
  protected readonly data = inject<PayrollDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PayrollDialog, SavingResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly key = new IdempotencyKey();

  private readonly translate = inject(TranslateService);
  protected readonly monthText = formatMonth(this.data.month);
  /** The month in the title as "diciembre 2026"; the sentences and tables below keep `12/2026` (PAY-20). */
  protected readonly monthTitle = monthName(this.translate, this.data.month);
  protected readonly dates = monthDates(this.data.month, this.data.today);

  protected readonly form = new FormGroup({
    memberId: new FormControl<string | null>(this.data.memberId, { validators: [Validators.required] }),
    date: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(60)] }),
    salary: new FormControl<number | null>(null),
    ordinary: new FormControl<number | null>(null),
    extraordinary: new FormControl<number | null>(null),
    employer: new FormControl<number | null>(null),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(300)] })
  });

  /** The member's instruction in force for the month (null: not read yet; undefined: none). */
  private readonly instruction = signal<InstructionResponse | undefined | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** What the server found different, kept until an amount changes. */
  private readonly serverDifferences = signal<Difference[]>([]);

  private readonly amounts = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map(() => this.form.getRawValue())
    ),
    { initialValue: this.form.getRawValue() }
  );

  protected readonly differences = computed<Difference[]>(() => {
    const local = expectedDifferences(this.instruction() ?? undefined, this.amounts());
    return local.length > 0 ? local : this.serverDifferences();
  });

  /** What the proposal came from, in words: the instruction's month and state, or that none is enabled. */
  protected readonly proposalNote = computed<{ key: string; params: Record<string, unknown> } | null>(() => {
    const instruction = this.instruction();
    if (instruction === null) return null;
    if (!instruction) return { key: 'association.savings.payroll.noInstruction', params: {} };
    if (instruction.state !== 'HABILITADA') {
      return { key: 'association.savings.payroll.notEnabled', params: { month: formatMonth(instruction.effectiveMonth) } };
    }
    return {
      key: 'association.savings.payroll.proposed',
      params: { month: formatMonth(instruction.effectiveMonth), salary: formatMoney(instruction.baseSalary) }
    };
  });

  constructor() {
    if (this.dates) this.form.controls.date.setValue(this.dates.max);
    // A member chosen (or named by the page): its instruction in force for the month proposes the amounts.
    this.form.controls.memberId.valueChanges.pipe(startWith(this.form.controls.memberId.value)).subscribe((id) => {
      if (id) void this.propose(id);
      else this.instruction.set(null);
    });
    // With no enabled instruction the ordinary and employer amounts follow the typed salary until the person edits them.
    this.form.controls.salary.valueChanges.subscribe((salary) => {
      if (this.instruction()?.state === 'HABILITADA') return;
      const proposal = proposeSaving(this.instruction() ?? undefined, salary);
      if (!this.form.controls.ordinary.dirty) this.form.controls.ordinary.setValue(proposal.ordinary);
      if (!this.form.controls.extraordinary.dirty) this.form.controls.extraordinary.setValue(proposal.extraordinary);
      if (!this.form.controls.employer.dirty) this.form.controls.employer.setValue(proposal.employer);
    });
    merge(
      this.form.controls.salary.valueChanges,
      this.form.controls.ordinary.valueChanges,
      this.form.controls.extraordinary.valueChanges,
      this.form.controls.employer.valueChanges
    ).subscribe(() => this.serverDifferences.set([]));
  }

  private async propose(memberId: string): Promise<void> {
    try {
      const history = (await firstValueFrom(this.api.listAssociationInstructions({ path: { id: memberId } }))).items;
      if (this.form.controls.memberId.value !== memberId) return;
      const instruction = instructionInForce(history, this.data.month);
      this.instruction.set(instruction);
      const proposal = proposeSaving(instruction, this.form.controls.salary.value);
      this.form.patchValue({
        salary: proposal.salary,
        ordinary: proposal.ordinary,
        extraordinary: proposal.extraordinary,
        employer: proposal.employer
      });
      for (const control of [this.form.controls.ordinary, this.form.controls.extraordinary, this.form.controls.employer])
        control.markAsPristine();
      this.serverDifferences.set([]);
    } catch (error) {
      this.instruction.set(undefined);
      this.failure.set({ key: errorKey(toApiError(error).code), params: {} });
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    if (!raw.salary) this.form.controls.salary.setErrors({ required: true });
    // The server takes the record's month from the date: a day outside the dialog's month would put it in another one.
    if (this.dates && raw.date !== '' && (raw.date < this.dates.min || raw.date > this.dates.max)) {
      this.form.controls.date.setErrors({
        server: { key: 'association.savings.errors.dateOutsideMonth', params: { month: this.monthText } }
      });
    }
    if (this.differences().length > 0 && raw.reason.trim() === '') this.form.controls.reason.setErrors({ required: true });
    if (this.form.invalid) return;
    const reason = raw.reason.trim();
    const body = {
      date: raw.date,
      reference: raw.reference.trim(),
      salary: raw.salary!,
      ordinary: raw.ordinary ?? 0,
      extraordinary: raw.extraordinary ?? 0,
      employer: raw.employer ?? 0,
      ...(reason !== '' && this.differences().length > 0 ? { reason } : {})
    };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.createAssociationPayrollSaving({ path: { id: raw.memberId! }, header: { 'Idempotency-Key': this.key.current() } }, body)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      this.fail(toApiError(error));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private fail(failure: ReturnType<typeof toApiError>): void {
    switch (failure.code) {
      case 'ASO_SAVING_DIFFERENCE_REASON': {
        const found = differencesOf(failure.params);
        this.serverDifferences.set(found.length > 0 ? found : this.differences());
        this.form.controls.reason.setErrors({ required: true });
        this.form.controls.reason.markAsTouched();
        this.failure.set({ key: 'association.savings.errors.differenceReason', params: {} });
        break;
      }
      case 'ASO_EMPLOYER_OVER_LIMIT':
        this.failure.set({
          key: 'association.savings.errors.employerOver',
          params: { max: formatMoney(Number(failure.params['max'] ?? 0)) }
        });
        break;
      case 'ASO_PAYROLL_SAVING_DUPLICATE':
        this.failure.set({
          key: 'association.savings.errors.duplicate',
          params: { month: formatMonth(String(failure.params['month'] ?? this.data.month)) }
        });
        break;
      case 'ASO_MEMBER_DATES_INVALID':
        this.failure.set({
          key:
            failure.params['rule'] === 'SAVING_BEFORE_AFFILIATION'
              ? 'association.savings.errors.beforeAffiliation'
              : errorKey(failure.code),
          params: {}
        });
        break;
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
            control?.markAsTouched();
          }
          const first = failure.fieldErrors[0];
          this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
        } else {
          this.failure.set({ key: errorKey(failure.code), params: failure.params });
        }
    }
  }
}
