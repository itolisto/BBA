import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollInstalmentItem } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MAX_INSTALMENTS, MIN_INSTALMENTS, canMoveFirstPeriod, isPeriodEnd } from './instalment-rules';

/** The plan as saved, or `stale`: another person changed it first, so the page reads the list again (the version here is old). */
export interface PlanDialogResult {
  readonly saved?: PayrollInstalmentItem;
  readonly stale?: true;
}

/**
 * "Cambiar plan" (UC-SAL-048, `customer.approve`, BR-PRL-034, BR-PRL-014): the number of instalments of an associate's credit sale (5
 * to 24) and, while nothing is deducted, the first pay period. The `If-Match` is the plan's own version (the row's `version`): the sale
 * itself does not change with its plan, so the interceptor's version of the sale is never the one to send.
 */
@Component({
  selector: 'bba-plan-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'sales.payroll.plan.title' | translate: { sale: item.sale.number } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field
            data-testid="plan-instalments"
            inputMode="numeric"
            [label]="'sales.payroll.plan.instalments' | translate"
            [hint]="'sales.payroll.plan.instalmentsHint' | translate: { min: min, max: max }"
            [control]="instalments"
            name="instalments"
          />
          @if (movable) {
            <bba-date-input
              data-testid="plan-first-period"
              [label]="'sales.payroll.plan.firstPeriod' | translate"
              [hint]="'sales.payroll.plan.firstPeriodHint' | translate"
              [control]="firstPeriodEnd"
              name="firstPeriodEnd"
            />
          } @else {
            <p class="text-secondary note" data-testid="plan-first-fixed">{{ 'sales.payroll.plan.firstFixed' | translate }}</p>
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="plan-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.payroll.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-plan"
          [label]="'sales.payroll.plan.save' | translate"
          [loading]="saving()"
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
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class PlanDialog {
  private readonly dialogRef = inject<MatDialogRef<PlanDialog, PlanDialogResult>>(MatDialogRef);
  private readonly api = inject(SalApi);
  protected item = inject<PayrollInstalmentItem>(MAT_DIALOG_DATA);

  protected readonly min = MIN_INSTALMENTS;
  protected readonly max = MAX_INSTALMENTS;
  protected readonly movable = canMoveFirstPeriod(this.item);
  protected readonly instalments = new FormControl(String(this.item.plan.instalments), {
    nonNullable: true,
    validators: [Validators.required, Validators.pattern(/^\d{1,2}$/)]
  });
  protected readonly firstPeriodEnd = new FormControl(this.item.plan.firstPeriodEnd, { nonNullable: true });
  protected readonly form = new FormGroup({ instalments: this.instalments, firstPeriodEnd: this.firstPeriodEnd });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.instalments.markAsTouched();
    if (this.instalments.invalid) return;
    const count = Number(this.instalments.value);
    if (count < MIN_INSTALMENTS || count > MAX_INSTALMENTS) {
      this.failure.set({ key: 'sales.payroll.plan.range', params: { min: MIN_INSTALMENTS, max: MAX_INSTALMENTS } });
      return;
    }
    if (this.movable && !isPeriodEnd(this.firstPeriodEnd.value)) {
      this.failure.set({ key: 'sales.payroll.plan.notPeriodEnd', params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const body = this.movable ? { instalments: count, firstPeriodEnd: this.firstPeriodEnd.value } : { instalments: count };
      const saved = await firstValueFrom(
        this.api.setSalePayrollPlan({ path: { id: this.item.sale.id }, header: { 'If-Match': `"${this.item.version}"` } }, body)
      );
      this.dialogRef.close({ saved });
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.disableClose = false;
        this.dialogRef.close({ stale: true });
        return;
      } else if (failure.code === 'SAL_PAYROLL_PLAN_INVALID') {
        this.failure.set({ key: 'sales.payroll.plan.range', params: { min: MIN_INSTALMENTS, max: MAX_INSTALMENTS } });
      } else if (failure.fieldErrors.length > 0) {
        const field = failure.fieldErrors[0];
        this.instalments.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
