import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AdvanceRequest, AdvanceResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PayApi } from '@bba/api/pay';
import { PurApi } from '@bba/api/pur';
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
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { branchOptions, loadBranches, loadDimensionOptions, loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVANCE_KINDS, FIRST_ADVANCE_DATE, MAX_ADVANCE_AMOUNT, PURPOSE_LENGTH, advanceBody } from '../advance-rules';

/**
 * "Nuevo anticipo" (UC-PAY-029): Tipo (Proveedor, Importación), Proveedor (the active suppliers), Sucursal, Fecha (today, from
 * 2026-01-01 to today), Monto, Orden de compra (optional: the supplier's approved or partly invoiced orders, a supplier's advance
 * only, for who reads the orders) and Propósito (one line, at most 500). One `Idempotency-Key` per intention, renewed after a
 * refusal; a field error goes under its field, any other on the dialog's error line. Closes with the advance `PENDIENTE_PAGO`.
 */
@Component({
  selector: 'bba-advance-dialog',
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
    <h2 mat-dialog-title>{{ 'purchasing.advanceDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'purchasing.advanceDialog.intro' | translate }}</p>
        <div class="form-stack">
          <bba-radio-group
            data-testid="advance-kind"
            [label]="'purchasing.advance.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          <bba-combobox
            data-testid="advance-supplier"
            [label]="'purchasing.advance.supplier' | translate"
            [control]="form.controls.supplierId"
            [options]="suppliers()"
          />
          <div class="pair">
            <bba-combobox
              data-testid="advance-branch"
              [label]="'purchasing.advance.branch' | translate"
              [control]="form.controls.branchId"
              [options]="branches()"
            />
            <bba-date-input
              data-testid="advance-date"
              [label]="'purchasing.advance.date' | translate"
              [control]="form.controls.advanceDate"
              [min]="first"
              [max]="today"
              name="advanceDate"
            />
          </div>
          <bba-money-input
            data-testid="advance-amount"
            [label]="'purchasing.advance.amount' | translate"
            [control]="form.controls.amount"
            name="amount"
          />
          @if (kind() === 'PROVEEDOR' && canOrders) {
            <bba-combobox
              data-testid="advance-order"
              [label]="'purchasing.advance.order' | translate"
              [control]="form.controls.purchaseOrderId"
              [options]="orders()"
              [hint]="'purchasing.advanceDialog.orderHint' | translate"
            />
          }
          <bba-field
            data-testid="advance-purpose"
            [label]="'purchasing.advance.purpose' | translate"
            [control]="form.controls.purpose"
            [maxLength]="purposeLength"
            name="purpose"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="advance-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'purchasing.advanceDialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="savings"
          data-testid="advance-save"
          [label]="'purchasing.advanceDialog.save' | translate"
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
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class AdvanceDialog implements OnInit {
  private readonly dialogRef = inject<MatDialogRef<AdvanceDialog, AdvanceResponse>>(MatDialogRef);
  private readonly api = inject(PayApi);
  private readonly purchasing = inject(PurApi);
  private readonly suppliersApi = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly first = FIRST_ADVANCE_DATE;
  protected readonly purposeLength = PURPOSE_LENGTH;
  protected readonly canOrders = this.session.can('purchase_order.read');
  private readonly key = new IdempotencyKey();

  protected readonly kindOptions: RadioOption[] = ADVANCE_KINDS.map((kind) => ({
    value: kind,
    label: this.t(`advanceKind.${kind}`),
    hint: this.t(`advanceDialog.kindHint.${kind}`)
  }));
  protected readonly suppliers = signal<ComboOption[]>([]);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly orders = signal<ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('PROVEEDOR', { validators: [Validators.required] }),
    supplierId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    advanceDate: new FormControl(this.today, {
      nonNullable: true,
      validators: [Validators.required, between(FIRST_ADVANCE_DATE, this.today)]
    }),
    amount: new FormControl<number | null>(null, { validators: [Validators.required, amountInRange] }),
    purchaseOrderId: new FormControl<string | null>(null),
    purpose: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(PURPOSE_LENGTH), notBlank] })
  });
  protected readonly kind = toSignal(this.form.controls.kind.valueChanges, { initialValue: 'PROVEEDOR' as string | null });

  ngOnInit(): void {
    void this.loadChoices();
    this.form.controls.supplierId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((id) => {
      this.form.controls.purchaseOrderId.setValue(null);
      void this.loadOrders(id);
    });
    this.form.controls.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((kind) => {
      // An import's advance names no order (UC-PAY-029 A1).
      if (kind !== 'PROVEEDOR') this.form.controls.purchaseOrderId.setValue(null);
    });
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
        this.api.createAdvance(
          { header: { 'Idempotency-Key': this.key.current() } },
          advanceBody({
            kind: v.kind as AdvanceRequest['kind'],
            supplierId: v.supplierId!,
            branchId: v.branchId!,
            advanceDate: v.advanceDate,
            amount: v.amount!,
            purpose: v.purpose,
            purchaseOrderId: v.purchaseOrderId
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
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The active suppliers (BR-PAY-014) and the active branches: from the stock for who reads it, else from the dimensions. */
  private async loadChoices(): Promise<void> {
    try {
      const [suppliers, branches, dimensions] = await Promise.all([
        loadSuppliers(this.suppliersApi, 'ACTIVO'),
        this.session.can('stock.read') ? loadBranches(this.inventory) : Promise.resolve(null),
        !this.session.can('stock.read') && this.session.can('dimension.read')
          ? loadDimensionOptions(this.dimensions)
          : Promise.resolve(null)
      ]);
      this.suppliers.set(supplierOptions(suppliers));
      this.branches.set(branches ? branchOptions(branches.filter((branch) => branch.active)) : [...(dimensions?.branches ?? [])]);
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  /** The supplier's open orders (UC-PAY-029 step 1, E5): approved or partly invoiced, newest first. */
  private async loadOrders(supplierId: string | null): Promise<void> {
    this.orders.set([]);
    if (!supplierId || !this.canOrders) return;
    try {
      const answer = await firstValueFrom(
        this.purchasing.listPurchaseOrders({
          query: { supplierId, status: ['APROBADA', 'FACTURADA_PARCIAL'], sort: '-orderDate', size: 100 }
        })
      );
      if (this.form.controls.supplierId.value !== supplierId) return;
      this.orders.set(answer.items.map((order) => ({ value: order.id, code: order.number, label: formatMoney(order.total) })));
    } catch {
      this.orders.set([]);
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
  return value === null || (value >= 1 && value <= MAX_ADVANCE_AMOUNT)
    ? null
    : { server: { key: 'purchasing.advanceDialog.amountInvalid', params: {} } };
}

function between(min: string, max: string) {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    /^\d{4}-\d{2}-\d{2}$/.test(control.value) && (control.value < min || control.value > max)
      ? { server: { key: 'purchasing.advanceDialog.dateInvalid', params: {} } }
      : null;
}
