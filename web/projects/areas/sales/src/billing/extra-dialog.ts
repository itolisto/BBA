import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { ExtraServiceRequest, ExtraServiceResponse } from '@bba/api';
import { BilApi } from '@bba/api/bil';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  FieldComponent,
  type SelectOption,
  SelectComponent,
  parseQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { EXTRA_HOURS_MAX, EXTRA_REFERENCE_LENGTH } from '../billing-rules';

/** The post and day the form opens with: a row of "Cobertura" (UC-BIL-001 A1), or nothing ("Nuevo servicio adicional"). */
export interface ExtraDialogData {
  readonly lineId?: string;
  readonly workDate?: string;
}

const ISO = /^\d{4}-\d{2}-\d{2}$/;

/**
 * "Nuevo servicio adicional" (UC-BIL-001; BR-BIL-007, BR-BIL-005): the day, the post (the posts in force that day of the
 * institutional customers' contracts, read from "Cobertura" of that one day, so a preparer needs no access to the customers), the
 * hours (more than 0, at most 24) and the customer's reference (one line, at most 60). One `Idempotency-Key` per body. Closes with
 * the extra as recorded; a refusal (the period already emitted, the post not in force) is said in the dialog.
 */
@Component({
  selector: 'bba-billing-extra-dialog',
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
    <h2 mat-dialog-title>{{ 'sales.billing.extras.dialogTitle' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-date-input
            data-testid="extra-date"
            name="workDate"
            [label]="'sales.billing.extras.workDate' | translate"
            [control]="form.controls.workDate"
            [max]="today"
          />
          <bba-select
            data-testid="extra-post"
            [label]="'sales.billing.extras.post' | translate"
            [hint]="(loadingPosts() ? 'sales.billing.extras.loadingPosts' : 'sales.billing.extras.postHint') | translate"
            [control]="form.controls.contractLineId"
            [options]="posts()"
          />
          <bba-field
            data-testid="extra-hours"
            name="hours"
            inputMode="decimal"
            [label]="'sales.billing.extras.hours' | translate"
            [hint]="'sales.billing.extras.hoursHint' | translate"
            [control]="form.controls.hours"
          />
          <bba-field
            data-testid="extra-reference"
            name="reference"
            [label]="'sales.billing.extras.reference' | translate"
            [hint]="'sales.billing.extras.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="referenceLength"
          />
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="extra-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'sales.billing.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="add"
          data-testid="save-extra"
          [label]="'sales.billing.extras.save' | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class ExtraDialog implements OnInit {
  private readonly data = inject<ExtraDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<ExtraDialog, ExtraServiceResponse>>(MatDialogRef);
  private readonly api = inject(BilApi);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();
  private sentBody: string | null = null;
  private generation = 0;

  protected readonly today = todayInGuatemala();
  protected readonly referenceLength = EXTRA_REFERENCE_LENGTH;
  protected readonly posts = signal<SelectOption[]>([]);
  protected readonly loadingPosts = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly form = new FormGroup({
    workDate: new FormControl(
      this.data.workDate && ISO.test(this.data.workDate) && this.data.workDate <= this.today ? this.data.workDate : this.today,
      { nonNullable: true, validators: [Validators.required] }
    ),
    contractLineId: new FormControl<string | null>(this.data.lineId ?? null, Validators.required),
    hours: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(EXTRA_REFERENCE_LENGTH)]
    })
  });

  ngOnInit(): void {
    void this.loadPosts(this.form.controls.workDate.value);
    this.form.controls.workDate.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((day) => {
      if (ISO.test(day)) void this.loadPosts(day);
    });
  }

  /** The posts in force on [day]: "Cobertura" of that day alone lists exactly them (UC-BIL-012), each with its contract. */
  private async loadPosts(day: string): Promise<void> {
    const generation = ++this.generation;
    this.loadingPosts.set(true);
    try {
      const coverage = await firstValueFrom(this.api.getBillingCoverage({ query: { from: day, to: day } }));
      if (generation !== this.generation) return;
      const options = coverage.contracts.flatMap((item) =>
        item.posts.map((post) => ({
          value: post.line.id,
          label: `${item.contract.reference} · ${item.customer.legalName} · ${post.line.number} ${post.line.description ?? ''}`.trim()
        }))
      );
      this.posts.set(options);
      const chosen = this.form.controls.contractLineId.value;
      if (chosen && !options.some((option) => option.value === chosen)) this.form.controls.contractLineId.setValue(null);
    } catch (error) {
      if (generation !== this.generation) return;
      const failure = toApiError(error);
      this.posts.set([]);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      if (generation === this.generation) this.loadingPosts.set(false);
    }
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const value = this.form.getRawValue();
    const hours = parseQuantity(value.hours);
    if (hours === null || hours < 1 || hours > EXTRA_HOURS_MAX) {
      this.form.controls.hours.setErrors({ server: { key: 'sales.billing.extras.hoursInvalid', params: {} } });
    }
    if (this.form.invalid || !value.reference.trim()) return;
    const body: ExtraServiceRequest = {
      contractLineId: value.contractLineId!,
      workDate: value.workDate,
      hours: hours!,
      reference: value.reference.trim()
    };
    const text = JSON.stringify(body);
    if (this.sentBody !== null && this.sentBody !== text) this.key.renew();
    this.sentBody = text;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.api.recordBillingExtra({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          const reason = field.params['reason'];
          const key =
            field.code === 'REFERENCE_NOT_ALLOWED' && typeof reason === 'string'
              ? `sales.billing.fieldReason.${reason}`
              : fieldErrorKey(field.code);
          control?.setErrors({ server: { key, params: field.params } });
          control?.markAsTouched();
        }
        this.failure.set({ key: 'sales.billing.invalid', params: {} });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      if (failure.code !== 'IDEMPOTENCY_IN_PROGRESS') {
        this.key.renew();
        this.sentBody = null;
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
