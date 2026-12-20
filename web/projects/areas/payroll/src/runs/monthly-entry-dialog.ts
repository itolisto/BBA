import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MonthlyEntryRow } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, MoneyInputComponent, formatMoney, quantityText } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ENTRY_LIMITS, entryBody } from './monthly-entry-rules';

export interface MonthlyEntryDialogData {
  readonly periodId: string;
  readonly row: MonthlyEntryRow;
}

/**
 * "Novedades del mes" of one fixed-salary file (UC-PRL-095, BR-PRL-057): the month's overtime hours, extra bonus and productivity
 * incentive, which replace the file's standing values for this month, each with its support. Hours need the file's overtime permission and
 * productivity its own (shown disabled when the file has none); a productivity that differs from the standing one carries its agreement
 * and indicator. A new entry starts from the standing values; the entry's version goes as `If-Match`, none for the first save.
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.runs.entries.dialog.title' | translate: { code: data.row.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="entry-standing">
          {{
            'payroll.runs.entries.dialog.intro'
              | translate: { bonus: money(data.row.standing.extraBonus), productivity: money(data.row.standing.productivity) }
          }}
        </p>
        <div class="form-stack">
          <bba-field
            data-testid="entry-hours"
            name="overtimeHours"
            inputMode="decimal"
            [label]="'payroll.runs.entries.hours' | translate"
            [hint]="
              (data.row.overtimeAllowed ? 'payroll.runs.entries.dialog.hoursHint' : 'payroll.runs.entries.dialog.noOvertime') | translate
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
            [hint]="(data.row.productivityAllowed ? '' : 'payroll.runs.entries.dialog.noProductivity') | translate"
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
          [label]="'payroll.runs.entries.dialog.save' | translate"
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
  private version = this.data.row.entry?.version ?? null;

  protected readonly form = new FormGroup({
    hours: new FormControl(this.start(this.data.row.entry?.overtimeHours, quantityText), { nonNullable: true }),
    bonus: new FormControl<number | null>(this.data.row.entry?.extraBonus ?? this.data.row.standing.extraBonus),
    productivity: new FormControl<number | null>(this.data.row.entry?.productivity ?? this.data.row.standing.productivity),
    agreement: new FormControl(this.data.row.entry?.agreement ?? '', { nonNullable: true }),
    indicator: new FormControl(this.data.row.entry?.indicator ?? '', { nonNullable: true }),
    support: new FormControl(this.data.row.entry?.support ?? '', { nonNullable: true })
  });

  constructor() {
    if (!this.data.row.overtimeAllowed) this.form.controls.hours.disable();
    if (!this.data.row.productivityAllowed) {
      this.form.controls.productivity.disable();
      this.form.controls.agreement.disable();
      this.form.controls.indicator.disable();
    }
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  private start(value: number | undefined, text: (value: number) => string): string {
    return value ? text(value) : '';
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
      this.data.row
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
            header: { 'If-Match': this.version === null ? '' : `"${this.version}"` }
          },
          result.body
        )
      );
      this.dialogRef.close(true);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.dialog.conflict', params: {} });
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
