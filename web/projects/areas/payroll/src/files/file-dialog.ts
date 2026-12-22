import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileRequest, LabourFileResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { SupApi } from '@bba/api/sup';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  formatMoney
} from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  ACTIVITIES,
  EARLIEST_BIRTH,
  EXTRA_LIMITS,
  FREQUENCIES,
  frequenciesFor,
  PAYMENT_METHODS,
  type FileValues,
  IGSS_PATTERN,
  LIMITS,
  SCHEMES,
  WEEKDAYS,
  WORK_CENTRES,
  employeeCodeValid,
  missingParameterParams
} from '../payroll-rules';

export interface FileDialogData {
  /** Always null: the dialog opens a file (UC-PRL-003). A file is changed by a request, `FileChangeDialog` (UC-PRL-112). */
  readonly file: LabourFileResponse | null;
}

const PAGE = 200;

function codeValidator(control: AbstractControl<string>): ValidationErrors | null {
  return control.value === '' || employeeCodeValid(control.value)
    ? null
    : { server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } };
}

function igssValidator(control: AbstractControl<string>): ValidationErrors | null {
  return control.value === '' || IGSS_PATTERN.test(control.value)
    ? null
    : { server: { key: 'core.fieldErrors.INVALID_FORMAT', params: {} } };
}

/**
 * "Abrir expediente" (UC-PRL-003). Since V338 HR-3 stage C the dialog only opens: a file changes through a request in one of five scopes
 * (UC-PRL-112, BR-PRL-077; UC-PRL-006 is retired in the web). Opening picks an active employee of "Empleados" with no file (the API
 * decides, E3, E4), the company's code, scheme and frequency (empty: the company's default, A2), position, hire date, work centre and
 * activity, the IGSS number, the rest day of a fixed-salary employee, the branch and optional dimensions, and the first salary with the
 * date it starts (empty: the hire date, A3). The minimum wage (E5, E6) and every field error come back from the API and show on their field.
 */
@Component({
  selector: 'bba-file-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    ReasonComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{ 'payroll.dialog.openTitle' | translate }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <h3 class="subheading">{{ 'payroll.dialog.contract' | translate }}</h3>
          <bba-combobox
            data-testid="file-employee"
            [label]="'payroll.fields.employee' | translate"
            [required]="true"
            [openOnFocus]="false"
            [control]="form.controls.employeeId"
            [options]="employees()"
            [hint]="'payroll.dialog.employeeHint' | translate"
          />
          @if (choicesLoaded() && employees().length === 0) {
            <bba-reason data-testid="no-free-employees" text="payroll.dialog.noFreeEmployees" />
          }
          <div class="pair">
            <bba-field
              name="employeeCode"
              [label]="'payroll.fields.employeeCode' | translate"
              [control]="form.controls.employeeCode"
              [maxLength]="limits.employeeCode"
            />
            <bba-field
              name="position"
              [label]="'payroll.fields.position' | translate"
              [control]="form.controls.position"
              [maxLength]="limits.position"
            />
          </div>
          <div class="pair">
            <bba-select
              data-testid="file-scheme"
              [label]="'payroll.fields.scheme' | translate"
              [control]="form.controls.scheme"
              [options]="schemes"
            />
            <bba-select
              data-testid="file-frequency"
              [label]="'payroll.fields.frequency' | translate"
              [control]="form.controls.frequency"
              [options]="frequencies()"
              [emptyLabel]="'payroll.dialog.frequencyDefault' | translate"
            />
          </div>
          <div class="pair">
            <bba-date-input
              data-testid="file-hire-date"
              name="hireDate"
              [label]="'payroll.fields.hireDate' | translate"
              [control]="form.controls.hireDate"
            />
            <bba-field
              name="igssNumber"
              inputMode="numeric"
              [label]="'payroll.fields.igssNumber' | translate"
              [control]="form.controls.igssNumber"
            />
          </div>
          <div class="pair">
            <bba-select
              data-testid="file-work-centre"
              [label]="'payroll.fields.workCentre' | translate"
              [control]="form.controls.workCentre"
              [options]="workCentres"
            />
            <bba-select
              data-testid="file-activity"
              [label]="'payroll.fields.activity' | translate"
              [control]="form.controls.activity"
              [options]="activities"
            />
          </div>
          <bba-select
            data-testid="file-payment-method"
            [label]="'payroll.fields.paymentMethod' | translate"
            [control]="form.controls.paymentMethod"
            [options]="paymentMethods"
            [hint]="'payroll.dialog.paymentMethodHint' | translate"
          />
          @if (fixedSalary()) {
            <bba-select
              data-testid="file-rest"
              [label]="'payroll.fields.restWeekday' | translate"
              [control]="form.controls.restWeekday"
              [options]="weekdays"
              [emptyLabel]="'payroll.dialog.noRest' | translate"
              [hint]="'payroll.dialog.restHint' | translate"
            />
          }
          <div class="pair">
            <bba-combobox
              data-testid="file-branch"
              [label]="'payroll.fields.branch' | translate"
              [hint]="'payroll.dialog.dimensionHint' | translate"
              [control]="form.controls.branchId"
              [options]="dimensions().branches"
            />
            <bba-combobox
              data-testid="file-cost-centre"
              [label]="'payroll.fields.costCentre' | translate"
              [control]="form.controls.costCentreId"
              [hint]="'payroll.dialog.dimensionHint' | translate"
              [options]="dimensions()['cost-centers']"
            />
          </div>
          <div class="pair">
            <bba-combobox
              data-testid="file-business-line"
              [label]="'payroll.fields.businessLine' | translate"
              [control]="form.controls.businessLineId"
              [hint]="'payroll.dialog.dimensionHint' | translate"
              [options]="dimensions()['business-lines']"
            />
            <bba-combobox
              data-testid="file-project"
              [label]="'payroll.fields.project' | translate"
              [control]="form.controls.projectId"
              [options]="dimensions().projects"
            />
          </div>
          <h3 class="subheading">{{ 'payroll.dialog.personal' | translate }}</h3>
          <bba-field
            data-testid="file-address"
            name="address"
            [label]="'payroll.fields.address' | translate"
            [control]="form.controls.address"
            [maxLength]="extra.address"
          />
          <div class="pair">
            <bba-field
              data-testid="file-phone"
              name="phone"
              inputMode="tel"
              [label]="'payroll.fields.phone' | translate"
              [control]="form.controls.phone"
              [maxLength]="extra.phone"
            />
            <bba-date-input
              data-testid="file-birth-date"
              name="birthDate"
              [label]="'payroll.fields.birthDate' | translate"
              [control]="form.controls.birthDate"
              [min]="earliestBirth"
            />
          </div>
          <div class="pair">
            <bba-field
              data-testid="file-gender"
              name="gender"
              [label]="'payroll.fields.gender' | translate"
              [control]="form.controls.gender"
              [maxLength]="extra.gender"
            />
            <bba-field
              data-testid="file-nationality"
              name="nationality"
              [label]="'payroll.fields.nationality' | translate"
              [control]="form.controls.nationality"
              [maxLength]="extra.nationality"
            />
          </div>
          <div class="pair">
            <bba-field
              data-testid="file-department"
              name="department"
              [label]="'payroll.fields.department' | translate"
              [hint]="'payroll.dialog.departmentHint' | translate"
              [control]="form.controls.department"
              [maxLength]="extra.department"
            />
            <bba-field
              data-testid="file-section"
              name="section"
              [label]="'payroll.fields.section' | translate"
              [control]="form.controls.section"
              [maxLength]="extra.section"
            />
          </div>
          <bba-field
            data-testid="file-licence"
            name="licenceNumber"
            [label]="'payroll.fields.licenceNumber' | translate"
            [control]="form.controls.licenceNumber"
            [maxLength]="extra.licenceNumber"
          />
          <div class="pair">
            <bba-money-input
              data-testid="file-salary"
              name="monthlySalary"
              [label]="'payroll.fields.monthlySalary' | translate"
              [control]="form.controls.monthlySalary"
              [hint]="'payroll.dialog.salaryHint' | translate"
            />
            <bba-date-input
              data-testid="file-salary-from"
              name="salaryFrom"
              [label]="'payroll.fields.salaryFrom' | translate"
              [control]="form.controls.salaryFrom"
              [hint]="'payroll.dialog.salaryFromHint' | translate"
            />
          </div>
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="file-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-file"
          [label]="'payroll.dialog.save' | translate"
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
export class FileDialog implements OnInit {
  private readonly data = inject<FileDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<FileDialog, LabourFileResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly sup = inject(SupApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly limits = LIMITS;
  protected readonly extra = EXTRA_LIMITS;
  protected readonly earliestBirth = EARLIEST_BIRTH;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly employees = signal<ComboOption[]>([]);
  /** The employees without a file were read (an empty list before that says nothing). */
  protected readonly choicesLoaded = signal(false);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);

  private readonly options = (prefix: string, values: readonly (string | number)[]): SelectOption[] =>
    values.map((value) => ({ value: String(value), label: this.translate.instant(`payroll.${prefix}.${value}`) as string }));
  protected readonly schemes = this.options('scheme', SCHEMES);
  private readonly frequencyOptions = this.options('frequency', FREQUENCIES);
  protected readonly workCentres = this.options('workCentre', WORK_CENTRES);
  protected readonly activities = this.options('activity', ACTIVITIES);
  protected readonly weekdays = this.options('weekday', WEEKDAYS);
  protected readonly paymentMethods = this.options('paymentMethods', PAYMENT_METHODS);

  protected readonly form = new FormGroup({
    employeeId: new FormControl<string | null>(null, [Validators.required]),
    employeeCode: new FormControl('', { nonNullable: true, validators: [Validators.required, codeValidator] }),
    position: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    scheme: new FormControl<string | null>('TURNOS', [Validators.required]),
    frequency: new FormControl<string | null>(null),
    hireDate: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    paymentMethod: new FormControl<string | null>('TRANSFERENCIA', [Validators.required]),
    igssNumber: new FormControl('', { nonNullable: true, validators: [igssValidator] }),
    workCentre: new FormControl<string | null>('CE1', [Validators.required]),
    activity: new FormControl<string | null>('NO_AGRICOLA', [Validators.required]),
    restWeekday: new FormControl<string | null>(null),
    branchId: new FormControl<string | null>(null, [Validators.required]),
    costCentreId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null),
    address: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.address)] }),
    phone: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.phone)] }),
    department: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.department)] }),
    section: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.section)] }),
    licenceNumber: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.licenceNumber)] }),
    birthDate: new FormControl('', { nonNullable: true }),
    gender: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.gender)] }),
    nationality: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(EXTRA_LIMITS.nationality)] }),
    monthlySalary: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(LIMITS.maxSalary)]),
    salaryFrom: new FormControl('', { nonNullable: true })
  });

  private readonly scheme = toSignal(this.form.controls.scheme.valueChanges, { initialValue: this.form.controls.scheme.value });
  protected readonly fixedSalary = computed(() => this.scheme() === 'SALARIO_FIJO');
  /** `MENSUAL_ANTICIPO` only with a fixed salary (UC-PRL-003 E2): a guard's file is never offered it. */
  protected readonly frequencies = computed(() => {
    const allowed: readonly string[] = frequenciesFor(this.scheme());
    return this.frequencyOptions.filter((option) => allowed.includes(String(option.value)));
  });

  ngOnInit(): void {
    // A guard's rest days come from the attendance file: the rest day goes with the fixed salary only (UC-PRL-003 E2).
    this.form.controls.scheme.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((scheme) => {
      if (scheme !== 'SALARIO_FIJO') {
        this.form.controls.restWeekday.setValue(null);
        if (this.form.controls.frequency.value === 'MENSUAL_ANTICIPO') this.form.controls.frequency.setValue(null);
      }
    });
    void this.loadChoices();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const values = this.values();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const v = this.form.getRawValue();
      const body = {
        employeeId: v.employeeId!,
        ...values,
        monthlySalary: v.monthlySalary!,
        salaryFrom: v.salaryFrom === '' ? null : v.salaryFrom
      } as unknown as LabourFileRequest;
      const saved = await firstValueFrom(this.api.openLabourFile({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      this.refused(error);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private refused(error: unknown): void {
    const failure = toApiError(error);
    if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
    } else if (failure.code === 'PRL_SALARY_BELOW_MINIMUM') {
      this.failure.set({ key: 'payroll.errors.belowMinimum', params: { minimum: formatMoney(Number(failure.params['minimum'])) } });
    } else if (failure.code === 'PRL_LEGAL_PARAMETER_MISSING') {
      this.failure.set({
        key: 'payroll.errors.missingParameter',
        params: missingParameterParams(this.translate, failure.params)
      });
    } else if (failure.code === 'PRL_EMPLOYEE_FILE_EXISTS') {
      const field = String(failure.params['field'] ?? 'employeeId');
      this.form.get(field)?.setErrors({ server: { key: `payroll.errors.fileExists.${field}`, params: {} } });
      this.failure.set({ key: `payroll.errors.fileExists.${field}`, params: {} });
    } else {
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
      // A key reused with another body is a new intention next time.
      if (failure.code === 'IDEMPOTENCY_KEY_REUSED') this.key.renew();
    }
  }

  /** The form's file fields as the API names them. */
  private values(): FileValues {
    const v = this.form.getRawValue();
    const blank = (text: string) => (text.trim() === '' ? null : text.trim());
    return {
      employeeCode: v.employeeCode,
      scheme: v.scheme,
      frequency: v.frequency,
      position: v.position.trim(),
      hireDate: v.hireDate,
      workCentre: v.workCentre,
      activity: v.activity,
      paymentMethod: v.paymentMethod,
      igssNumber: blank(v.igssNumber),
      restWeekday: v.scheme === 'SALARIO_FIJO' && v.restWeekday ? Number(v.restWeekday) : null,
      branchId: v.branchId,
      costCentreId: v.costCentreId,
      businessLineId: v.businessLineId,
      projectId: v.projectId,
      address: blank(v.address),
      phone: blank(v.phone),
      department: blank(v.department),
      section: blank(v.section),
      licenceNumber: blank(v.licenceNumber),
      birthDate: v.birthDate === '' ? null : v.birthDate,
      gender: blank(v.gender),
      nationality: blank(v.nationality)
    };
  }

  /** The active dimension values, and to open a file the active employees that have none yet. */
  private async loadChoices(): Promise<void> {
    try {
      const [dimensions, employees] = await Promise.all([loadDimensionOptions(this.dim), this.freeEmployees()]);
      this.dimensions.set(dimensions);
      this.employees.set(employees);
      this.choicesLoaded.set(true);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  private async freeEmployees(): Promise<ComboOption[]> {
    const taken = new Set<string>();
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listLabourFiles({ query: { page, size: PAGE } }));
      for (const file of answer.items) taken.add(file.employee.id);
      if (!answer.page.hasNext) break;
    }
    const options: ComboOption[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.sup.listEmployees({ query: { status: ['ACTIVO'], sort: 'name', page, size: PAGE } }));
      for (const employee of answer.items)
        if (!taken.has(employee.id)) options.push({ value: employee.id, code: employee.code, label: employee.name });
      if (!answer.page.hasNext) return options;
    }
  }
}
