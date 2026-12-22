import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { EmployeeNovelties, PayrollPeriodResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, type ComboOption, ComboboxComponent, FieldComponent, formatQuantity, parseQuantity, quantityText } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ATTENDANCE_LIMITS, NOVELTY_KINDS, type NoveltyKind, noveltyUnit, quantityFailure } from './attendance-rules';

export interface NoveltiesDialogData {
  readonly period: PayrollPeriodResponse;
  /** The employee's labour file, or null to pick one. */
  readonly fileId: string | null;
  readonly current: readonly EmployeeNovelties[];
}

type ItemGroup = FormGroup<{ quantity: FormControl<string>; reason: FormControl<string> }>;

/**
 * "Novedades" (UC-PRL-014): an employee's absences and vacation (days) and overtime and double hours of the period, each with its
 * reason; what is sent replaces what the employee had (a blank or zero quantity removes it). The employee is picked among the active
 * files of the period's frequency, found by code or name. The period's version goes as `If-Match`.
 */
@Component({
  selector: 'bba-novelties-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.attendance.noveltiesDialog.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'payroll.attendance.noveltiesDialog.intro' | translate }}</p>
        <div class="form-stack">
          @if (!data.fileId) {
            <bba-combobox
              data-testid="novelty-employee"
              name="employeeId"
              [label]="'payroll.attendance.noveltiesDialog.employee' | translate"
              [control]="form.controls.fileId"
              [options]="files()"
              [required]="true"
              [openOnFocus]="false"
              [serverFilter]="true"
              (searchChange)="search($event)"
            />
          }
          @for (kind of visibleKinds(); track kind) {
            <fieldset class="item" [attr.data-kind]="kind">
              <legend>{{ 'payroll.attendance.noveltyKind.' + kind | translate }}</legend>
              <bba-field
                [attr.data-testid]="'novelty-quantity-' + kind"
                inputMode="decimal"
                [label]="'payroll.attendance.unitLabel.' + unit(kind) | translate"
                [control]="items[kind].controls.quantity"
              />
              <bba-field
                [attr.data-testid]="'novelty-reason-' + kind"
                [label]="'payroll.attendance.reason' | translate"
                [control]="items[kind].controls.reason"
                [maxLength]="limits.reason"
              />
            </fieldset>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="novelties-error">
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
          data-testid="save-novelties"
          [label]="'payroll.attendance.noveltiesDialog.save' | translate"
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
    .item {
      display: grid;
      grid-template-columns: 8rem 1fr;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      border: 0;
    }
    legend {
      padding: 0 0 var(--space-1);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class NoveltiesDialog {
  protected readonly data = inject<NoveltiesDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<NoveltiesDialog, boolean>>(MatDialogRef);
  private readonly api = inject(PrlApi);

  /** The picked file's scheme: a fixed-salary file's overtime is its monthly entry, never a novelty (UC-PRL-014 E5, BR-PRL-057). */
  protected readonly scheme = signal<string | null>(null);
  private readonly schemes = new Map<string, string>();
  protected readonly visibleKinds = computed(() =>
    NOVELTY_KINDS.filter((kind) => !(kind === 'HORAS_EXTRA' && this.scheme() === 'SALARIO_FIJO'))
  );
  protected readonly limits = ATTENDANCE_LIMITS;
  protected readonly files = signal<readonly ComboOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private version = this.data.period.version;
  private generation = 0;

  protected readonly items = Object.fromEntries(
    NOVELTY_KINDS.map((kind) => [
      kind,
      new FormGroup({
        quantity: new FormControl('', { nonNullable: true }),
        reason: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(ATTENDANCE_LIMITS.reason)] })
      })
    ])
  ) as Record<NoveltyKind, ItemGroup>;

  protected readonly form = new FormGroup({
    fileId: new FormControl<string | null>(this.data.fileId, [Validators.required]),
    ...this.items
  });

  constructor() {
    if (this.data.fileId) {
      this.prefill(this.data.fileId);
      void this.readScheme(this.data.fileId);
    } else {
      void this.search('');
      this.form.controls.fileId.valueChanges.subscribe((id) => id && this.prefill(id));
    }
  }

  protected unit(kind: NoveltyKind): string {
    return noveltyUnit(kind);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  /** The active files of the period's frequency whose code or name has [q]. */
  protected async search(q: string): Promise<void> {
    const generation = ++this.generation;
    // A month holds the files paid monthly and those paid in two halves (T-PRL P2: their novelties go to the month, UC-PRL-047).
    const frequencies: readonly string[] = this.data.period.kind === 'MES' ? ['MENSUAL', 'MENSUAL_ANTICIPO'] : ['QUINCENAL'];
    try {
      const page = await firstValueFrom(
        this.api.listLabourFiles({ query: { ...(q.trim() ? { q: q.trim() } : {}), status: ['ACTIVO'], size: 50 } })
      );
      if (generation !== this.generation) return;
      for (const file of page.items) this.schemes.set(file.id, file.scheme);
      this.files.set(
        page.items
          .filter((file) => frequencies.includes(file.frequency))
          .map((file) => ({ value: file.id, code: file.employeeCode, label: file.employee.name }))
      );
    } catch {
      if (generation === this.generation) this.files.set([]);
    }
  }

  private async readScheme(fileId: string): Promise<void> {
    try {
      this.scheme.set((await firstValueFrom(this.api.getLabourFile({ path: { id: fileId } }))).scheme);
    } catch {
      this.scheme.set(null);
    }
  }

  private prefill(fileId: string): void {
    this.scheme.set(this.schemes.get(fileId) ?? null);
    const current = this.data.current.find((employee) => employee.fileId === fileId)?.items ?? [];
    for (const kind of NOVELTY_KINDS) {
      const item = current.find((candidate) => candidate.kind === kind);
      this.items[kind].setValue({ quantity: item ? quantityText(item.quantity) : '', reason: item?.reason ?? '' });
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const body: { kind: NoveltyKind; quantity: number; reason?: string }[] = [];
    let valid = this.form.controls.fileId.valid;
    for (const kind of this.visibleKinds()) {
      const group = this.items[kind].controls;
      const text = group.quantity.value.trim();
      if (!text) continue;
      const quantity = parseQuantity(text);
      if (quantity === null) {
        group.quantity.setErrors({ server: { key: 'payroll.attendance.noveltiesDialog.quantityInvalid' } });
        valid = false;
        continue;
      }
      if (quantity === 0) continue;
      const reason = group.reason.value.trim();
      if (!reason) {
        group.reason.setErrors({ required: true });
        valid = false;
        continue;
      }
      body.push({ kind, quantity, reason });
    }
    if (!valid || this.form.invalid) return;
    const fileId = this.form.controls.fileId.value!;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      await firstValueFrom(
        this.api.replacePayrollNovelties(
          { path: { id: this.data.period.id, employeeId: fileId }, header: { 'If-Match': `"${this.version}"` } },
          { items: body }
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
        for (const field of failure.fieldErrors) {
          const match = /^items\[(\d+)\]\.(quantity|reason)$/.exec(field.field);
          const control = match
            ? this.items[body[Number(match[1])].kind].controls[match[2] as 'quantity' | 'reason']
            : this.form.controls.fileId;
          control.setErrors({
            server: quantityFailure(field.code, field.params, formatQuantity) ?? { key: fieldErrorKey(field.code), params: field.params }
          });
        }
        const first = failure.fieldErrors[0];
        this.failure.set(
          quantityFailure(first.code, first.params, formatQuantity) ?? { key: fieldErrorKey(first.code), params: first.params }
        );
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }
}
