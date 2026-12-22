import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { AttendanceRowItem, PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, formatDate, quantityText } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, conflictRows } from '../conflict/record-conflict';
import { correctionPatch, rowFields, typedRow } from '../conflict/record-fields';
import { ATTENDANCE_LIMITS, hhmm, hoursToThousandths } from './attendance-rules';

export interface CorrectDialogData {
  readonly period: PayrollPeriodResponse;
  readonly row: AttendanceRowItem;
}

/**
 * "Corregir" (UC-PRL-013): one attendance row's hours, mark, kind, times or rest day, with the reason the change needs (BR-PRL-023).
 * Only what changed is sent (a merge patch); the row's version goes as `If-Match`, and a `412` reads the row again and shows what moved
 * (GEN-11): the patch is then taken against that row. An absence carries no hours, so marking one sets
 * them to 0. The API refuses a shift on a post the guard did not hold that day, and a second row of the same kind (`DUPLICATE`).
 */
@Component({
  selector: 'bba-attendance-correct-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.attendance.correctDialog.title' | translate: { code: row.employeeCode, date: date(row.date) } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [tone]="overwriting() ? 'warning' : 'info'"
            [text]="overwriting() ? 'payroll.conflict.changed' : 'payroll.conflict.unchanged'"
            [rows]="rows()"
            [canUseStored]="overwriting()"
            [disabled]="saving()"
            (useStored)="useStored()"
          />
        }
        <div class="form-stack">
          <bba-select
            data-testid="correct-status"
            [label]="'payroll.attendance.correctDialog.status' | translate"
            [control]="form.controls.status"
            [options]="statuses"
          />
          <bba-select
            data-testid="correct-kind"
            [label]="'payroll.attendance.kindColumn' | translate"
            [control]="form.controls.kind"
            [options]="kinds"
          />
          <bba-field
            data-testid="correct-hours"
            name="hours"
            inputMode="decimal"
            [label]="'payroll.attendance.hours' | translate"
            [control]="form.controls.hours"
          />
          <div class="times">
            <bba-field
              data-testid="correct-start"
              name="start"
              [label]="'payroll.attendance.column.start' | translate"
              [control]="form.controls.start"
            />
            <bba-field
              data-testid="correct-end"
              name="end"
              [label]="'payroll.attendance.column.end' | translate"
              [control]="form.controls.end"
            />
          </div>
          <bba-field
            data-testid="correct-reason"
            name="reason"
            [label]="'payroll.attendance.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="limits.reason"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="correct-error">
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
          data-testid="save-correction"
          [tone]="overwriting() ? 'warn' : 'default'"
          [label]="(overwriting() ? 'payroll.conflict.overwrite' : 'payroll.attendance.correctDialog.save') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .times {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
    }
  `
})
export class CorrectDialog {
  private readonly data = inject<CorrectDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CorrectDialog, boolean>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;

  protected readonly row = this.data.row;
  protected readonly limits = ATTENDANCE_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly statuses: SelectOption[] = ['PRESENTE', 'AUSENCIA'].map((value) => ({
    value,
    label: this.translate.instant(`payroll.attendance.rowStatus.${value}`)
  }));
  protected readonly kinds: SelectOption[] = ['TURNO', 'RELEVO'].map((value) => ({
    value,
    label: this.translate.instant(`payroll.attendance.rowKind.${value}`)
  }));

  protected readonly form = new FormGroup({
    status: new FormControl<string | null>(this.row.status, [Validators.required]),
    kind: new FormControl<string | null>(this.row.kind, [Validators.required]),
    hours: new FormControl(quantityText(this.row.hours), { nonNullable: true, validators: [Validators.required] }),
    start: new FormControl(this.row.start ?? '', { nonNullable: true }),
    end: new FormControl(this.row.end ?? '', { nonNullable: true }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(ATTENDANCE_LIMITS.reason)] })
  });

  private readonly fields = (row: AttendanceRowItem) => rowFields(row, this.text);
  private readonly conflict = new RecordConflict(this.row, (row) => row.version, this.fields);
  private readonly typed = toSignal(this.form.valueChanges);
  protected readonly notice = this.conflict.notice;
  protected readonly overwriting = computed(() => this.notice()?.kind === 'changed');
  protected readonly rows = computed(() => {
    this.typed();
    const notice = this.notice();
    if (!notice) return [];
    const stored = this.conflict.stored();
    return conflictRows(notice.fields, this.fields(stored), rowFields(typedRow(this.form.getRawValue(), stored), this.text));
  });

  protected useStored(): void {
    const row = this.conflict.accept();
    this.failure.set(null);
    this.form.patchValue({
      status: row.status,
      kind: row.kind,
      hours: quantityText(row.hours),
      start: row.start ?? '',
      end: row.end ?? ''
    });
  }

  private async read(): Promise<AttendanceRowItem | null> {
    const answer = await firstValueFrom(
      this.api.getPayrollAttendance({ path: { id: this.data.period.id }, query: { employeeId: this.row.fileId } })
    );
    return answer.rows.find((row) => row.id === this.row.id) ?? null;
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const v = this.form.getRawValue();
    const absent = v.status === 'AUSENCIA';
    const hours = absent ? 0 : hoursToThousandths(v.hours.trim());
    const start = hhmm(v.start.trim());
    const end = hhmm(v.end.trim());
    if (hours === null || hours > ATTENDANCE_LIMITS.hours)
      this.form.controls.hours.setErrors({ server: { key: 'payroll.attendance.correctDialog.hoursInvalid' } });
    if (start === undefined) this.form.controls.start.setErrors({ server: { key: 'payroll.attendance.correctDialog.timeInvalid' } });
    if (end === undefined) this.form.controls.end.setErrors({ server: { key: 'payroll.attendance.correctDialog.timeInvalid' } });
    if (this.form.invalid || !v.reason.trim()) return;
    const stored = this.conflict.stored();
    const patch = correctionPatch(typedRow(v, stored), stored, v.reason.trim());
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.correctPayrollAttendanceRow(
          { path: { id: this.data.period.id, rowId: this.row.id }, header: { 'If-Match': this.conflict.ifMatch() } },
          patch as never
        )
      );
      this.dialogRef.close(true);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.failure.set(await this.conflict.refresh(() => this.read()));
      } else if (failure.code === 'PRL_ATTENDANCE_ROW_INVALID') {
        const issue = ((failure.params['rows'] as { issue: string }[] | undefined) ?? [])[0]?.issue ?? '';
        this.failure.set({ key: `payroll.attendance.issue.${issue}`, params: {} });
      } else if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.form.get(first.field)?.setErrors({ server: { key: fieldErrorKey(first.code), params: first.params } });
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
