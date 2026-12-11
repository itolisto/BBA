import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { LabourFileResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, type ComboOption, ComboboxComponent, DateInputComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

export interface PostDialogData {
  readonly file: LabourFileResponse;
}

/**
 * "Asignar puesto" (UC-PRL-008; BR-PRL-022): a guard's post from a date, picked among the posts (`PUESTO` lines) of the service
 * contracts in force on that date (UC-CLI-025, with `customer.read`). The open assignment ends the day before. The version shown
 * goes as `If-Match`; a `412` says so and the next try sends the stored one. Closes with the file as it stands after.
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
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.post.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.post.intro' | translate }}</p>
        <div class="form-stack">
          <bba-date-input
            data-testid="post-from"
            name="validFrom"
            [label]="'payroll.post.validFrom' | translate"
            [control]="form.controls.validFrom"
            [min]="file.hireDate"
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
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button type="submit" variant="filled" data-testid="save-post" [label]="'payroll.post.save' | translate" [loading]="saving()" />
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

  protected readonly file = this.data.file;
  protected readonly posts = signal<readonly ComboOption[]>([]);
  protected readonly loaded = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The version the next save sends: the one shown, or the stored one after a `412`. */
  private version = this.file.version;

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

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.assignLabourFilePost(
          { path: { id: this.file.id }, header: { 'If-Match': `"${this.version}"` } },
          { contractLineId: v.contractLineId!, validFrom: v.validFrom }
        )
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'payroll.dialog.conflict', params: {} });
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
