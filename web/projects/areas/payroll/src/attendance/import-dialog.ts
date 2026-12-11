import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FileUploadComponent, decodeBytes, detectDelimiter, formatCount, parseCsv, sha256Hex } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ATTENDANCE_LIMITS, type AttendanceRowInput, type CsvProblem, attendanceRows, requestBytes } from './attendance-rules';

export interface ImportDialogData {
  readonly period: PayrollPeriodResponse;
}

type Chosen =
  | { kind: 'none' }
  | { kind: 'problem'; key: string; params: Record<string, unknown> }
  | { kind: 'rows'; name: string; sha256: string; rows: AttendanceRowInput[]; lines: number[]; problems: CsvProblem[] };

/** The problems listed under the file; the rest are counted. */
const SHOWN = 20;

/**
 * "Importar asistencia" (UC-PRL-011): the attendance app's CSV read in the browser (its header names the columns; d-06 a), each line
 * checked, the file hashed, and the rows sent at once. A line that cannot be read keeps the file from being sent; the API's refusal
 * (`PRL_ATTENDANCE_ROW_INVALID`) lists every row and its issue. Nothing is stored unless every row is taken.
 */
@Component({
  selector: 'bba-attendance-import-dialog',
  imports: [MatDialogTitle, MatDialogContent, MatDialogActions, MatIcon, ButtonComponent, FileUploadComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.attendance.importDialog.title' | translate }}</h2>
    <mat-dialog-content>
      <p class="text-secondary intro">{{ 'payroll.attendance.importDialog.intro' | translate }}</p>
      <bba-file-upload
        data-testid="attendance-file"
        accept=".csv,text/csv"
        [extensions]="['csv']"
        [maxBytes]="10 * 1024 * 1024"
        [label]="'payroll.attendance.importDialog.file' | translate"
        [hint]="'payroll.attendance.importDialog.hint' | translate"
        (fileChange)="fileChosen($event)"
      />
      @switch (chosen().kind) {
        @case ('problem') {
          <p class="form-error" role="alert" data-testid="import-problem">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ $any(chosen()).key | translate: $any(chosen()).params }}</span>
          </p>
        }
        @case ('rows') {
          <p data-testid="import-summary">
            {{ 'payroll.attendance.importDialog.summary' | translate: { count: count($any(chosen()).rows.length) } }}
          </p>
          @if ($any(chosen()).problems.length > 0) {
            <ul class="problems" data-testid="import-lines">
              @for (problem of $any(chosen()).problems.slice(0, shown); track $index) {
                <li>
                  {{
                    'payroll.attendance.importDialog.lineProblem'
                      | translate: { line: problem.line, column: ('payroll.attendance.column.' + problem.column | translate) }
                  }}
                </li>
              }
            </ul>
            @if ($any(chosen()).problems.length > shown) {
              <p class="text-secondary">
                {{ 'payroll.attendance.importDialog.more' | translate: { count: $any(chosen()).problems.length - shown } }}
              </p>
            }
          }
        }
      }
      @if (refused().length > 0) {
        <ul class="problems" data-testid="import-refused">
          @for (problem of refused().slice(0, shown); track $index) {
            <li>{{ 'payroll.attendance.importDialog.rowProblem' | translate: problem }}</li>
          }
        </ul>
      }
      @if (failure(); as failure) {
        <div class="form-error" role="alert" data-testid="import-error">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failure.key | translate: failure.params }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
      <bba-button
        variant="filled"
        icon="upload"
        data-testid="send-attendance"
        [label]="'payroll.attendance.importDialog.send' | translate"
        [disabled]="!sendable()"
        [loading]="saving()"
        (clicked)="send()"
      />
    </mat-dialog-actions>
  `,
  styles: `
    .intro {
      margin: 0 0 var(--space-3);
    }
    .problems {
      margin: var(--space-2) 0 0;
      padding-inline-start: var(--space-5);
      color: var(--danger);
    }
  `
})
export class ImportDialog {
  private readonly data = inject<ImportDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ImportDialog, boolean>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);
  private key = new IdempotencyKey();

  protected readonly shown = SHOWN;
  protected readonly chosen = signal<Chosen>({ kind: 'none' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The API's `{row, issue}` problems, as the file's line of the row and the issue's text. */
  protected readonly refused = signal<{ line: number; issue: string }[]>([]);

  protected sendable(): boolean {
    const chosen = this.chosen();
    return chosen.kind === 'rows' && chosen.problems.length === 0 && chosen.rows.length > 0 && !this.saving();
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async fileChosen(file: File): Promise<void> {
    this.failure.set(null);
    this.refused.set([]);
    this.key = new IdempotencyKey();
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const text = decodeBytes(bytes);
      const read = attendanceRows(parseCsv(text, detectDelimiter(text)));
      if (read.missing.length > 0) {
        const columns = read.missing.map((column) => this.translate.instant(`payroll.attendance.column.${column}`)).join(', ');
        this.chosen.set({ kind: 'problem', key: 'payroll.attendance.importDialog.missing', params: { columns } });
      } else if (read.rows.length === 0 && read.problems.length === 0) {
        this.chosen.set({ kind: 'problem', key: 'payroll.attendance.importDialog.empty', params: {} });
      } else if (read.rows.length + read.problems.length > ATTENDANCE_LIMITS.rows) {
        this.chosen.set({
          kind: 'problem',
          key: 'payroll.attendance.importDialog.tooMany',
          params: { max: formatCount(ATTENDANCE_LIMITS.rows) }
        });
      } else if (requestBytes(file.name, read.rows) > ATTENDANCE_LIMITS.bytes) {
        this.chosen.set({ kind: 'problem', key: 'payroll.attendance.importDialog.tooLarge', params: {} });
      } else {
        this.chosen.set({
          kind: 'rows',
          name: file.name,
          sha256: await sha256Hex(bytes),
          rows: read.rows,
          lines: read.lines,
          problems: read.problems
        });
      }
    } catch {
      this.chosen.set({ kind: 'problem', key: 'payroll.attendance.importDialog.unreadable', params: {} });
    }
  }

  protected async send(): Promise<void> {
    const chosen = this.chosen();
    if (!this.sendable() || chosen.kind !== 'rows') return;
    this.saving.set(true);
    this.failure.set(null);
    this.refused.set([]);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.importPayrollAttendance(
          { path: { id: this.data.period.id }, header: { 'Idempotency-Key': this.key.current() } },
          {
            fileName: chosen.name.replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ').slice(0, ATTENDANCE_LIMITS.reason),
            fileSha256: chosen.sha256,
            rows: chosen.rows
          }
        )
      );
      this.dialogRef.close(true);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.code === 'PRL_ATTENDANCE_ROW_INVALID') {
        const rows = (failure.params['rows'] as { row: number; issue: string }[] | undefined) ?? [];
        this.refused.set(
          rows.map((problem) => ({
            line: chosen.lines[problem.row] ?? problem.row + 2,
            issue: this.translate.instant(`payroll.attendance.issue.${problem.issue}`)
          }))
        );
        this.failure.set({ key: 'payroll.attendance.importDialog.refused', params: { count: rows.length } });
      } else if (failure.fieldErrors.length > 0) {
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
