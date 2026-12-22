import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { EmployeeResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, FieldComponent, InfoTipComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { BANK_INSTITUTIONS } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  ACCOUNT_TYPES,
  type AccountType,
  type EmployeeValues,
  blankToNull,
  employeeDiff,
  incompleteBank,
  touchesBank
} from './employee-rules';

export interface EmployeeDialogData {
  /** Null for a new employee (UC-SUP-012), else the employee to change (UC-SUP-013). */
  readonly employee: EmployeeResponse | null;
}

const NAME_LENGTH = 200;
const ACCOUNT_LENGTH = 40;

/**
 * "Nuevo empleado" and "Editar empleado" (UC-SUP-012, UC-SUP-013): the name, the CUI, the NIT and the bank details, all three or
 * none (BR-SUP-023). A change sends only the changed fields; when it touches the bank details the dialog says the verification is
 * cleared and another person must verify them again (A2). A `412` reloads the employee and asks to review (E2); a field error shows
 * on its field. Closes with the saved employee.
 */
@Component({
  selector: 'bba-employee-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    FieldComponent,
    InfoTipComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>
      {{
        (baseline() ? 'partners.employees.dialog.editTitle' : 'partners.employees.dialog.newTitle') | translate: { name: baseline()?.name }
      }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field
            name="name"
            [label]="'partners.employees.fields.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
          />
          <div class="row">
            <bba-field
              name="cui"
              inputMode="numeric"
              [label]="'partners.employees.fields.cui' | translate"
              [hint]="'partners.employees.dialog.cuiHint' | translate"
              [control]="form.controls.cui"
            />
            <bba-field name="nit" [label]="'partners.employees.fields.nitOptional' | translate" [control]="form.controls.nit" />
          </div>
          <h3 class="text-subtitle">
            {{ 'partners.employees.dialog.bank' | translate
            }}<bba-info-tip text="partners.employees.dialog.bankTip" [topic]="'partners.employees.dialog.bank' | translate" />
          </h3>
          <bba-select
            data-testid="bank-name"
            [label]="'partners.employees.fields.bankName' | translate"
            [control]="form.controls.bankName"
            [options]="bankOptions"
            [emptyLabel]="'partners.employees.dialog.noBank' | translate"
          />
          <div class="row">
            <bba-select
              data-testid="account-type"
              [label]="'partners.employees.fields.bankAccountType' | translate"
              [control]="form.controls.bankAccountType"
              [options]="accountTypes"
              [emptyLabel]="'partners.employees.dialog.noAccountType' | translate"
            />
            <bba-field
              name="bankAccountNumber"
              [label]="'partners.employees.fields.bankAccountNumber' | translate"
              [control]="form.controls.bankAccountNumber"
              [maxLength]="accountLength"
            />
          </div>
          @if (bankChanging()) {
            <bba-banner tone="warning" data-testid="clears-verification">{{
              'partners.employees.dialog.clearsVerification' | translate
            }}</bba-banner>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'partners.employees.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-employee"
          [label]="'partners.employees.dialog.save' | translate"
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
    h3 {
      margin: 0;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class EmployeeDialog {
  private readonly data = inject<EmployeeDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<EmployeeDialog, EmployeeResponse>>(MatDialogRef);
  private readonly api = inject(SupApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = NAME_LENGTH;
  protected readonly accountLength = ACCOUNT_LENGTH;
  /** PARTNERS-08: the bank is picked from the list, as the suppliers' is; a name stored before the list stays offered while it is the employee's. */
  protected readonly bankOptions: SelectOption[] = [
    ...BANK_INSTITUTIONS.map((bank) => ({ value: bank.name, label: bank.name })),
    ...(this.data.employee?.bankName && !BANK_INSTITUTIONS.some((bank) => bank.name === this.data.employee?.bankName)
      ? [{ value: this.data.employee.bankName, label: this.data.employee.bankName }]
      : [])
  ];
  protected readonly accountTypes: SelectOption[] = ACCOUNT_TYPES.map((value) => ({
    value,
    label: this.translate.instant(`partners.employees.accountType.${value}`) as string
  }));
  protected readonly baseline = signal<EmployeeResponse | null>(this.data.employee);
  protected readonly form = new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    cui: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^\s*[0-9][0-9\s-]*$/)] }),
    nit: new FormControl('', { nonNullable: true }),
    bankName: new FormControl<string | null>(null),
    bankAccountType: new FormControl<string | null>(null),
    bankAccountNumber: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(ACCOUNT_LENGTH)] })
  });
  protected readonly saving = signal(false);
  protected readonly bankChanging = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    this.fill(this.data.employee);
    this.form.valueChanges.subscribe(() => {
      const current = this.baseline();
      this.bankChanging.set(!!current && current.bankVerified && touchesBank(employeeDiff(this.valuesOf(current), this.values())));
    });
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.controls.name.value.trim() === '') this.form.controls.name.setErrors({ required: true });
    const values = this.values();
    for (const field of incompleteBank(values)) {
      const control = this.form.controls[field] as AbstractControl;
      control.setErrors({ required: true });
      control.markAsTouched();
    }
    if (this.form.invalid) return;
    const current = this.baseline();
    const body = current ? employeeDiff(this.valuesOf(current), values) : values;
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(this.api.updateEmployee({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body))
        : await firstValueFrom(this.api.createEmployee({ header: { 'Idempotency-Key': this.key.current() } }, values));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-SUP-013 E2: the next save compares with what is stored now and sends its version; the user's edits stay in the form.
        this.baseline.set(await firstValueFrom(this.api.getEmployee({ path: { id: current.id } })));
        this.failure.set({ key: 'partners.employees.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: this.fieldKey(field.field, field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: this.fieldKey(first.field, first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** A CUI already used reads "Ya existe otro empleado con ese CUI." (UC-SUP-012 E4); any other the generic text of its code. */
  private fieldKey(field: string, code: string): string {
    return field === 'cui' && code === 'NOT_UNIQUE' ? 'partners.employees.dialog.cuiTaken' : fieldErrorKey(code);
  }

  private fill(employee: EmployeeResponse | null): void {
    if (!employee) return;
    this.form.setValue(
      {
        name: employee.name,
        cui: employee.cui,
        nit: employee.nit ?? '',
        bankName: employee.bankName ?? null,
        bankAccountType: employee.bankAccountType ?? null,
        bankAccountNumber: employee.bankAccountNumber ?? ''
      },
      { emitEvent: false }
    );
  }

  private values(): EmployeeValues {
    const raw = this.form.getRawValue();
    return {
      name: raw.name.trim(),
      cui: raw.cui.trim(),
      nit: blankToNull(raw.nit),
      bankName: blankToNull(raw.bankName),
      bankAccountType: raw.bankAccountType as AccountType | null,
      bankAccountNumber: blankToNull(raw.bankAccountNumber)
    };
  }

  private valuesOf(employee: EmployeeResponse): EmployeeValues {
    return {
      name: employee.name,
      cui: employee.cui,
      nit: employee.nit ?? null,
      bankName: employee.bankName ?? null,
      bankAccountType: employee.bankAccountType ?? null,
      bankAccountNumber: employee.bankAccountNumber ?? null
    };
  }
}
