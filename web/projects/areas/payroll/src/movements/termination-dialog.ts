import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MovementResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, fieldErrorKey, toApiError } from '@bba/core';
import { BannerComponent, ButtonComponent, ComboboxComponent, DateInputComponent, FieldComponent, KeyValueComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type ActiveFileOption, searchActiveFiles } from './employee-picker';
import { type Failure, MOVEMENT_LIMITS, movementFailure, terminationBody, terminationValuesFrom } from './movements-rules';

export interface TerminationDialogData {
  /** A draft to complete or a registered Baja to correct (UC-PRL-104); none records a new one (UC-PRL-101). */
  readonly movement?: MovementResponse | null;
  /** The employee's name when the movement already has one (its file is fixed once saved). */
  readonly employeeName?: string | null;
}

/**
 * "Registrar baja" (UC-PRL-101, BR-PRL-074): an employee among the active files, the termination date inside the open fortnight, the
 * document that supports it (3 to 100 characters) and an optional reason. It takes effect in the fortnight's run (which still pays the
 * days worked) and is authorised when Gerencia approves that run. A draft is completed or discarded, a registered Baja corrected
 * (UC-PRL-104); the employee is fixed once the movement is first saved.
 */
@Component({
  selector: 'bba-termination-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.movements.termination.' + mode + 'Title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save(false)" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{ (mode === 'correct' ? 'payroll.movements.correctIntro' : 'payroll.movements.termination.intro') | translate }}
        </p>
        @if (mode === 'correct') {
          <bba-banner tone="info">{{
            'payroll.movements.hire.revisionNote' | translate: { revision: data.movement?.revision }
          }}</bba-banner>
        }
        <div class="form-stack">
          @if (mode === 'create') {
            <bba-combobox
              data-testid="termination-employee"
              name="employeeId"
              [label]="'payroll.fields.employee' | translate"
              [hint]="'payroll.movements.termination.employeeHint' | translate"
              [control]="form.controls.employeeId"
              [options]="employees()"
              [required]="true"
              [openOnFocus]="false"
              [serverFilter]="true"
              (searchChange)="search($event)"
            />
          } @else {
            <bba-key-value [items]="[{ label: ('payroll.fields.employee' | translate), value: employeeText(), mono: false }]" />
          }
          <bba-date-input
            name="terminationDate"
            data-testid="termination-date"
            [label]="'payroll.fields.terminationDate' | translate"
            [hint]="'payroll.movements.termination.dateHint' | translate"
            [control]="form.controls.terminationDate"
          />
          <bba-field
            name="reference"
            data-testid="termination-reference"
            [label]="'payroll.movements.fields.reference' | translate"
            [hint]="'payroll.movements.termination.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="limits.reference.max"
          />
          <bba-field
            name="reason"
            data-testid="termination-reason"
            [multiline]="true"
            [label]="'payroll.movements.fields.reason' | translate"
            [hint]="'payroll.movements.termination.reasonHint' | translate"
            [control]="form.controls.reason"
            [maxLength]="limits.reason"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="termination-error">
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
            data-testid="save-termination-draft"
            [label]="'payroll.movements.saveDraft' | translate"
            [disabled]="saving()"
            (clicked)="save(true)"
          />
        }
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-termination"
          [label]="(mode === 'correct' ? 'payroll.movements.saveCorrection' : 'payroll.movements.termination.register') | translate"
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
export class TerminationDialog implements OnInit {
  protected readonly data = inject<TerminationDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<TerminationDialog, MovementResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly key = new IdempotencyKey();

  protected readonly limits = MOVEMENT_LIMITS;
  protected readonly mode: 'create' | 'complete' | 'correct' = !this.data.movement
    ? 'create'
    : this.data.movement.status === 'BORRADOR'
      ? 'complete'
      : 'correct';
  private readonly start = terminationValuesFrom(this.data.movement?.employeeId ?? null, this.data.movement?.values ?? {});
  protected readonly form = new FormGroup({
    employeeId: new FormControl<string | null>(this.start.employeeId, [Validators.required]),
    terminationDate: new FormControl(this.start.terminationDate, { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl(this.start.reference, {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(MOVEMENT_LIMITS.reference.min),
        Validators.maxLength(MOVEMENT_LIMITS.reference.max)
      ]
    }),
    reason: new FormControl(this.start.reason, { nonNullable: true, validators: [Validators.maxLength(MOVEMENT_LIMITS.reason)] })
  });
  private readonly translate = inject(TranslateService);
  protected readonly employees = signal<ActiveFileOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private searching = 0;

  ngOnInit(): void {
    if (this.mode === 'create') void this.search('');
  }

  protected employeeText(): string {
    const movement = this.data.movement;
    return [movement?.employeeCode, this.data.employeeName].filter(Boolean).join(' · ');
  }

  protected async search(q: string): Promise<void> {
    const generation = ++this.searching;
    try {
      const options = await searchActiveFiles(
        this.api,
        q,
        (frequency) => this.translate.instant(`payroll.frequency.${frequency}`) as string
      );
      if (generation === this.searching) this.employees.set(options);
    } catch (error) {
      const failure = toApiError(error);
      if (generation === this.searching) this.failure.set(movementFailure(failure.code, failure.params));
    }
  }

  /** The pay frequency of the employee chosen: the period a Baja needs open is of that frequency (GAP-PAY-02). */
  private frequencyOf(): string | null {
    const id = this.form.controls.employeeId.value;
    return this.employees().find((option) => option.value === id)?.frequency ?? null;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(draft: boolean): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    // A draft keeps what was typed: only the employee (a Baja draft holds its file) and the field bounds block it.
    const blocked = draft
      ? !this.form.controls.employeeId.value || this.form.controls.reason.invalid || this.form.controls.reference.errors?.['maxlength']
      : this.form.invalid;
    if (blocked) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const body = terminationBody(this.form.getRawValue(), draft, this.mode === 'create');
      const movement = this.data.movement
        ? await firstValueFrom(
            this.api.updateMovement(
              { path: { id: this.data.movement.id }, header: { 'If-Match': `"${this.data.movement.version}"` } },
              body
            )
          )
        : await firstValueFrom(this.api.recordTermination({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(movement);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set(
        first ? { key: fieldErrorKey(first.code), params: first.params } : movementFailure(failure.code, failure.params, this.frequencyOf())
      );
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
