import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { HeldCaseResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, ReasonComponent, type SelectOption, SelectComponent, formatInstant } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, changedFields, conflictRows } from '../conflict/record-conflict';
import { caseFields } from '../conflict/record-fields';
import { CASE_OUTCOMES, NOTE_LIMITS, type CaseOutcome } from './cases-rules';

export interface AnswerDialogData {
  readonly held: HeldCaseResponse;
}

/**
 * "Responder" (UC-PRL-077, BR-PRL-052): the accountant's outcome for a held case and the note that backs it. The API applies the outcome's
 * lines to the case and opens its round; it refuses an answerer who sent the case or made an input of the run (`PRL_MAKER_NOT_INDEPENDENT`)
 * and an outcome that does not apply (`PRL_CASE_OUTCOME_INVALID`). The case's version goes as `If-Match`; a `412`, or a case that left
 * `CONTABILIDAD`, reads it again, lists what moved and clears the outcome, keeping the note (GEN-11). Closes with the case.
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
    ReasonComponent,
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.cases.answer.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @if (notice(); as notice) {
          <bba-conflict-notice
            [seq]="notice.seq"
            [text]="blocked()?.text ?? (rows().length > 0 ? 'payroll.conflict.decide' : 'payroll.conflict.decideSame')"
            [params]="blocked()?.params ?? {}"
            [when]="when()"
            [rows]="rows()"
            firstHeader="payroll.conflict.before"
            secondHeader="payroll.conflict.now"
          />
        }
        <p class="text-secondary intro" data-testid="answer-intro">
          {{ 'payroll.cases.answer.intro' | translate: { code: held().employeeCode, run: held().runNumber } }}
        </p>
        <p class="intro" data-testid="answer-held-note">{{ 'payroll.cases.heldNote' | translate: { note: held().note } }}</p>
        @if (held().askNote) {
          <p class="intro" data-testid="answer-ask-note">{{ 'payroll.cases.askedNote' | translate: { note: held().askNote } }}</p>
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
        <bba-reason data-testid="answer-blocked" [text]="blocked()?.reason ?? null" />
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="fact_check"
          data-testid="confirm-answer"
          [label]="'payroll.cases.answer.confirm' | translate"
          [disabled]="blocked() !== null"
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

  protected readonly limits = NOTE_LIMITS;
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;
  private readonly fields = (held: HeldCaseResponse) => caseFields(held, this.text);
  private readonly conflict = new RecordConflict(this.data.held, (held) => held.version, this.fields);
  /** The case as last read. */
  protected readonly held = computed(() => this.conflict.stored());
  protected readonly notice = this.conflict.notice;
  /** What moved since the record shown before the last refusal. */
  protected readonly rows = computed(() => {
    if (!this.notice()) return [];
    const before = this.fields(this.conflict.before());
    const now = this.fields(this.conflict.stored());
    return conflictRows(changedFields(before, now), before, now);
  });
  /** Why the case can no longer be answered, or null. */
  protected readonly blocked = computed(() => {
    const stage = this.held().stage;
    return stage === 'CONTABILIDAD'
      ? null
      : {
          text: 'payroll.conflict.caseMoved',
          params: { stage: this.text(`payroll.cases.stage.${stage}`) },
          reason: 'payroll.conflict.caseMovedReason'
        };
  });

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

  protected when(): string | null {
    const at = this.held().answeredAt;
    return at && at !== this.conflict.before().answeredAt ? formatInstant(at) : null;
  }

  private async read(): Promise<HeldCaseResponse | null> {
    const { id, employeeId, runId } = this.data.held;
    const answer = await firstValueFrom(this.api.listPayrollHeldCases({ query: { employeeId, runId, size: 100 } }));
    return answer.items.find((held) => held.id === id) ?? null;
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.blocked()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const answered = await firstValueFrom(
        this.api.answerPayrollHeldCase(
          { path: { id: this.data.held.id }, header: { 'If-Match': this.conflict.ifMatch() } },
          { outcome: this.form.controls.outcome.value as CaseOutcome, note: this.form.controls.note.value.trim() }
        )
      );
      this.dialogRef.close(answered);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' || failure.code === 'PRL_CASE_STATUS_INVALID') {
        const unread = await this.conflict.refresh(() => this.read());
        this.failure.set(unread);
        if (!unread) this.form.controls.outcome.reset(null);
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
