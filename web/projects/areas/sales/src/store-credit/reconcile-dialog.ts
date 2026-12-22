import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { StoreCreditBatchHold, StoreCreditReconcileResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, type RadioOption, RadioGroupComponent, ReasonComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  MAX_INSTALMENTS,
  MIN_INSTALMENTS,
  RECONCILE_REASON_MAX,
  RECONCILE_REASON_MIN,
  type ReconcileKind,
  isOutsideKind,
  reconcileKindsOf,
  refusalParams
} from './batch-rules';
import { parseCount } from './store-credit-rules';

export interface ReconcileDialogData {
  readonly hold: StoreCreditBatchHold;
}

/** The plan after the reconciliation, or a refusal that changed what the page shows (the plan's version moved): the page reads again. */
export type ReconcileDialogResult = { readonly saved: StoreCreditReconcileResponse } | { readonly reload: true };

/**
 * "Conciliar" (UC-SAL-057): a held invoice is lifted by stating, for an outside payment or a changed invoice, how much of the money
 * taken outside the batch lies in the Abarrotes and how much in the Souvenirs, or, for the Souvenirs a purchase outside the matrix or
 * a third purchase left waiting, their number of instalments (1 to 120); always with a reason (5 to 500 characters). It sends the
 * plan's version the hold carries as `If-Match`, whatever the interceptor last saw. The server checks the amounts again against the
 * outside movements it reads itself.
 */
@Component({
  selector: 'bba-store-credit-reconcile-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    RadioGroupComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.storeCredit.reconcile.title' | translate: { sale: hold.saleNumber } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="note" data-testid="reconcile-hold">
            {{ 'sales.storeCredit.reconcile.hold' | translate: { sale: hold.saleNumber, customer: hold.customerCode, reasons: reasons } }}
          </p>
          @if (kinds.length > 1) {
            <bba-radio-group
              data-testid="reconcile-kind"
              [label]="'sales.storeCredit.reconcile.kind' | translate"
              [control]="form.controls.kind"
              [options]="kindOptions"
            />
          }
          @if (outside()) {
            <p class="text-secondary text-caption note">{{ 'sales.storeCredit.reconcile.outsideHint' | translate }}</p>
            <div class="grid">
              <bba-money-input
                data-testid="reconcile-groceries"
                [label]="'sales.storeCredit.reconcile.groceriesOutside' | translate"
                [control]="form.controls.groceriesOutside"
                [required]="true"
                name="groceriesOutside"
              />
              <bba-money-input
                data-testid="reconcile-souvenirs"
                [label]="'sales.storeCredit.reconcile.souvenirsOutside' | translate"
                [control]="form.controls.souvenirsOutside"
                [required]="true"
                name="souvenirsOutside"
              />
            </div>
          } @else {
            <bba-field
              data-testid="reconcile-instalments"
              inputMode="numeric"
              [label]="'sales.storeCredit.reconcile.instalments' | translate"
              [control]="form.controls.instalments"
              [required]="true"
              [hint]="'sales.storeCredit.reconcile.instalmentsHint' | translate: { min: minInstalments, max: maxInstalments }"
              name="instalments"
            />
          }
          <bba-field
            data-testid="reconcile-reason"
            [label]="'sales.storeCredit.reconcile.reason' | translate"
            [control]="form.controls.reason"
            [required]="true"
            [multiline]="true"
            [maxLength]="reasonMax"
            [hint]="'sales.storeCredit.reconcile.reasonHint' | translate: { min: reasonMin, max: reasonMax }"
            name="reason"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="reconcile-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason [text]="block()" />
        <bba-button variant="text" [label]="'sales.storeCredit.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="rule"
          data-testid="confirm-reconcile"
          [label]="'sales.storeCredit.reconcile.confirm' | translate"
          [loading]="saving()"
          [disabled]="!ready()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(12rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ReconcileDialog {
  private readonly data = inject<ReconcileDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ReconcileDialog, ReconcileDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);
  private readonly translate = inject(TranslateService);

  protected readonly hold = this.data.hold;
  protected readonly kinds = reconcileKindsOf(this.hold);
  protected readonly reasons = this.hold.reasons
    .map((reason) => this.translate.instant(`sales.storeCredit.holdReason.${reason}`) as string)
    .join(', ');
  protected readonly kindOptions: RadioOption[] = this.kinds.map((kind) => ({
    value: kind,
    label: this.translate.instant(`sales.storeCredit.reconcileKind.${kind}`) as string
  }));
  protected readonly minInstalments = MIN_INSTALMENTS;
  protected readonly maxInstalments = MAX_INSTALMENTS;
  protected readonly reasonMin = RECONCILE_REASON_MIN;
  protected readonly reasonMax = RECONCILE_REASON_MAX;

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>(this.kinds[0] ?? null, Validators.required),
    groceriesOutside: new FormControl<number | null>(null),
    souvenirsOutside: new FormControl<number | null>(null),
    instalments: new FormControl('', { nonNullable: true, validators: [(control) => this.instalmentsRange(control)] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(RECONCILE_REASON_MAX)] })
  });
  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(null)), { initialValue: null });
  private readonly kind = computed(() => {
    this.values();
    return this.form.controls.kind.value as ReconcileKind | null;
  });
  protected readonly outside = computed(() => {
    const kind = this.kind();
    return kind !== null && isOutsideKind(kind);
  });
  /** The button waits for what the kind needs and a reason of the length the use case asks (E2); the server decides again. */
  protected readonly ready = computed(() => {
    this.values();
    const value = this.form.getRawValue();
    const kind = this.kind();
    if (kind === null || value.reason.trim().length < RECONCILE_REASON_MIN) return false;
    if (isOutsideKind(kind)) {
      return (
        value.groceriesOutside !== null &&
        value.souvenirsOutside !== null &&
        !this.form.controls.groceriesOutside.errors &&
        !this.form.controls.souvenirsOutside.errors
      );
    }
    return parseCount(value.instalments) !== null && !this.form.controls.instalments.errors;
  });
  /** Why "Conciliar" is disabled: the first thing missing, said beside the button (UX-1). */
  protected readonly block = computed(() => {
    if (this.ready()) return null;
    const value = this.form.getRawValue();
    const kind = this.kind();
    if (kind !== null && isOutsideKind(kind) && (value.groceriesOutside === null || value.souvenirsOutside === null)) {
      return 'sales.storeCredit.reconcile.block.amounts';
    }
    if (kind !== null && !isOutsideKind(kind) && (parseCount(value.instalments) === null || this.form.controls.instalments.errors)) {
      return 'sales.storeCredit.reconcile.block.instalments';
    }
    return 'sales.storeCredit.reconcile.block.reason';
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  private instalmentsRange(control: AbstractControl<string>): ValidationErrors | null {
    const text = control.value.trim();
    if (text === '') return null;
    const count = parseCount(text);
    return count !== null && count >= MIN_INSTALMENTS && count <= MAX_INSTALMENTS
      ? null
      : { server: { key: 'sales.storeCredit.reconcile.instalmentsRange', params: { min: MIN_INSTALMENTS, max: MAX_INSTALMENTS } } };
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving() || !this.ready()) return;
    const value = this.form.getRawValue();
    const kind = this.kind()!;
    const body = isOutsideKind(kind)
      ? { kind, groceriesOutside: value.groceriesOutside!, souvenirsOutside: value.souvenirsOutside!, reason: value.reason.trim() }
      : { kind, instalments: parseCount(value.instalments)!, reason: value.reason.trim() };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.reconcileStoreCreditSale({ path: { id: this.hold.saleId }, header: { 'If-Match': `"${this.hold.planVersion}"` } }, body)
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      if (this.refused(toApiError(error))) return;
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The refusal in words under the form; true when the dialog closed so the page reads the holds again. */
  private refused(failure: ApiError): boolean {
    switch (failure.code) {
      case 'VERSION_CONFLICT':
        // E4: another reconciliation or a new movement changed the plan; the page shows the hold as it is now.
        this.dialogRef.close({ reload: true });
        return true;
      case 'SAL_STORE_CREDIT_HOLD_INVALID': {
        const reason = String(failure.params['reason'] ?? '');
        const key = `sales.storeCredit.reconcile.refusal.${reason}`;
        this.failure.set({ key: this.translate.instant(key) === key ? errorKey(failure.code) : key, params: {} });
        return false;
      }
      default:
        if (failure.fieldErrors.length > 0) {
          for (const field of failure.fieldErrors) {
            const control = this.form.get(field.field);
            control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
            control?.markAsTouched();
          }
          this.failure.set({ key: 'sales.storeCredit.reconcile.invalid', params: {} });
          return false;
        }
        this.failure.set({ key: errorKey(failure.code), params: refusalParams(failure.params) });
        return false;
    }
  }
}
