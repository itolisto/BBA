import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { EmployeeAdvanceResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { IdempotencyKey, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadDimensionChoices } from '../account-choices';
import { FIRST_EMPLOYEE_DATE, MAX_EXPENSE_AMOUNT, employeeAdvanceBody } from './expense-rules';

const PURPOSE_LENGTH = 200;

/**
 * "Nuevo anticipo a empleado" (UC-PAY-047, `advance.create`): the active employee, the branch that bears it, the date, the amount
 * and the purpose, in GTQ. It posts nothing: the advance waits to be paid (UC-PAY-060). A refusal is said in the dialog.
 */
@Component({
  selector: 'bba-employee-advance-dialog',
  imports: [
    ReactiveFormsModule,
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ButtonComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.employeeAdvanceDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'purchasing.employeeAdvanceDialog.intro' | translate }}</p>
        <div class="form-stack">
          <bba-combobox
            data-testid="employee-advance-employee"
            [label]="'purchasing.employeeAdvance.employee' | translate"
            [control]="form.controls.employeeId"
            [options]="employees()"
          />
          <div class="pair">
            <bba-combobox
              data-testid="employee-advance-branch"
              [label]="'purchasing.employeeAdvance.branch' | translate"
              [control]="form.controls.branchId"
              [options]="branches()"
            />
            <bba-date-input
              data-testid="employee-advance-date"
              [label]="'purchasing.employeeAdvance.date' | translate"
              [control]="form.controls.advanceDate"
              [min]="first"
              [max]="today"
              name="advanceDate"
            />
          </div>
          <bba-money-input
            data-testid="employee-advance-amount"
            [label]="'purchasing.employeeAdvance.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          <bba-field
            data-testid="employee-advance-purpose"
            [label]="'purchasing.employeeAdvance.purpose' | translate"
            [control]="form.controls.purpose"
            [maxLength]="purposeLength"
            name="purpose"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="employee-advance-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.employeeAdvanceDialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="send"
          data-testid="employee-advance-save"
          [label]="'purchasing.employeeAdvanceDialog.save' | translate"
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
    .intro {
      margin: 0 0 var(--space-3);
    }
    .pair {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: 1fr 1fr;
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class EmployeeAdvanceDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<EmployeeAdvanceDialog, EmployeeAdvanceResponse>>(MatDialogRef);
  private readonly api = inject(PayApi);
  private readonly sup = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensionsApi = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_EMPLOYEE_DATE;
  protected readonly purposeLength = PURPOSE_LENGTH;
  protected readonly employees = signal<ComboOption[]>([]);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    employeeId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    advanceDate: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, amountInRange] }),
    purpose: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PURPOSE_LENGTH), notBlank] })
  });

  ngOnInit(): void {
    void this.loadChoices();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      // The contract types the 201 answer as a bare JSON node (recorded as a gap): it is the advance's page.
      const saved = (await firstValueFrom(
        this.api.createEmployeeAdvance(
          { header: { 'Idempotency-Key': this.key.current() } },
          employeeAdvanceBody({ employeeId: v.employeeId!, branchId: v.branchId!, advanceDate: v.advanceDate, amount: v.amount!, purpose: v.purpose })
        )
      )) as unknown as EmployeeAdvanceResponse;
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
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
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The active employees (for who holds `employee.read`) and the branches. */
  private async loadChoices(): Promise<void> {
    try {
      const [employees, dimensions] = await Promise.all([
        this.session.can('employee.read')
          ? firstValueFrom(this.sup.listEmployees({ query: { status: ['ACTIVO'], size: 200 } }))
          : Promise.resolve({ items: [] }),
        loadDimensionChoices(this.inventory, this.dimensionsApi, (code) => this.session.can(code))
      ]);
      this.employees.set(employees.items.map((employee) => ({ value: employee.id, code: employee.code, label: employee.name })));
      this.branches.set(dimensions.branches);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }
}

function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

function amountInRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  return value === null || (value >= 1 && value <= MAX_EXPENSE_AMOUNT)
    ? null
    : { server: { key: 'purchasing.employeeAdvanceDialog.amountInvalid', params: {} } };
}
