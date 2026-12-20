import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { HeldCaseResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CASE_OUTCOMES, NOTE_LIMITS, type CaseOutcome } from './cases-rules';

export interface AnswerDialogData {
  readonly held: HeldCaseResponse;
}

/**
 * "Responder" (UC-PRL-077, BR-PRL-052): the accountant's outcome for a held case and the note that backs it. The API applies the outcome's
 * lines to the case and opens its round; it refuses an answerer who sent the case or made an input of the run (`PRL_MAKER_NOT_INDEPENDENT`)
 * and an outcome that does not apply (`PRL_CASE_OUTCOME_INVALID`). The case's version goes as `If-Match`. Closes with the case.
 */
@Component({
  selector: 'bba-answer-case-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.cases.answer.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro" data-testid="answer-intro">
          {{ 'payroll.cases.answer.intro' | translate: { code: held.employeeCode, run: held.runNumber } }}
        </p>
        <p class="intro" data-testid="answer-held-note">{{ 'payroll.cases.heldNote' | translate: { note: held.note } }}</p>
        @if (held.askNote) {
          <p class="intro" data-testid="answer-ask-note">{{ 'payroll.cases.askedNote' | translate: { note: held.askNote } }}</p>
        }
        <div class="form-stack">
          <bba-select
            data-testid="answer-outcome"
            [label]="'payroll.cases.answer.outcome' | translate"
            [control]="form.controls.outcome"
            [options]="outcomeOptions"
          />
          <bba-field
            data-testid="answer-note"
            name="note"
            [multiline]="true"
            [label]="'payroll.cases.answer.note' | translate"
            [hint]="'payroll.cases.noteHint' | translate"
            [control]="form.controls.note"
            [maxLength]="limits.max"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="answer-error">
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
          icon="fact_check"
          data-testid="confirm-answer"
          [label]="'payroll.cases.answer.confirm' | translate"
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
export class AnswerCaseDialog {
  private readonly data = inject<AnswerDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<AnswerCaseDialog, HeldCaseResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly translate = inject(TranslateService);

  protected readonly held = this.data.held;
  protected readonly limits = NOTE_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The version the next try sends: the one shown, or the stored one after a `412`. */
  private version = this.held.version;

  protected readonly outcomeOptions: SelectOption[] = CASE_OUTCOMES.map((outcome) => ({
    value: outcome,
    label: this.translate.instant(`payroll.cases.outcome.${outcome}`)
  }));

  protected readonly form = new FormGroup({
    outcome: new FormControl<CaseOutcome | null>(null, [Validators.required]),
    note: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.minLength(NOTE_LIMITS.min), Validators.maxLength(NOTE_LIMITS.max)]
    })
  });

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const answered = await firstValueFrom(
        this.api.answerPayrollHeldCase(
          { path: { id: this.held.id }, header: { 'If-Match': `"${this.version}"` } },
          { outcome: this.form.controls.outcome.value as CaseOutcome, note: this.form.controls.note.value.trim() }
        )
      );
      this.dialogRef.close(answered);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.cases.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        this.failure.set({ key: fieldErrorKey(failure.fieldErrors[0].code), params: failure.fieldErrors[0].params });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
