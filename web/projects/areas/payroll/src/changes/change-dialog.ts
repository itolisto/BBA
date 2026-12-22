import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse, PayChangeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SwitchComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, merge, startWith } from 'rxjs';
import {
  CHANGE_KINDS,
  CHANGE_LIMITS,
  type ChangeKind,
  fieldsOf,
  instalmentValid,
  isEffectiveDay,
  loanBounds,
  nextEffectiveDate,
  previousEffectiveDate,
  proposalBody
} from './changes-rules';
import { missingParameterParams } from '../payroll-rules';

export interface ChangeDialogData {
  readonly file: LabourFileResponse;
  /** The kind the dialog opens on: `SUELDO` from "Cambiar sueldo". */
  readonly kind?: ChangeKind;
  /** A draft to complete or a returned change to correct (UC-PRL-121): the dialog sends `PUT` instead of proposing. */
  readonly change?: PayChangeResponse;
}

/** A validator whose error the fields show as it is: `{ server: { key } }` is the shape `bba-field` reads (the key is translated). */
function failing(key: string): ValidationErrors {
  return { server: { key, params: {} } };
}

/**
 * "Proponer cambio" (UC-PRL-051): a salary, a standing concept, the incentive's opt-in, a loan or an association fee, from the 1st or the
 * 16th of a month, with its support. Another person approves it (UC-PRL-053); until then the value paid does not change. Only the fields the
 * kind takes are asked and sent (BR-PRL-043, BR-PRL-045, BR-PRL-046). The `Idempotency-Key` is one per intention, kept on a retry. Closes
 * with the change as the API answered, whose `effectiveFrom` may be a later date than the one asked (A2). "Guardar borrador" keeps it
 * without sending (BR-PRL-078); given a draft or a returned change, the dialog completes or corrects it and sends it again
 * (UC-PRL-121, the kind fixed, a returned change never saved as a draft).
 */
@Component({
  selector: 'bba-change-dialog',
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
    ReasonComponent,
    SelectComponent,
    SwitchComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (editing ? 'payroll.changes.dialog.editTitle' : 'payroll.changes.dialog.title') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save(false)" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.changes.dialog.intro' | translate }}</p>
        @if (change && change.status === 'DEVUELTA' && change.rejectReason) {
          <bba-banner tone="warning" data-testid="returned-note">{{
            'payroll.requests.returnedNote' | translate: { note: change.rejectReason }
          }}</bba-banner>
        }
        <div class="form-stack">
          <bba-select
            data-testid="change-kind"
            [label]="'payroll.changes.dialog.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          @if (fields().principal) {
            <bba-money-input
              data-testid="change-principal"
              name="principal"
              [label]="'payroll.changes.dialog.principal' | translate"
              [control]="form.controls.principal"
            />
          }
          @if (fields().amount) {
            <bba-money-input
              data-testid="change-amount"
              name="amount"
              [label]="'payroll.changes.dialog.amount.' + kind() | translate"
              [hint]="amountHint()"
              [control]="form.controls.amount"
            />
          }
          @if (bounds(); as bounds) {
            <p class="text-secondary" data-testid="loan-bounds">
              {{ 'payroll.changes.dialog.loanBounds' | translate: { minimum: money(bounds.minimum), maximum: money(bounds.maximum) } }}
            </p>
          }
          @if (fields().optIn) {
            <bba-switch
              data-testid="change-optin"
              [label]="'payroll.changes.dialog.optIn' | translate"
              [hint]="'payroll.changes.dialog.optInHint' | translate"
              [control]="form.controls.optIn"
            />
          }
          @if (fields().agreement) {
            <bba-field
              name="agreement"
              data-testid="change-agreement"
              [label]="'payroll.changes.dialog.agreement' | translate"
              [control]="form.controls.agreement"
              [maxLength]="limits.text.max"
            />
            <bba-field
              name="indicator"
              data-testid="change-indicator"
              [label]="'payroll.changes.dialog.indicator' | translate"
              [control]="form.controls.indicator"
              [maxLength]="limits.text.max"
            />
          }
          <bba-date-input
            data-testid="change-from"
            name="effectiveFrom"
            [label]="'payroll.changes.dialog.effectiveFrom' | translate"
            [hint]="'payroll.changes.dialog.effectiveFromHint' | translate"
            [control]="form.controls.effectiveFrom"
            [min]="file.hireDate"
          />
          @if (minimumGapYear(); as year) {
            <div data-testid="minimum-gap">
              <bba-reason tone="warning" text="payroll.changes.dialog.minimumGap" [params]="{ year: year }" />
            </div>
          }
          <bba-field
            name="support"
            data-testid="change-support"
            [label]="
              'payroll.changes.dialog.support.' + (fields().principal || kind() === 'CUOTA_ASOCIACION' ? 'authorisation' : 'reason')
                | translate
            "
            [hint]="
              'payroll.changes.dialog.supportHint.' + (fields().principal || kind() === 'CUOTA_ASOCIACION' ? 'authorisation' : 'reason')
                | translate
            "
            [control]="form.controls.support"
            [maxLength]="limits.text.max"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="change-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        @if (!change || change.status === 'BORRADOR') {
          <bba-button
            variant="outlined"
            data-testid="save-change-draft"
            [label]="'payroll.requests.saveDraft' | translate"
            [disabled]="saving()"
            (clicked)="save(true)"
          />
        }
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-change"
          [label]="'payroll.changes.dialog.save' | translate"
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
  `
})
export class ChangeDialog {
  private readonly data = inject<ChangeDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ChangeDialog, PayChangeResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly file = this.data.file;
  protected readonly change = this.data.change ?? null;
  protected readonly editing = !!this.data.change;
  protected readonly limits = CHANGE_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly kindOptions: SelectOption[] = CHANGE_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.changes.kind.${kind}`) as string
  }));

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>(this.data.change?.kind ?? this.data.kind ?? 'SUELDO', { validators: [Validators.required] }),
    effectiveFrom: new FormControl(this.data.change?.effectiveFrom ?? nextEffectiveDate(todayInGuatemala()), {
      nonNullable: true,
      validators: [
        Validators.required,
        (control: AbstractControl) => (isEffectiveDay(control.value) ? null : failing('payroll.changes.errors.effectiveDay'))
      ]
    }),
    support: new FormControl(this.data.change?.support ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.minLength(CHANGE_LIMITS.text.min), Validators.maxLength(CHANGE_LIMITS.text.max)]
    }),
    amount: new FormControl<number | null>(this.data.change?.kind === 'COTIZACION_INCENTIVO' ? null : (this.data.change?.amount ?? null)),
    principal: new FormControl<number | null>(this.data.change?.principal ?? null),
    optIn: new FormControl(this.data.change?.optIn ?? true, { nonNullable: true }),
    agreement: new FormControl(this.data.change?.agreement ?? '', { nonNullable: true }),
    indicator: new FormControl(this.data.change?.indicator ?? '', { nonNullable: true })
  });

  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(this.form.getRawValue())), {
    initialValue: this.form.getRawValue()
  });
  protected readonly kind = computed(() => this.values().kind ?? 'SUELDO');
  protected readonly fields = computed(() => fieldsOf(this.kind()));
  /** The loan's instalment range for the principal typed, shown while it is a loan. */
  protected readonly bounds = computed(() => {
    const principal = this.values().principal;
    return this.kind() === 'PRESTAMO' && principal !== null && principal !== undefined && principal >= 1 ? loanBounds(principal) : null;
  });
  protected readonly amountHint = computed(() => {
    const kind = this.kind();
    // "Vigente: Q …" above the new salary (PAY-13).
    if (kind === 'SUELDO' && this.file.salaryInForce !== null && this.file.salaryInForce !== undefined) {
      return this.translate.instant('payroll.changes.dialog.currentSalary', { amount: formatMoney(this.file.salaryInForce) }) as string;
    }
    return ['COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'CUOTA_ASOCIACION'].includes(kind)
      ? (this.translate.instant('payroll.changes.dialog.endHint') as string)
      : null;
  });

  constructor() {
    this.form.controls.kind.valueChanges
      .pipe(startWith(this.form.controls.kind.value))
      .subscribe((kind) => this.applyKind(kind ?? 'SUELDO'));
    merge(this.form.controls.kind.valueChanges, this.form.controls.effectiveFrom.valueChanges).subscribe(() => void this.checkMinimum());
    void this.openOnValidDate();
    // A change keeps its kind (UC-PRL-121).
    if (this.editing) this.form.controls.kind.disable({ emitEvent: false });
  }

  /** The year whose minimum wage is not loaded, for the date chosen, while a salary is proposed (GAP-PAY-01); null when it is loaded. */
  protected readonly minimumGapYear = signal<string | null>(null);
  private checks = 0;

  /** Whether the legal parameters of [date] hold no minimum wage (the API lists the keys with no value that day). */
  private async minimumMissing(date: string): Promise<boolean> {
    if (!isEffectiveDay(date)) return false;
    try {
      const parameters = await firstValueFrom(this.api.listLegalParameters({ query: { date } }));
      return parameters.missing.some((key) => key.startsWith('SALARIO_MINIMO'));
    } catch {
      return false;
    }
  }

  private async checkMinimum(): Promise<void> {
    const check = ++this.checks;
    const { kind, effectiveFrom } = this.form.getRawValue();
    const missing = kind === 'SUELDO' && (await this.minimumMissing(effectiveFrom));
    if (check === this.checks) this.minimumGapYear.set(missing ? effectiveFrom.slice(0, 4) : null);
  }

  /**
   * A new salary proposal opens on a date whose minimum wage exists (GAP-PAY-01): the next 1st or 16th, or, when that day falls in a year
   * the law's values are not loaded for yet (late December), the latest 1st or 16th up to today. A date the person typed is never changed;
   * the warning under the field covers any date chosen by hand.
   */
  private async openOnValidDate(): Promise<void> {
    const control = this.form.controls.effectiveFrom;
    if (this.editing || this.form.controls.kind.value !== 'SUELDO') return void this.checkMinimum();
    const proposed = control.value;
    if (await this.minimumMissing(proposed)) {
      const fallback = previousEffectiveDate(todayInGuatemala());
      const missing = fallback >= this.file.hireDate ? await this.minimumMissing(fallback) : true;
      // Only while the person has not typed another date in the meantime.
      if (!missing && control.value === proposed && control.pristine && !control.touched) {
        control.setValue(fallback);
        return;
      }
    }
    void this.checkMinimum();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  /** The validators each kind's fields need; the fields it does not take are cleared and asked no more. */
  private applyKind(kind: string): void {
    const c = this.form.controls;
    const fields = fieldsOf(kind);
    const amountRules = [
      Validators.required,
      Validators.min(kind === 'SUELDO' || kind === 'PRESTAMO' ? 1 : 0),
      Validators.max(CHANGE_LIMITS.maxAmount)
    ];
    c.amount.setValidators(fields.amount ? amountRules : []);
    c.principal.setValidators(fields.principal ? [Validators.required, Validators.min(1), Validators.max(CHANGE_LIMITS.maxAmount)] : []);
    const text = [Validators.required, Validators.minLength(CHANGE_LIMITS.text.min), Validators.maxLength(CHANGE_LIMITS.text.max)];
    c.agreement.setValidators(fields.agreement ? text : []);
    c.indicator.setValidators(fields.agreement ? text : []);
    for (const control of [c.amount, c.principal, c.agreement, c.indicator]) control.updateValueAndValidity({ emitEvent: false });
    this.failure.set(null);
  }

  protected async save(draft: boolean): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    if (v.kind === 'PRESTAMO' && !instalmentValid(v.principal, v.amount)) {
      const bounds = loanBounds(v.principal ?? 0);
      this.failure.set({
        key: 'payroll.changes.errors.instalment',
        params: { minimum: formatMoney(bounds.minimum), maximum: formatMoney(bounds.maximum) }
      });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const body = {
        ...proposalBody({
          kind: v.kind ?? 'SUELDO',
          effectiveFrom: v.effectiveFrom,
          support: v.support,
          amount: v.amount,
          principal: v.principal,
          optIn: v.optIn,
          agreement: v.agreement,
          indicator: v.indicator
        }),
        draft
      };
      const change = this.change
        ? await firstValueFrom(
            this.api.updatePayChange({ path: { id: this.change.id }, header: { 'If-Match': `"${this.change.version}"` } }, body)
          )
        : await firstValueFrom(
            this.api.proposePayChange({ path: { id: this.file.id }, header: { 'Idempotency-Key': this.key.current() } }, body)
          );
      this.dialogRef.close(change);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      this.failure.set(this.failureText(failure));
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The text of a refusal: the API's code with its figures formatted, a field error on its own field. */
  private failureText(failure: ReturnType<typeof toApiError>): { key: string; params: Record<string, unknown> } {
    if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      return { key: fieldErrorKey(first.code), params: first.params };
    }
    switch (failure.code) {
      case 'PRL_SALARY_BELOW_MINIMUM':
        return { key: 'payroll.errors.belowMinimum', params: { minimum: formatMoney(Number(failure.params['minimum'])) } };
      case 'PRL_LEGAL_PARAMETER_MISSING':
        return {
          key: 'payroll.errors.missingParameter',
          params: missingParameterParams(this.translate, failure.params)
        };
      case 'PRL_LOAN_INSTALMENT_INVALID':
        return {
          key: errorKey(failure.code),
          params: { minimum: formatMoney(Number(failure.params['minimum'])), maximum: formatMoney(Number(failure.params['maximum'])) }
        };
      case 'PRL_CHANGE_DATE_INVALID': {
        const reason = String(failure.params['reason'] ?? '');
        return { key: `payroll.changes.dateReason.${reason}`, params: {} };
      }
      default:
        return { key: errorKey(failure.code), params: failure.params };
    }
  }
}
