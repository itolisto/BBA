import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import { CHANGE_LIMITS, DOCUMENT_KINDS, needsEnd, spanDays } from './changes-rules';

export interface DocumentDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Registrar documento" (UC-PRL-056, BR-PRL-047): a contract, a paid leave, an unpaid absence or a suspension, with its dates and the
 * paper's reference. The days are the span's calendar days, shown here and computed by the API (never typed). Another person approves it
 * (UC-PRL-058). `dateTo` is asked in every kind but a contract. One `Idempotency-Key` per intention.
 */
@Component({
  selector: 'bba-document-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    DateInputComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.documents.dialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.documents.dialog.intro' | translate }}</p>
        <div class="form-stack">
          <bba-select
            data-testid="document-kind"
            [label]="'payroll.documents.dialog.kind' | translate"
            [control]="form.controls.kind"
            [options]="kindOptions"
          />
          <bba-date-input
            data-testid="document-from"
            name="dateFrom"
            [label]="'payroll.documents.dialog.dateFrom' | translate"
            [control]="form.controls.dateFrom"
            [min]="file.hireDate"
          />
          @if (askEnd()) {
            <bba-date-input
              data-testid="document-to"
              name="dateTo"
              [label]="'payroll.documents.dialog.dateTo' | translate"
              [control]="form.controls.dateTo"
              [min]="form.controls.dateFrom.value || null"
            />
            @if (days() !== null) {
              <p class="text-secondary" data-testid="document-days">{{ 'payroll.documents.dialog.days' | translate: { days: days() } }}</p>
            }
          }
          <bba-field
            name="reference"
            data-testid="document-reference"
            [label]="'payroll.documents.dialog.reference' | translate"
            [hint]="'payroll.documents.dialog.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="limits.reference.max"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="document-error">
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
          data-testid="save-document"
          [label]="'payroll.dialog.save' | translate"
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
export class DocumentDialog {
  private readonly data = inject<DocumentDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<DocumentDialog, StaffDocumentResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly file = this.data.file;
  protected readonly limits = CHANGE_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly kindOptions: SelectOption[] = DOCUMENT_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.documents.kind.${kind}`) as string
  }));

  protected readonly form = new FormGroup({
    kind: new FormControl<string | null>('AUSENCIA_SIN_GOCE', { validators: [Validators.required] }),
    dateFrom: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    dateTo: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(CHANGE_LIMITS.reference.min),
        Validators.maxLength(CHANGE_LIMITS.reference.max)
      ]
    })
  });

  private readonly values = toSignal(this.form.valueChanges.pipe(startWith(this.form.getRawValue())), {
    initialValue: this.form.getRawValue()
  });
  protected readonly askEnd = computed(() => needsEnd(this.values().kind ?? ''));
  protected readonly days = computed(() => (this.askEnd() ? spanDays(this.values().dateFrom, this.values().dateTo) : null));

  constructor() {
    this.form.controls.kind.valueChanges.pipe(startWith(this.form.controls.kind.value)).subscribe((kind) => {
      const to = this.form.controls.dateTo;
      to.setValidators(needsEnd(kind ?? '') ? [Validators.required] : []);
      to.updateValueAndValidity({ emitEvent: false });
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
    const ask = needsEnd(v.kind ?? '');
    const span = spanDays(v.dateFrom, ask ? v.dateTo : v.dateFrom);
    if (span === null || span > CHANGE_LIMITS.maxSpanDays) {
      this.failure.set({ key: 'payroll.documents.errors.span', params: { max: CHANGE_LIMITS.maxSpanDays } });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const document = await firstValueFrom(
        this.api.recordStaffDocument(
          { path: { id: this.file.id }, header: { 'Idempotency-Key': this.key.current() } },
          {
            kind: v.kind as StaffDocumentResponse['kind'],
            dateFrom: v.dateFrom,
            ...(ask ? { dateTo: v.dateTo } : {}),
            reference: v.reference.trim()
          }
        )
      );
      this.dialogRef.close(document);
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
}
