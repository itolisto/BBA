import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MovementResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, ConfirmDialogService } from '@bba/ui';
import { NO_DIMENSIONS, type DimensionOptions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { HireFields } from './hire-fields';
import { buildHireForm, draftBlockers } from './hire-form';
import { EMPTY_HIRE, type Failure, hireBody, hireValuesFrom, movementFailure } from './movements-rules';

export interface HireDialogData {
  /** A draft to complete or a registered Alta to correct (UC-PRL-104); none records a new one (UC-PRL-100). */
  readonly movement?: MovementResponse | null;
}

/**
 * "Registrar alta" (UC-PRL-100) and its completion and correction (UC-PRL-104): the Alta's four groups in one form, V338's. "Guardar
 * borrador" saves the typed values unvalidated (a draft is completed or discarded); the main button registers the person, opens the
 * file "Alta registrada" and takes effect in the fortnight's run, authorised when Gerencia approves it. A registered Alta is corrected
 * (a new revision, BR-PRL-078); the account number is typed whole when the file shows it masked. One `Idempotency-Key` per intention.
 */
@Component({
  selector: 'bba-hire-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    HireFields,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.movements.hire.' + mode + 'Title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save(false)" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{ (mode === 'correct' ? 'payroll.movements.correctIntro' : 'payroll.movements.hire.intro') | translate }}
        </p>
        @if (mode === 'correct') {
          <bba-banner tone="info" data-testid="hire-revision">{{
            'payroll.movements.hire.revisionNote' | translate: { revision: data.movement?.revision }
          }}</bba-banner>
        }
        <bba-hire-fields
          [form]="form"
          [dimensions]="dimensions()"
          [fixedSalary]="fixedSalary()"
          [transfer]="transfer()"
          [licenceYes]="licenceYes()"
          [employerAsked]="employerAsked()"
          [employerNumber]="employerNumber()"
          [maskedAccount]="maskedAccount"
        />
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="hire-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        @if (mode !== 'correct') {
          <bba-button
            variant="outlined"
            data-testid="save-hire-draft"
            [label]="'payroll.movements.saveDraft' | translate"
            [disabled]="saving()"
            (clicked)="save(true)"
          />
        }
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-hire"
          [label]="(mode === 'correct' ? 'payroll.movements.saveCorrection' : 'payroll.movements.hire.register') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .intro {
      margin: 0 0 var(--space-3);
    }
  `
})
export class HireDialog implements OnInit {
  protected readonly data = inject<HireDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<HireDialog, MovementResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly dim = inject(DimApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly key = new IdempotencyKey();

  protected readonly mode: 'create' | 'complete' | 'correct' = !this.data.movement
    ? 'create'
    : this.data.movement.status === 'BORRADOR'
      ? 'complete'
      : 'correct';
  private readonly read = hireValuesFrom(this.data.movement?.values ?? {});
  protected readonly maskedAccount = this.read.maskedAccount;
  protected readonly form = buildHireForm(this.data.movement ? this.read.values : EMPTY_HIRE);
  protected readonly saving = signal(false);

  protected readonly failure = signal<Failure | null>(null);
  protected readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);
  /** The settings' employer IGSS number: `undefined` until read, `null` when they hold none (then each Alta carries one). */
  private readonly settingsNumber = signal<string | null | undefined>(undefined);
  protected readonly employerAsked = computed(() => this.settingsNumber() === null);
  protected readonly employerNumber = computed(() => this.settingsNumber() ?? null);

  private readonly scheme = toSignal(this.form.controls.scheme.valueChanges.pipe(startWith(this.form.controls.scheme.value)));
  private readonly payment = toSignal(
    this.form.controls.paymentMethod.valueChanges.pipe(startWith(this.form.controls.paymentMethod.value))
  );
  private readonly licence = toSignal(
    this.form.controls.licenceStatus.valueChanges.pipe(startWith(this.form.controls.licenceStatus.value))
  );
  protected readonly fixedSalary = computed(() => this.scheme() === 'SALARIO_FIJO');
  protected readonly transfer = computed(() => this.payment() !== 'CHEQUE');
  protected readonly licenceYes = computed(() => this.licence() === 'SI');

  constructor() {
    // The number a pending Alta proposed (settings still empty) is the movement's own column, not one of its `values`.
    if (this.data.movement?.employerIgssNumber) this.form.controls.employerIgssNumber.setValue(this.data.movement.employerIgssNumber);
    this.form.controls.scheme.valueChanges.subscribe((scheme) => {
      // A guard's rest days come from the attendance file; `MENSUAL_ANTICIPO` is a fixed salary's (UC-PRL-100).
      if (scheme !== 'SALARIO_FIJO') {
        this.form.controls.restWeekday.setValue(null);
        if (this.form.controls.frequency.value === 'MENSUAL_ANTICIPO') this.form.controls.frequency.setValue(null);
      }
    });
    this.form.controls.paymentMethod.valueChanges.pipe(startWith(this.form.controls.paymentMethod.value)).subscribe((method) => {
      for (const control of [this.form.controls.bankName, this.form.controls.bankAccountType, this.form.controls.bankAccountNumber]) {
        if (method === 'CHEQUE') control.removeValidators(Validators.required);
        else control.addValidators(Validators.required);
        control.updateValueAndValidity({ emitEvent: false });
      }
    });
  }

  ngOnInit(): void {
    void this.loadChoices();
  }

  protected async cancel(): Promise<void> {
    if (this.saving()) return;
    if (this.form.dirty) {
      const discard = await firstValueFrom(
        this.confirm.confirm({
          title: 'payroll.movements.discardChanges.title',
          message: 'payroll.movements.discardChanges.message',
          tone: 'warn',
          confirmLabel: 'payroll.movements.discardChanges.confirm'
        })
      );
      if (!discard) return;
    }
    this.dialogRef.close();
  }

  protected async save(draft: boolean): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (draft ? draftBlockers(this.form) : this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const body = hireBody(this.form.getRawValue(), draft);
      const movement = this.data.movement
        ? await firstValueFrom(
            this.api.updateMovement(
              { path: { id: this.data.movement.id }, header: { 'If-Match': `"${this.data.movement.version}"` } },
              body
            )
          )
        : await firstValueFrom(this.api.recordHire({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(movement);
    } catch (error) {
      this.refused(error);
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private refused(error: unknown): void {
    const failure = toApiError(error);
    if (failure.code === 'VERSION_CONFLICT') {
      this.dialogRef.close('conflict');
      return;
    }
    if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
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
    const shown = movementFailure(failure.code, failure.params, this.form.controls.frequency.value);
    if (shown.field) {
      const control = this.form.get(shown.field);
      control?.setErrors({ server: { key: shown.key, params: shown.params } });
      control?.markAsTouched();
    }
    this.failure.set(shown);
  }

  /** The active dimension values and the settings' employer number, read once. A failed read leaves the choices empty and says so. */
  private async loadChoices(): Promise<void> {
    try {
      const [dimensions, settings] = await Promise.all([loadDimensionOptions(this.dim), firstValueFrom(this.api.getPayrollSettings())]);
      this.dimensions.set(dimensions);
      const held = settings.employerIgssNumber ?? null;
      this.settingsNumber.set(held);
      const employer = this.form.controls.employerIgssNumber;
      if (held === null) employer.addValidators(Validators.required);
      employer.updateValueAndValidity({ emitEvent: false });
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set(movementFailure(failure.code, failure.params));
    }
  }
}
