import { type AbstractControl, FormControl, FormGroup, type ValidationErrors, Validators } from '@angular/forms';
import { EXTRA_LIMITS, IGSS_PATTERN, LIMITS } from '../payroll-rules';
import { type HireValues, MOVEMENT_LIMITS, cuiValid } from './movements-rules';

const invalid = (control: AbstractControl<string>, valid: boolean): ValidationErrors | null =>
  control.value === '' || valid ? null : { server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } };

const cuiValidator = (control: AbstractControl<string>): ValidationErrors | null => invalid(control, cuiValid(control.value));
const igssValidator = (control: AbstractControl<string>): ValidationErrors | null => invalid(control, IGSS_PATTERN.test(control.value));

/** The Alta's form (UC-PRL-100, BR-PRL-072): one control per field of the request, named as the API names it, so its `fieldErrors` find their field. */
export function buildHireForm(v: HireValues) {
  const text = (value: string, ...validators: ((c: AbstractControl<string>) => ValidationErrors | null)[]) =>
    new FormControl(value, { nonNullable: true, validators });
  const choice = (value: string | null) => new FormControl<string | null>(value);
  return new FormGroup({
    givenNames: text(v.givenNames, Validators.required, Validators.maxLength(MOVEMENT_LIMITS.names)),
    surnames: text(v.surnames, Validators.required, Validators.maxLength(MOVEMENT_LIMITS.names)),
    cui: text(v.cui, Validators.required, cuiValidator),
    birthDate: text(v.birthDate),
    address: text(v.address, Validators.maxLength(EXTRA_LIMITS.address)),
    phone: text(v.phone, Validators.maxLength(EXTRA_LIMITS.phone)),
    igssNumber: text(v.igssNumber, igssValidator),
    licenceStatus: choice(v.licenceStatus),
    licenceNumber: text(v.licenceNumber, Validators.maxLength(EXTRA_LIMITS.licenceNumber)),
    gender: text(v.gender, Validators.maxLength(EXTRA_LIMITS.gender)),
    nationality: text(v.nationality, Validators.maxLength(EXTRA_LIMITS.nationality)),
    position: text(v.position, Validators.required, Validators.maxLength(MOVEMENT_LIMITS.position)),
    scheme: new FormControl<string | null>(v.scheme, [Validators.required]),
    frequency: choice(v.frequency),
    hireDate: text(v.hireDate, Validators.required),
    workCentre: new FormControl<string | null>(v.workCentre, [Validators.required]),
    activity: new FormControl<string | null>(v.activity, [Validators.required]),
    restWeekday: choice(v.restWeekday),
    branchId: new FormControl<string | null>(v.branchId, [Validators.required]),
    businessLineId: new FormControl<string | null>(v.businessLineId, [Validators.required]),
    costCentreId: new FormControl<string | null>(v.costCentreId, [Validators.required]),
    projectId: choice(v.projectId),
    department: text(v.department, Validators.maxLength(EXTRA_LIMITS.department)),
    section: text(v.section, Validators.maxLength(EXTRA_LIMITS.section)),
    monthlySalary: new FormControl<number | null>(v.monthlySalary, [
      Validators.required,
      Validators.min(1),
      Validators.max(LIMITS.maxSalary)
    ]),
    extraBonus: new FormControl<number | null>(v.extraBonus, [Validators.min(0), Validators.max(LIMITS.maxSalary)]),
    overtimeAllowed: new FormControl(v.overtimeAllowed, { nonNullable: true }),
    productivityAllowed: new FormControl(v.productivityAllowed, { nonNullable: true }),
    isrMethod: new FormControl<string | null>(v.isrMethod, [Validators.required]),
    paymentMethod: new FormControl<string | null>(v.paymentMethod, [Validators.required]),
    bankName: text(v.bankName, Validators.maxLength(MOVEMENT_LIMITS.bank.name)),
    bankAccountType: choice(v.bankAccountType),
    bankAccountNumber: text(v.bankAccountNumber, Validators.maxLength(MOVEMENT_LIMITS.bank.number)),
    employerIgssNumber: text(v.employerIgssNumber, igssValidator)
  });
}

export type HireForm = ReturnType<typeof buildHireForm>;

/** Only a draft may be saved with the form invalid, and then only for the bounds the API keeps (text length, formats). */
export function draftBlockers(form: HireForm): boolean {
  return Object.values(form.controls).some((control) => control.errors && !('required' in control.errors) && !('min' in control.errors));
}
