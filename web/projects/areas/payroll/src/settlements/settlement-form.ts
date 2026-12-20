import { ChangeDetectionStrategy, Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import type { SettlementDraftResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  CAUSES,
  DAY_FIELDS,
  DECISIONS,
  type DayField,
  MONEY_FIELDS,
  MONTH_CHOICES,
  type MoneyField,
  SETTLEMENT_LIMITS,
  type SettlementValues,
  daysValid,
  emptyValues,
  moneyMax,
  settlementBody,
  valuesOf
} from './settlements-rules';

/** A validator whose error the fields show as it is: `{ server: { key } }` is the shape `bba-field` reads (the key is translated). */
function failing(key: string): ValidationErrors {
  return { server: { key, params: {} } };
}

const AGUINALDO_FIELDS: readonly MoneyField[] = ['aguinaldoBase', 'aguinaldoPaid', 'bono14Base', 'bono14Paid'];
const SEVERANCE_FIELDS: readonly MoneyField[] = ['severanceBase', 'aguinaldoInAverage', 'bono14InAverage', 'severancePaidOutside'];

/**
 * The form of "Liquidaciones y finiquitos" (UC-PRL-036; V338's "Proyecto de baja y finiquito", ASTRA338 L38951-39028, without its
 * three pending-pay fields, V338:Q10): the last day, the cause, the severance decision and the file's reference, then V338's sections
 * of the aguinaldo and Bono 14, the vacation and the monthly severance base. Money is typed in quetzales and sent as cents, days are
 * typed in days and sent as thousandths. "Calcular y guardar proyecto" replaces the file's one draft: the first save sends no
 * `If-Match`, the next ones the version of the draft loaded; a `412` keeps what was typed and offers to load the draft in force.
 */
@Component({
  selector: 'bba-settlement-form',
  imports: [
    ReactiveFormsModule,
    MatIcon,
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
    <form [formGroup]="form" (ngSubmit)="save()" novalidate data-testid="settlement-form">
      @if (conflict()) {
        <bba-banner tone="warning" data-testid="settlement-conflict">
          {{ 'payroll.settlements.conflict' | translate }}
          <bba-button
            action
            variant="outlined"
            data-testid="settlement-reload"
            [label]="'payroll.settlements.reload' | translate"
            (clicked)="reload.emit()"
          />
        </bba-banner>
      }
      @if (!canSave()) {
        <p class="text-secondary" data-testid="settlement-readonly">{{ 'payroll.settlements.readOnly' | translate }}</p>
      }
      <section class="section">
        <h3 class="heading">{{ 'payroll.settlements.sections.exit' | translate }}</h3>
        <div class="grid">
          <bba-date-input
            data-testid="settlement-last-day"
            name="lastDay"
            [label]="'payroll.settlements.fields.lastDay' | translate"
            [control]="form.controls.lastDay"
            [min]="hireDate()"
          />
          <bba-select
            data-testid="settlement-cause"
            [label]="'payroll.settlements.fields.cause' | translate"
            [control]="form.controls.cause"
            [options]="causeOptions"
            [emptyLabel]="'payroll.settlements.choose' | translate"
          />
          <bba-select
            data-testid="settlement-decision"
            [label]="'payroll.settlements.fields.severanceDecision' | translate"
            [control]="form.controls.severanceDecision"
            [options]="decisionOptions"
            [emptyLabel]="'payroll.settlements.choose' | translate"
          />
        </div>
        <bba-field
          name="basis"
          data-testid="settlement-basis"
          [label]="'payroll.settlements.fields.basis' | translate"
          [control]="form.controls.basis"
          [maxLength]="limits.basis.max"
        />
      </section>

      <section class="section">
        <h3 class="heading">{{ 'payroll.settlements.sections.aguinaldo' | translate }}</h3>
        <div class="grid">
          @for (field of aguinaldoFields; track field) {
            <bba-money-input
              [attr.data-testid]="'settlement-' + field"
              [name]="field"
              [label]="'payroll.settlements.fields.' + field | translate"
              [control]="money(field)"
            />
          }
        </div>
      </section>

      <section class="section">
        <h3 class="heading">{{ 'payroll.settlements.sections.vacation' | translate }}</h3>
        <p class="text-secondary note">{{ 'payroll.settlements.notes.vacation' | translate }}</p>
        <div class="grid">
          @for (field of dayFields; track field) {
            <bba-field
              [attr.data-testid]="'settlement-' + field"
              [name]="field"
              inputMode="decimal"
              [label]="'payroll.settlements.fields.' + field | translate"
              [control]="days(field)"
            />
          }
          <bba-money-input
            data-testid="settlement-vacationBase"
            name="vacationBase"
            [label]="'payroll.settlements.fields.vacationBase' | translate"
            [control]="money('vacationBase')"
          />
        </div>
      </section>

      <section class="section">
        <h3 class="heading">{{ 'payroll.settlements.sections.severance' | translate }}</h3>
        <p class="text-secondary note">{{ 'payroll.settlements.notes.severance' | translate }}</p>
        <div class="grid">
          <bba-money-input
            data-testid="settlement-severanceBase"
            name="severanceBase"
            [label]="'payroll.settlements.fields.severanceBase' | translate"
            [control]="money('severanceBase')"
          />
          <bba-select
            data-testid="settlement-averageMonths"
            [label]="'payroll.settlements.fields.averageMonths' | translate"
            [control]="form.controls.averageMonths"
            [options]="monthOptions"
          />
          @for (field of averageFields; track field) {
            <bba-money-input
              [attr.data-testid]="'settlement-' + field"
              [name]="field"
              [label]="'payroll.settlements.fields.' + field | translate"
              [hint]="field === 'severancePaidOutside' ? ('payroll.settlements.notes.paidOutside' | translate) : null"
              [control]="money(field)"
            />
          }
        </div>
      </section>

      @if (failure(); as failure) {
        <div class="form-error" role="alert" data-testid="settlement-error">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
      @if (canSave()) {
        <div class="actions">
          <bba-button
            type="submit"
            variant="filled"
            data-testid="save-settlement"
            [label]="'payroll.settlements.save' | translate"
            [loading]="saving()"
          />
        </div>
      }
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    form {
      display: flex;
      flex-direction: column;
      gap: var(--space-5);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .note {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(15rem, 1fr));
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
    .actions {
      display: flex;
      justify-content: flex-end;
    }
  `
})
export class SettlementForm {
  /** The labour file the draft belongs to (the path of the `PUT`). */
  readonly fileId = input.required<string>();
  readonly hireDate = input.required<string>();
  /** The draft in force, or null when the file has none: the form shows its figures, or V338's defaults. */
  readonly draft = input<SettlementDraftResponse | null>(null);
  /** `payroll.employee`: without it the form is read-only and has no save (the server decides all the same). */
  readonly canSave = input(false);
  readonly saved = output<SettlementDraftResponse>();
  /** "Cargar el proyecto vigente" after a `412`: the page loads the draft again. */
  readonly reload = output<void>();

  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);

  protected readonly limits = SETTLEMENT_LIMITS;
  protected readonly aguinaldoFields = AGUINALDO_FIELDS;
  protected readonly averageFields = SEVERANCE_FIELDS.slice(1);
  protected readonly dayFields = DAY_FIELDS;
  protected readonly saving = signal(false);
  protected readonly conflict = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly causeOptions: SelectOption[] = CAUSES.map((cause) => ({
    value: cause,
    label: this.translate.instant(`payroll.settlements.cause.${cause}`) as string
  }));
  protected readonly decisionOptions: SelectOption[] = DECISIONS.map((decision) => ({
    value: decision,
    label: this.translate.instant(`payroll.settlements.decision.${decision}`) as string
  }));
  protected readonly monthOptions: SelectOption[] = MONTH_CHOICES.map((month) => ({ value: month, label: month }));

  private readonly moneyControls = Object.fromEntries(
    MONEY_FIELDS.map((field) => [
      field,
      new FormControl<number | null>(null, [Validators.required, Validators.min(0), Validators.max(moneyMax(field))])
    ])
  ) as Record<MoneyField, FormControl<number | null>>;

  private readonly dayControls = Object.fromEntries(
    DAY_FIELDS.map((field) => [
      field,
      new FormControl('', {
        nonNullable: true,
        validators: [
          Validators.required,
          (control: AbstractControl) =>
            daysValid(field, control.value)
              ? null
              : failing(field === 'vacationAnnualDays' ? 'payroll.settlements.errors.annualDays' : 'payroll.settlements.errors.days')
        ]
      })
    ])
  ) as Record<DayField, FormControl<string>>;

  protected readonly form = new FormGroup({
    lastDay: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    cause: new FormControl<string | null>(null, [Validators.required]),
    severanceDecision: new FormControl<string | null>(null, [Validators.required]),
    basis: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(SETTLEMENT_LIMITS.basis.min),
        Validators.maxLength(SETTLEMENT_LIMITS.basis.max)
      ]
    }),
    averageMonths: new FormControl<string | null>('6', [Validators.required]),
    ...this.moneyControls,
    ...this.dayControls
  });

  constructor() {
    // The draft in force (a load, a save, a reload after a conflict) fills the form; a file with none starts on V338's defaults.
    effect(() => {
      const draft = this.draft();
      untracked(() => {
        this.fill(draft ? valuesOf(draft) : emptyValues());
        this.conflict.set(false);
        this.failure.set(null);
      });
    });
    effect(() => {
      const editable = this.canSave();
      untracked(() => (editable ? this.form.enable({ emitEvent: false }) : this.form.disable({ emitEvent: false })));
    });
  }

  protected money(field: MoneyField): FormControl<number | null> {
    return this.moneyControls[field];
  }

  protected days(field: DayField): FormControl<string> {
    return this.dayControls[field];
  }

  private fill(values: SettlementValues): void {
    this.form.reset({
      lastDay: values.lastDay,
      cause: values.cause,
      severanceDecision: values.severanceDecision,
      basis: values.basis,
      averageMonths: values.averageMonths,
      ...values.money,
      ...values.days
    });
  }

  private values(): SettlementValues {
    const raw = this.form.getRawValue();
    return {
      lastDay: raw.lastDay,
      cause: raw.cause,
      severanceDecision: raw.severanceDecision,
      basis: raw.basis,
      averageMonths: raw.averageMonths,
      money: Object.fromEntries(MONEY_FIELDS.map((field) => [field, this.moneyControls[field].value])) as Record<MoneyField, number | null>,
      days: Object.fromEntries(DAY_FIELDS.map((field) => [field, this.dayControls[field].value])) as Record<DayField, string>
    };
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.canSave()) return;
    this.form.markAllAsTouched();
    const body = settlementBody(this.values());
    if (this.form.invalid || !body) return;
    this.saving.set(true);
    this.failure.set(null);
    const draft = this.draft();
    try {
      // The first save has no version: an empty `If-Match` keeps the interceptor from sending the file's (web/CLAUDE.md, "API client").
      const saved = await firstValueFrom(
        this.api.saveSettlementDraft({ path: { id: this.fileId() }, header: { 'If-Match': draft ? `"${draft.version}"` : '' } }, body)
      );
      this.conflict.set(false);
      this.saved.emit(saved);
    } catch (error) {
      this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private refused(failure: ReturnType<typeof toApiError>): void {
    if (failure.code === 'VERSION_CONFLICT') {
      this.conflict.set(true);
      return;
    }
    if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      return;
    }
    if (failure.code === 'PRL_SETTLEMENT_INVALID') {
      const concept = failure.params['concept'];
      this.failure.set({
        key: `payroll.settlements.reasons.${String(failure.params['reason'])}`,
        params: { concept: concept ? (this.translate.instant(`payroll.settlements.concepts.${String(concept)}`) as string) : '' }
      });
      return;
    }
    this.failure.set({ key: errorKey(failure.code), params: failure.params });
  }
}
