import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import {
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SwitchComponent
} from '@bba/ui';
import type { DimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import {
  ACTIVITIES,
  EARLIEST_BIRTH,
  EXTRA_LIMITS,
  PAYMENT_METHODS,
  SCHEMES,
  WEEKDAYS,
  WORK_CENTRES,
  frequenciesFor,
  FREQUENCIES
} from '../payroll-rules';
import type { HireForm } from './hire-form';
import { MOVEMENT_LIMITS } from './movements-rules';

/**
 * The Alta's four groups of fields (BR-PRL-072; V338's person, contract, organisation, and pay and payment, ASTRA338 L37353-37357),
 * drawn over the form `buildHireForm` makes. The rest day belongs to a fixed salary, the bank trio to a transfer; the employer's IGSS
 * number is asked only while the settings hold none. A masked account number is never put in its field: it is named and typed again.
 */
@Component({
  selector: 'bba-hire-fields',
  imports: [
    ReactiveFormsModule,
    ComboboxComponent,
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
    <section class="group" aria-labelledby="hire-person" data-testid="hire-person">
      <h3 id="hire-person" class="subheading">{{ 'payroll.movements.groups.person' | translate }}</h3>
      <div class="pair">
        <bba-field
          name="givenNames"
          data-testid="hire-given"
          [label]="'payroll.movements.fields.givenNames' | translate"
          [control]="form().controls.givenNames"
          [maxLength]="names"
        />
        <bba-field
          name="surnames"
          data-testid="hire-surnames"
          [label]="'payroll.movements.fields.surnames' | translate"
          [control]="form().controls.surnames"
          [maxLength]="names"
        />
      </div>
      <div class="pair">
        <bba-field
          name="cui"
          data-testid="hire-cui"
          inputMode="numeric"
          [label]="'payroll.movements.fields.cui' | translate"
          [hint]="'payroll.movements.fields.cuiHint' | translate"
          [control]="form().controls.cui"
          [maxLength]="17"
        />
        <bba-date-input
          name="birthDate"
          data-testid="hire-birth"
          [label]="'payroll.fields.birthDate' | translate"
          [control]="form().controls.birthDate"
          [min]="earliestBirth"
        />
      </div>
      <bba-field
        name="address"
        data-testid="hire-address"
        [label]="'payroll.fields.address' | translate"
        [control]="form().controls.address"
        [maxLength]="extra.address"
      />
      <div class="pair">
        <bba-field
          name="phone"
          data-testid="hire-phone"
          inputMode="tel"
          [label]="'payroll.fields.phone' | translate"
          [control]="form().controls.phone"
          [maxLength]="extra.phone"
        />
        <bba-field
          name="igssNumber"
          data-testid="hire-igss"
          inputMode="numeric"
          [label]="'payroll.fields.igssNumber' | translate"
          [control]="form().controls.igssNumber"
        />
      </div>
      <div class="pair">
        <bba-select
          data-testid="hire-licence-status"
          [label]="'payroll.movements.fields.licenceStatus' | translate"
          [control]="form().controls.licenceStatus"
          [options]="licences"
          [emptyLabel]="'payroll.movements.fields.none' | translate"
        />
        @if (licenceYes()) {
          <bba-field
            name="licenceNumber"
            data-testid="hire-licence"
            [label]="'payroll.fields.licenceNumber' | translate"
            [control]="form().controls.licenceNumber"
            [maxLength]="extra.licenceNumber"
          />
        }
      </div>
      <div class="pair">
        <bba-field
          name="gender"
          [label]="'payroll.fields.gender' | translate"
          [control]="form().controls.gender"
          [maxLength]="extra.gender"
        />
        <bba-field
          name="nationality"
          [label]="'payroll.fields.nationality' | translate"
          [control]="form().controls.nationality"
          [maxLength]="extra.nationality"
        />
      </div>
    </section>

    <section class="group" aria-labelledby="hire-contract" data-testid="hire-contract">
      <h3 id="hire-contract" class="subheading">{{ 'payroll.movements.groups.contract' | translate }}</h3>
      <div class="pair">
        <bba-field
          name="position"
          data-testid="hire-position"
          [label]="'payroll.fields.position' | translate"
          [control]="form().controls.position"
          [maxLength]="position"
        />
        <bba-date-input
          name="hireDate"
          data-testid="hire-date"
          [label]="'payroll.fields.hireDate' | translate"
          [hint]="'payroll.movements.fields.hireDateHint' | translate"
          [control]="form().controls.hireDate"
        />
      </div>
      <div class="pair">
        <bba-select
          data-testid="hire-scheme"
          [label]="'payroll.fields.scheme' | translate"
          [control]="form().controls.scheme"
          [options]="schemes"
        />
        <bba-select
          data-testid="hire-frequency"
          [label]="'payroll.fields.frequency' | translate"
          [control]="form().controls.frequency"
          [options]="frequencies()"
          [emptyLabel]="'payroll.dialog.frequencyDefault' | translate"
        />
      </div>
      <div class="pair">
        <bba-select
          data-testid="hire-work-centre"
          [label]="'payroll.fields.workCentre' | translate"
          [control]="form().controls.workCentre"
          [options]="workCentres"
        />
        <bba-select
          data-testid="hire-activity"
          [label]="'payroll.fields.activity' | translate"
          [control]="form().controls.activity"
          [options]="activities"
        />
      </div>
      @if (fixedSalary()) {
        <bba-select
          data-testid="hire-rest"
          [label]="'payroll.fields.restWeekday' | translate"
          [control]="form().controls.restWeekday"
          [options]="weekdays"
          [emptyLabel]="'payroll.dialog.noRest' | translate"
          [hint]="'payroll.dialog.restHint' | translate"
        />
      }
    </section>

    <section class="group" aria-labelledby="hire-organisation" data-testid="hire-organisation">
      <h3 id="hire-organisation" class="subheading">{{ 'payroll.movements.groups.organisation' | translate }}</h3>
      <div class="pair">
        <bba-combobox
          name="branchId"
          data-testid="hire-branch"
          [label]="'payroll.fields.branch' | translate"
          [control]="form().controls.branchId"
          [options]="dimensions().branches"
        />
        <bba-combobox
          name="businessLineId"
          data-testid="hire-business-line"
          [label]="'payroll.fields.businessLine' | translate"
          [control]="form().controls.businessLineId"
          [options]="dimensions()['business-lines']"
        />
      </div>
      <div class="pair">
        <bba-combobox
          name="costCentreId"
          data-testid="hire-cost-centre"
          [label]="'payroll.fields.costCentre' | translate"
          [control]="form().controls.costCentreId"
          [options]="dimensions()['cost-centers']"
        />
        <bba-combobox
          name="projectId"
          data-testid="hire-project"
          [label]="'payroll.fields.project' | translate"
          [control]="form().controls.projectId"
          [options]="dimensions().projects"
        />
      </div>
      <div class="pair">
        <bba-field
          name="department"
          [label]="'payroll.fields.department' | translate"
          [control]="form().controls.department"
          [maxLength]="extra.department"
        />
        <bba-field
          name="section"
          [label]="'payroll.fields.section' | translate"
          [control]="form().controls.section"
          [maxLength]="extra.section"
        />
      </div>
    </section>

    <section class="group" aria-labelledby="hire-pay" data-testid="hire-pay">
      <h3 id="hire-pay" class="subheading">{{ 'payroll.movements.groups.pay' | translate }}</h3>
      <div class="pair">
        <bba-money-input
          name="monthlySalary"
          data-testid="hire-salary"
          [label]="'payroll.fields.monthlySalary' | translate"
          [hint]="'payroll.dialog.salaryHint' | translate"
          [control]="form().controls.monthlySalary"
        />
        <bba-money-input
          name="extraBonus"
          data-testid="hire-bonus"
          [label]="'payroll.movements.fields.extraBonus' | translate"
          [hint]="'payroll.movements.fields.extraBonusHint' | translate"
          [control]="form().controls.extraBonus"
        />
      </div>
      <div class="pair">
        <bba-switch
          data-testid="hire-overtime"
          [label]="'payroll.movements.fields.overtimeAllowed' | translate"
          [control]="form().controls.overtimeAllowed"
        />
        <bba-switch
          data-testid="hire-productivity"
          [label]="'payroll.movements.fields.productivityAllowed' | translate"
          [control]="form().controls.productivityAllowed"
        />
      </div>
      <bba-select
        data-testid="hire-isr"
        [label]="'payroll.movements.fields.isrMethod' | translate"
        [hint]="'payroll.movements.fields.isrMethodHint' | translate"
        [control]="form().controls.isrMethod"
        [options]="isrMethods"
      />
      <bba-select
        data-testid="hire-payment-method"
        [label]="'payroll.fields.paymentMethod' | translate"
        [hint]="'payroll.dialog.paymentMethodHint' | translate"
        [control]="form().controls.paymentMethod"
        [options]="paymentMethods"
      />
      @if (transfer()) {
        <div class="pair">
          <bba-field
            name="bankName"
            data-testid="hire-bank-name"
            [label]="'payroll.movements.fields.bankName' | translate"
            [control]="form().controls.bankName"
            [maxLength]="bank.name"
          />
          <bba-select
            data-testid="hire-account-type"
            [label]="'payroll.movements.fields.bankAccountType' | translate"
            [control]="form().controls.bankAccountType"
            [options]="accountTypes"
          />
        </div>
        <bba-field
          name="bankAccountNumber"
          data-testid="hire-account"
          inputMode="numeric"
          [label]="'payroll.movements.fields.bankAccountNumber' | translate"
          [hint]="maskedAccount() ? ('payroll.movements.fields.accountMasked' | translate: { masked: maskedAccount() }) : null"
          [control]="form().controls.bankAccountNumber"
          [maxLength]="bank.number"
        />
      }
      @if (employerAsked()) {
        <bba-field
          name="employerIgssNumber"
          data-testid="hire-employer"
          inputMode="numeric"
          [label]="'payroll.movements.fields.employerIgssNumber' | translate"
          [hint]="'payroll.movements.fields.employerIgssNumberHint' | translate"
          [control]="form().controls.employerIgssNumber"
        />
        <bba-reason data-testid="hire-employer-missing" text="payroll.movements.fields.employerMissing" />
      } @else if (employerNumber()) {
        <p class="text-secondary" data-testid="hire-employer-known">
          {{ 'payroll.movements.fields.employerKnown' | translate: { number: employerNumber() } }}
        </p>
      }
    </section>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .subheading {
      margin: var(--space-2) 0 0;
      font-size: var(--font-size-subheading);
    }
    .pair {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class HireFields {
  readonly form = input.required<HireForm>();
  readonly dimensions = input.required<DimensionOptions>();
  /** The employer's IGSS number is asked while the settings hold none (BR-PRL-072). */
  readonly employerAsked = input(false);
  /** The number the settings hold, when they do: shown, not asked. */
  readonly employerNumber = input<string | null>(null);
  /** The account number a masked answer named (`****5678`): typed again, never guessed. */
  readonly maskedAccount = input<string | null>(null);

  private readonly translate = inject(TranslateService);
  protected readonly names = MOVEMENT_LIMITS.names;
  protected readonly position = MOVEMENT_LIMITS.position;
  protected readonly bank = MOVEMENT_LIMITS.bank;
  protected readonly extra = EXTRA_LIMITS;
  protected readonly earliestBirth = EARLIEST_BIRTH;

  private readonly options = (prefix: string, values: readonly (string | number)[]): SelectOption[] =>
    values.map((value) => ({ value: String(value), label: this.translate.instant(`payroll.${prefix}.${value}`) as string }));
  protected readonly schemes = this.options('scheme', SCHEMES);
  protected readonly workCentres = this.options('workCentre', WORK_CENTRES);
  protected readonly activities = this.options('activity', ACTIVITIES);
  protected readonly weekdays = this.options('weekday', WEEKDAYS);
  protected readonly paymentMethods = this.options('paymentMethods', PAYMENT_METHODS);
  protected readonly licences = this.options('movements.licence', ['SI', 'NO']);
  protected readonly isrMethods = this.options('movements.isr', ['AUTOMATICO', 'OPERADOR']);
  protected readonly accountTypes = this.options('movements.accountType', ['MONETARIA', 'AHORRO']);
  private readonly frequencyOptions = this.options('frequency', FREQUENCIES);

  /** The three choices the form's layout follows, read from its controls by the dialog (signals, for the OnPush view). */
  readonly fixedSalary = input(false);
  readonly transfer = input(true);
  readonly licenceYes = input(false);

  /** `MENSUAL_ANTICIPO` only with a fixed salary (UC-PRL-100): a guard is never offered it. */
  protected readonly frequencies = computed(() => {
    const allowed: readonly string[] = frequenciesFor(this.fixedSalary() ? 'SALARIO_FIJO' : 'TURNOS');
    return this.frequencyOptions.filter((option) => allowed.includes(String(option.value)));
  });
}
