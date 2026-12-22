import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  ReasonComponent,
  formatInstant,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ConflictNotice } from '../conflict/conflict-notice';
import { RecordConflict, changedFields, conflictRows } from '../conflict/record-conflict';
import { fileFields } from '../conflict/record-fields';

export interface PostDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Asignar puesto" (UC-PRL-008; BR-PRL-022): a guard's post from a date, picked among the posts (`PUESTO` lines) of the service
 * contracts in force on that date (UC-CLI-025, with `customer.read`). The open assignment ends the day before. The version shown
 * goes as `If-Match`; a `412` reads the file again, lists what moved and clears the chosen post, which the person picks again
 * (GEN-11). Closes with the file as it stands after.
 */
@Component({
  selector: 'bba-post-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    DateInputComponent,
    ReasonComponent,
    ConflictNotice,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.post.title' | translate }}</h2>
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
        <p class="text-secondary intro">{{ 'payroll.post.intro' | translate }}</p>
        <div class="form-stack">
          <bba-date-input
            data-testid="post-from"
            name="validFrom"
            [label]="'payroll.post.validFrom' | translate"
            [control]="form.controls.validFrom"
            [min]="file().hireDate"
          />
          <bba-combobox
            data-testid="post-line"
            name="contractLineId"
            [label]="'payroll.post.line' | translate"
            [control]="form.controls.contractLineId"
            [options]="posts()"
          />
          @if (loaded() && posts().length === 0) {
            <p class="text-secondary" data-testid="post-none">{{ 'payroll.post.none' | translate }}</p>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="post-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="post-blocked" [text]="blocked()?.reason ?? null" />
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-post"
          [label]="'payroll.post.save' | translate"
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
export class PostDialog {
  private readonly data = inject<PostDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<PostDialog, LabourFileResponse>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly cli = inject(CliApi);

  protected readonly posts = signal<readonly ComboOption[]>([]);
  protected readonly loaded = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private readonly translate = inject(TranslateService);
  private readonly text = (key: string, params?: Record<string, unknown>) => this.translate.instant(key, params) as string;
  private readonly fields = (file: LabourFileResponse) => fileFields(file, this.text);
  private readonly conflict = new RecordConflict(this.data.file, (file) => file.version, this.fields);
  /** The file as last read. */
  protected readonly file = computed(() => this.conflict.stored());
  protected readonly notice = this.conflict.notice;
  /** What moved since the record shown before the last refusal. */
  protected readonly rows = computed(() => {
    if (!this.notice()) return [];
    const before = this.fields(this.conflict.before());
    const now = this.fields(this.conflict.stored());
    return conflictRows(changedFields(before, now), before, now);
  });
  /** Why the file no longer takes a post, or null (UC-PRL-008). */
  protected readonly blocked = computed(() => {
    const { status, scheme } = this.file();
    if (status !== 'ACTIVO' && status !== 'ALTA_REGISTRADA') {
      return {
        text: 'payroll.conflict.inactive',
        params: { status: this.text(`payroll.status.${status}`) },
        reason: 'payroll.conflict.inactiveReason'
      };
    }
    return scheme === 'TURNOS' ? null : { text: 'payroll.conflict.notGuard', params: {}, reason: 'payroll.conflict.notGuardReason' };
  });

  protected readonly form = new FormGroup({
    validFrom: new FormControl(todayInGuatemala(), { nonNullable: true, validators: [Validators.required] }),
    contractLineId: new FormControl<string | null>(null, [Validators.required])
  });

  constructor() {
    void this.loadPosts(this.form.controls.validFrom.value);
    this.form.controls.validFrom.valueChanges.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((date) => {
      if (/^\d{4}-\d{2}-\d{2}$/.test(date)) void this.loadPosts(date);
    });
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected when(): string | null {
    return formatInstant(this.file().updatedAt);
  }

  private read(): Promise<LabourFileResponse> {
    return firstValueFrom(this.api.getLabourFile({ path: { id: this.data.file.id } }));
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.blocked()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.assignLabourFilePost(
          { path: { id: this.data.file.id }, header: { 'If-Match': this.conflict.ifMatch() } },
          { contractLineId: v.contractLineId!, validFrom: v.validFrom }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' || failure.code === 'PRL_EMPLOYEE_NOT_ACTIVE') {
        const unread = await this.conflict.refresh(() => this.read());
        this.failure.set(unread);
        if (!unread) this.form.controls.contractLineId.reset(null);
      } else if (failure.fieldErrors.length > 0) {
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

  /** The posts in force on [date]: one option per `PUESTO` line, labelled by customer, contract and line. */
  private async loadPosts(date: string): Promise<void> {
    try {
      const page = await firstValueFrom(this.cli.listServiceContracts({ query: { date, inForce: true, size: 200 } }));
      const options: ComboOption[] = [];
      for (const contract of page.items) {
        for (const line of contract.lines) {
          if (line.kind !== 'PUESTO' || line.ended) continue;
          const detail = [line.description, line.schedule].filter((part) => !!part).join(' · ');
          options.push({
            value: line.id,
            code: `${contract.reference}-${line.number}`,
            label: `${contract.customer.legalName}${detail ? ' — ' + detail : ''}`
          });
        }
      }
      this.posts.set(options);
    } catch {
      this.posts.set([]);
    }
    this.loaded.set(true);
  }
}
