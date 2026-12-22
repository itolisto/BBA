import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MonthlyEntryRow } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, formatInstant, formatMoney, quantityText } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, conflictRows } from '../conflict/record-conflict';
import { entryFields, typedEntryFields } from '../conflict/record-fields';
import { ENTRY_LIMITS, entryBody } from './monthly-entry-rules';

/** The form's values for a file's row: the stored entry, or the file's standing values with none. */
function formValues(row: MonthlyEntryRow) {
  const entry = row.entry;
  return {
    hours: entry?.overtimeHours ? quantityText(entry.overtimeHours) : '',
    bonus: entry?.extraBonus ?? row.standing.extraBonus,
    productivity: entry?.productivity ?? row.standing.productivity,
    agreement: entry?.agreement ?? '',
    indicator: entry?.indicator ?? '',
    support: entry?.support ?? ''
  };
}

export interface MonthlyEntryDialogData {
  readonly periodId: string;
  readonly row: MonthlyEntryRow;
}

/**
 * "Novedades del mes" of one fixed-salary file (UC-PRL-095, BR-PRL-057): the month's overtime hours, extra bonus and productivity
 * incentive, which replace the file's standing values for this month, each with its support. Hours need the file's overtime permission and
 * productivity its own (shown disabled when the file has none); a productivity that differs from the standing one carries its agreement
 * and indicator. A new entry starts from the standing values; the entry's version goes as `If-Match`, none for the first save. A `412`
 * (or the `428` of a first save another person made meanwhile) reads the file's row again and shows what moved (GEN-11).
 */
@Component({
  selector: 'bba-monthly-entry-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    MoneyInputComponent,
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.runs.entries.dialog.title' | translate: { code: data.row.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [tone]="overwriting() ? 'warning' : 'info'"
            [text]="overwriting() ? 'payroll.conflict.changed' : 'payroll.conflict.unchanged'"
            [when]="when()"
            [rows]="rows()"
            [canUseStored]="overwriting()"
            [disabled]="saving()"
            (useStored)="useStored()"
          />
        }
        <p class="text-secondary intro" data-testid="entry-standing">
          {{
            'payroll.runs.entries.dialog.intro'
              | translate: { bonus: money(row().standing.extraBonus), productivity: money(row().standing.productivity) }
          }}
        </p>
        <div class="form-stack">
          <bba-field
            data-testid="entry-hours"
            name="overtimeHours"
            inputMode="decimal"
            [label]="'payroll.runs.entries.hours' | translate"
            [hint]="
              (row().overtimeAllowed ? 'payroll.runs.entries.dialog.hoursHint' : 'payroll.runs.entries.dialog.noOvertime') | translate
            "
            [control]="form.controls.hours"
          />
          <bba-money-input
            data-testid="entry-bonus"
            name="extraBonus"
            [label]="'payroll.runs.entries.bonus' | translate"
            [control]="form.controls.bonus"
          />
          <bba-money-input
            data-testid="entry-productivity"
            name="productivity"
            [label]="'payroll.runs.entries.productivity' | translate"
            [hint]="(row().productivityAllowed ? '' : 'payroll.runs.entries.dialog.noProductivity') | translate"
            [control]="form.controls.productivity"
          />
          <bba-field
            data-testid="entry-agreement"
            name="agreement"
            [label]="'payroll.runs.entries.agreement' | translate"
            [control]="form.controls.agreement"
            [maxLength]="limits.textMax"
          />
          <bba-field
            data-testid="entry-indicator"
            name="indicator"
            [label]="'payroll.runs.entries.indicator' | translate"
            [control]="form.controls.indicator"
            [maxLength]="limits.textMax"
          />
          <bba-field
            data-testid="entry-support"
            name="support"
            [label]="'payroll.runs.entries.support' | translate"
            [hint]="'payroll.runs.entries.dialog.supportHint' | translate"
            [control]="form.controls.support"
            [maxLength]="limits.textMax"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="entry-error">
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
          data-testid="save-entry"
          [tone]="overwriting() ? 'warn' : 'default'"
          [label]="(overwriting() ? 'payroll.conflict.overwrite' : 'payroll.runs.entries.dialog.save') | translate"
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
export class MonthlyEntryDialog {
  protected readonly data = inject<MonthlyEntryDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<MonthlyEntryDialog, boolean>>(MatDialogRef);
  private readonly api = inject(PrlApi);

  protected readonly limits = ENTRY_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly translate = inject(TranslateService);
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;

  private readonly start = formValues(this.data.row);
  protected readonly form = new FormGroup({
    hours: new FormControl(this.start.hours, { nonNullable: true }),
    bonus: new FormControl<number | null>(this.start.bonus),
    productivity: new FormControl<number | null>(this.start.productivity),
    agreement: new FormControl(this.start.agreement, { nonNullable: true }),
    indicator: new FormControl(this.start.indicator, { nonNullable: true }),
    support: new FormControl(this.start.support, { nonNullable: true })
  });

  private readonly fields = (row: MonthlyEntryRow) => entryFields(row, this.text);
  private readonly conflict = new RecordConflict(this.data.row, (row) => row.entry?.version ?? null, this.fields);
  private readonly typed = toSignal(this.form.valueChanges);
  /** The file's row as last read: what stands, what it allows and the stored entry. */
  protected readonly row = computed(() => this.conflict.stored());
  protected readonly notice = this.conflict.notice;
  protected readonly overwriting = computed(() => this.notice()?.kind === 'changed');
  protected readonly rows = computed(() => {
    this.typed();
    const notice = this.notice();
    if (!notice) return [];
    return conflictRows(notice.fields, this.fields(this.row()), typedEntryFields(this.form.getRawValue(), this.text));
  });

  constructor() {
    this.allow(this.data.row);
  }

  protected when(): string | null {
    const at = this.overwriting() ? this.row().entry?.savedAt : null;
    return at ? formatInstant(at) : null;
  }

  protected useStored(): void {
    const row = this.conflict.accept();
    this.failure.set(null);
    this.form.setValue(formValues(row));
  }

  /** The hours need the file's overtime permission and the productivity its own. */
  private allow(row: MonthlyEntryRow): void {
    const controls = this.form.controls;
    for (const [control, allowed] of [
      [controls.hours, row.overtimeAllowed],
      [controls.productivity, row.productivityAllowed],
      [controls.agreement, row.productivityAllowed],
      [controls.indicator, row.productivityAllowed]
    ] as const) {
      if (allowed) control.enable();
      else control.disable();
    }
  }

  private async read(): Promise<MonthlyEntryRow | null> {
    const answer = await firstValueFrom(this.api.listMonthlyEntries({ path: { id: this.data.periodId } }));
    return answer.items.find((row) => row.employeeId === this.data.row.employeeId) ?? null;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const controls = this.form.controls;
    const result = entryBody(
      {
        hours: controls.hours.getRawValue(),
        bonus: controls.bonus.getRawValue(),
        productivity: controls.productivity.getRawValue(),
        support: controls.support.getRawValue(),
        agreement: controls.agreement.getRawValue(),
        indicator: controls.indicator.getRawValue()
      },
      this.row()
    );
    if ('problem' in result) {
      const key = `payroll.runs.entries.dialog.problem.${result.problem}`;
      controls[result.field].setErrors({ server: { key, params: {} } });
      controls[result.field].markAsTouched();
      this.failure.set({ key, params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.saveMonthlyEntry(
          {
            path: { id: this.data.periodId, employeeId: this.data.row.employeeId },
            header: { 'If-Match': this.conflict.ifMatch() }
          },
          result.body
        )
      );
      this.dialogRef.close(true);
    } catch (error) {
      const failure = toApiError(error);
      // `428`: there was no entry to name, and another person has saved one since.
      if (failure.code === 'VERSION_CONFLICT' || failure.code === 'VERSION_REQUIRED') {
        this.failure.set(await this.conflict.refresh(() => this.read()));
        this.allow(this.row());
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
