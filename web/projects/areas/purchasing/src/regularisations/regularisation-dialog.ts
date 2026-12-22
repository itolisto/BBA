import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { SupplierRegularisationResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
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
  type RadioOption,
  RadioGroupComponent,
  todayInGuatemala
} from '@bba/ui';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { loadDimensionChoices, loadPostingAccountChoices } from '../account-choices';
import {
  FIRST_REGULARISATION_DATE,
  MAX_REGULARISATION_AMOUNT,
  REGULARISATION_KINDS,
  REGULARISATION_REASON_LENGTH,
  type RegularisationKind,
  regularisationBody
} from './regularisation-rules';

/**
 * "Nueva regularización" (UC-PAY-054): Tipo (Cargo: the supplier owes the company; Abono: the company owes the supplier), Proveedor
 * (the active local suppliers), Fecha (from 2026-01-01 to today), Sucursal, Cuenta (a posting account, for who reads the chart), the
 * dimensions the account may require, Monto and Motivo. One `Idempotency-Key` per intention, renewed after a refusal; a field error
 * goes under its field, any other on the dialog's error line. Closes with the note `PENDIENTE_APROBACION`.
 */
@Component({
  selector: 'bba-regularisation-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    ComboboxComponent,
    DateInputComponent,
    MoneyInputComponent,
    RadioGroupComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'purchasing.regularisationDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'purchasing.regularisationDialog.intro' | translate }}</p>
        <div class="form-stack">
          <bba-radio-group
            data-testid="regularisation-kind"
            [label]="'purchasing.regularisation.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          <bba-combobox
            data-testid="regularisation-supplier"
            [label]="'purchasing.regularisation.supplier' | translate"
            [control]="form.controls.supplierId"
            [options]="suppliers()"
          />
          <div class="pair">
            <bba-date-input
              data-testid="regularisation-date"
              [label]="'purchasing.regularisation.date' | translate"
              [control]="form.controls.noteDate"
              [min]="first"
              [max]="today"
              name="noteDate"
            />
            <bba-combobox
              data-testid="regularisation-branch"
              [label]="'purchasing.regularisation.branch' | translate"
              [control]="form.controls.branchId"
              [options]="dimensions().branches"
            />
          </div>
          <bba-combobox
            data-testid="regularisation-account"
            [label]="'purchasing.regularisation.account' | translate"
            [control]="form.controls.accountId"
            [options]="accounts()"
            [hint]="'purchasing.regularisationDialog.accountHint' | translate"
          />
          <div class="trio">
            <bba-combobox
              data-testid="regularisation-cost-center"
              [label]="'purchasing.regularisation.costCenter' | translate"
              [control]="form.controls.costCenterId"
              [options]="dimensions().costCenters"
            />
            <bba-combobox
              data-testid="regularisation-business-line"
              [label]="'purchasing.regularisation.businessLine' | translate"
              [control]="form.controls.businessLineId"
              [options]="dimensions().businessLines"
            />
            <bba-combobox
              data-testid="regularisation-project"
              [label]="'purchasing.regularisation.project' | translate"
              [control]="form.controls.projectId"
              [options]="dimensions().projects"
            />
          </div>
          <bba-money-input
            data-testid="regularisation-amount"
            [label]="'purchasing.regularisation.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          <bba-field
            data-testid="regularisation-reason"
            [label]="'purchasing.regularisation.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="reasonLength"
            name="reason"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="regularisation-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button
          variant="text"
          [label]="'purchasing.regularisationDialog.cancel' | translate"
          [disabled]="saving()"
          (clicked)="cancel()"
        />
        <bba-button
          type="submit"
          variant="filled"
          icon="send"
          data-testid="regularisation-save"
          [label]="'purchasing.regularisationDialog.save' | translate"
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
    .pair,
    .trio {
      display: grid;
      gap: var(--space-3);
      grid-template-columns: 1fr 1fr;
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
    .trio {
      grid-template-columns: repeat(3, minmax(0, 1fr));
      @include bp.down(sm) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class RegularisationDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<RegularisationDialog, SupplierRegularisationResponse>>(MatDialogRef);
  private readonly api = inject(PayApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly coa = inject(CoaApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensionsApi = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_REGULARISATION_DATE;
  protected readonly reasonLength = REGULARISATION_REASON_LENGTH;
  private readonly key = new IdempotencyKey();

  protected readonly kindOptions: RadioOption[] = REGULARISATION_KINDS.map((kind) => ({
    value: kind,
    label: this.t(`regularisationKind.${kind}`),
    hint: this.t(`regularisationDialog.kindHint.${kind}`)
  }));
  protected readonly suppliers = signal<ComboOption[]>([]);
  protected readonly accounts = signal<ComboOption[]>([]);
  protected readonly dimensions = signal<Awaited<ReturnType<typeof loadDimensionChoices>>>({
    branches: [],
    costCenters: [],
    businessLines: [],
    projects: []
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('ABONO', { validators: [Validators.required] }),
    supplierId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    noteDate: new FormControl(this.today, {
      nonNullable: true,
      validators: [Validators.required, between(FIRST_REGULARISATION_DATE, this.today)]
    }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    accountId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    costCenterId: new FormControl<string | null>(null),
    businessLineId: new FormControl<string | null>(null),
    projectId: new FormControl<string | null>(null),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, amountInRange] }),
    reason: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(REGULARISATION_REASON_LENGTH), notBlank]
    })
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
      const saved = await firstValueFrom(
        this.api.createSupplierRegularisation(
          { header: { 'Idempotency-Key': this.key.current() } },
          regularisationBody({
            supplierId: v.supplierId!,
            kind: v.kind as RegularisationKind,
            noteDate: v.noteDate,
            branchId: v.branchId!,
            accountId: v.accountId!,
            amount: v.amount!,
            reason: v.reason,
            costCenterId: v.costCenterId,
            businessLineId: v.businessLineId,
            projectId: v.projectId
          })
        )
      );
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
        // PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED says why the account cannot take it (`params.reason`), in its own text.
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The active local suppliers (UC-PAY-054 E3), the posting accounts and the dimensions; each only for who may read it. */
  private async loadChoices(): Promise<void> {
    try {
      const [suppliers, accounts, dimensions] = await Promise.all([
        loadSuppliers(this.suppliersApi, 'ACTIVO'),
        this.session.can('account.read') ? loadPostingAccountChoices(this.coa) : Promise.resolve([]),
        loadDimensionChoices(this.inventory, this.dimensionsApi, (code) => this.session.can(code))
      ]);
      this.suppliers.set(supplierOptions(suppliers.filter((supplier) => supplier.origin !== 'EXTERIOR')));
      this.accounts.set(accounts);
      this.dimensions.set(dimensions);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}

function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

function amountInRange(control: AbstractControl<number | null>): ValidationErrors | null {
  const value = control.value;
  return value === null || (value >= 1 && value <= MAX_REGULARISATION_AMOUNT)
    ? null
    : { server: { key: 'purchasing.regularisationDialog.amountInvalid', params: {} } };
}

function between(min: string, max: string) {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    /^\d{4}-\d{2}-\d{2}$/.test(control.value) && (control.value < min || control.value > max)
      ? { server: { key: 'purchasing.regularisationDialog.dateInvalid', params: {} } }
      : null;
}
