import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MovementResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { IdempotencyKey, fieldErrorKey, sendToStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  FileUploadComponent,
  KeyValueComponent,
  MoneyInputComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type ActiveFileOption, searchActiveFiles } from './employee-picker';
import {
  type Failure,
  MOVEMENT_LIMITS,
  PROOF_EXTENSIONS,
  PROOF_MAX,
  PROOF_TYPES,
  movementFailure,
  proofNameFor,
  proofTypeAllowed,
  suspensionBody,
  suspensionValuesFrom
} from './movements-rules';

export interface SuspensionDialogData {
  /** A draft to complete or a registered suspension to correct (UC-PRL-104); none records a new one (UC-PRL-103). */
  readonly movement?: MovementResponse | null;
  readonly employeeName?: string | null;
}

/** The file did not reach the store (the link or the network failed): the person tries again. */
class SendFailed extends Error {}

/** The proof as the store holds it for this dialog: the file picked and the upload the API made for it, kept until a try ends. */
interface Uploaded {
  readonly file: File;
  readonly uploadId: string;
}

/**
 * "Registrar suspensión del IGSS" (UC-PRL-103, BR-PRL-073): an active employee, the dates (they may start before the fortnight and
 * span months), the IGSS document's reference, the backed salary adjustment in quetzales (sent as cents, 0 to the salary in force) and
 * the proof, a PDF, JPEG or PNG of at most 1 MB. Registering asks the upload link (UC-PRL-102), sends the file to the store and
 * records the movement with its `uploadId`; a draft holds no proof (it is attached when the draft is completed). A registered
 * suspension is corrected with the same proof, or another one.
 */
@Component({
  selector: 'bba-suspension-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    DateInputComponent,
    FieldComponent,
    FileUploadComponent,
    KeyValueComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'payroll.movements.suspension.' + mode + 'Title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save(false)" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">
          {{ (mode === 'correct' ? 'payroll.movements.correctIntro' : 'payroll.movements.suspension.intro') | translate }}
        </p>
        @if (mode === 'correct') {
          <bba-banner tone="info">{{
            'payroll.movements.hire.revisionNote' | translate: { revision: data.movement?.revision }
          }}</bba-banner>
        }
        <div class="form-stack">
          @if (mode === 'create') {
            <bba-combobox
              data-testid="suspension-employee"
              name="employeeId"
              [label]="'payroll.fields.employee' | translate"
              [control]="form.controls.employeeId"
              [options]="employees()"
              [required]="true"
              [openOnFocus]="false"
              [serverFilter]="true"
              (searchChange)="search($event)"
            />
          } @else {
            <bba-key-value [items]="[{ label: ('payroll.fields.employee' | translate), value: employeeText(), mono: false }]" />
          }
          <div class="pair">
            <bba-date-input
              name="dateFrom"
              data-testid="suspension-from"
              [label]="'payroll.movements.fields.dateFrom' | translate"
              [control]="form.controls.dateFrom"
            />
            <bba-date-input
              name="dateTo"
              data-testid="suspension-to"
              [label]="'payroll.movements.fields.dateTo' | translate"
              [hint]="'payroll.movements.suspension.dateToHint' | translate"
              [control]="form.controls.dateTo"
              [min]="form.controls.dateFrom.value || null"
            />
          </div>
          <bba-field
            name="reference"
            data-testid="suspension-reference"
            [label]="'payroll.movements.fields.reference' | translate"
            [hint]="'payroll.movements.suspension.referenceHint' | translate"
            [control]="form.controls.reference"
            [maxLength]="limits.reference.max"
          />
          <bba-money-input
            name="salaryAdjustment"
            data-testid="suspension-adjustment"
            [label]="'payroll.movements.fields.salaryAdjustment' | translate"
            [hint]="'payroll.movements.suspension.adjustmentHint' | translate"
            [control]="form.controls.salaryAdjustment"
          />
          @if (mode === 'correct' && data.movement?.proof; as proof) {
            <p class="text-secondary" data-testid="suspension-current-proof">
              {{ 'payroll.movements.suspension.currentProof' | translate: { name: proof.name } }}
            </p>
          }
          <bba-file-upload
            data-testid="suspension-proof"
            [label]="'payroll.movements.suspension.proof' | translate"
            [hint]="
              (mode === 'correct' ? 'payroll.movements.suspension.proofReplaceHint' : 'payroll.movements.suspension.proofHint') | translate
            "
            [accept]="accept"
            [extensions]="extensions"
            [maxBytes]="max"
            (fileChange)="chosen($event)"
          />
          @if (mode === 'complete') {
            <p class="text-secondary">{{ 'payroll.movements.suspension.draftNoProof' | translate }}</p>
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="suspension-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'payroll.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        @if (mode !== 'correct') {
          <bba-button
            variant="outlined"
            data-testid="save-suspension-draft"
            [label]="'payroll.movements.saveDraft' | translate"
            [disabled]="saving()"
            (clicked)="save(true)"
          />
        }
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-suspension"
          [label]="(mode === 'correct' ? 'payroll.movements.saveCorrection' : 'payroll.movements.suspension.register') | translate"
          [loading]="saving()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    form {
      display: contents;
    }
    .intro {
      margin: 0 0 var(--space-3);
    }
    .pair {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class SuspensionDialog implements OnInit {
  protected readonly data = inject<SuspensionDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<SuspensionDialog, MovementResponse | 'conflict'>>(MatDialogRef);
  private readonly api = inject(PrlApi);
  private readonly key = new IdempotencyKey();

  protected readonly limits = MOVEMENT_LIMITS;
  protected readonly accept = PROOF_TYPES.join(',');
  protected readonly extensions = PROOF_EXTENSIONS;
  protected readonly max = PROOF_MAX;
  protected readonly mode: 'create' | 'complete' | 'correct' = !this.data.movement
    ? 'create'
    : this.data.movement.status === 'BORRADOR'
      ? 'complete'
      : 'correct';
  private readonly start = suspensionValuesFrom(this.data.movement?.employeeId ?? null, this.data.movement?.values ?? {});
  protected readonly form = new FormGroup({
    employeeId: new FormControl<string | null>(this.start.employeeId, [Validators.required]),
    dateFrom: new FormControl(this.start.dateFrom, { nonNullable: true, validators: [Validators.required] }),
    dateTo: new FormControl(this.start.dateTo, { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl(this.start.reference, {
      nonNullable: true,
      validators: [
        Validators.required,
        Validators.minLength(MOVEMENT_LIMITS.reference.min),
        Validators.maxLength(MOVEMENT_LIMITS.reference.max)
      ]
    }),
    salaryAdjustment: new FormControl<number | null>(this.start.salaryAdjustment, [
      Validators.min(0),
      Validators.max(MOVEMENT_LIMITS.maxSalary)
    ])
  });
  private readonly translate = inject(TranslateService);
  protected readonly employees = signal<ActiveFileOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<Failure | null>(null);
  private file: File | null = null;
  private uploaded: Uploaded | null = null;
  private searching = 0;

  ngOnInit(): void {
    if (this.mode === 'create') void this.search('');
  }

  protected employeeText(): string {
    return [this.data.movement?.employeeCode, this.data.employeeName].filter(Boolean).join(' · ');
  }

  protected async search(q: string): Promise<void> {
    const generation = ++this.searching;
    try {
      const options = await searchActiveFiles(
        this.api,
        q,
        (frequency) => this.translate.instant(`payroll.frequency.${frequency}`) as string
      );
      if (generation === this.searching) this.employees.set(options);
    } catch (error) {
      const failure = toApiError(error);
      if (generation === this.searching) this.failure.set(movementFailure(failure.code, failure.params));
    }
  }

  /** The picked file, its type checked here (the API reads the stored bytes again); the size is the picker's. */
  protected chosen(file: File): void {
    this.failure.set(null);
    if (!proofTypeAllowed(file.type)) {
      this.file = null;
      this.failure.set(movementFailure('FILE_TYPE_NOT_ALLOWED'));
      return;
    }
    this.file = file;
  }

  /** The pay frequency of the employee chosen: the period a suspension needs open is of that frequency (GAP-PAY-02). */
  private frequencyOf(): string | null {
    const id = this.form.controls.employeeId.value;
    return this.employees().find((option) => option.value === id)?.frequency ?? null;
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(draft: boolean): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const c = this.form.controls;
    if (draft ? !c.employeeId.value || c.reference.errors?.['maxlength'] || c.salaryAdjustment.invalid : this.form.invalid) return;
    if (!draft && !this.file && this.mode !== 'correct') {
      this.failure.set({ key: 'payroll.movements.suspension.proofRequired', params: {} });
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const uploadId = draft ? null : await this.upload();
      const body = suspensionBody(this.form.getRawValue(), {
        draft,
        withEmployee: this.mode === 'create',
        uploadId,
        proofName: uploadId && this.file ? proofNameFor(this.file.name) : null
      });
      const movement = this.data.movement
        ? await firstValueFrom(
            this.api.updateMovement(
              { path: { id: this.data.movement.id }, header: { 'If-Match': `"${this.data.movement.version}"` } },
              body
            )
          )
        : await firstValueFrom(this.api.recordSuspension({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(movement);
    } catch (error) {
      if (error instanceof SendFailed) {
        this.failure.set({ key: 'payroll.movements.suspension.sendFailed', params: {} });
        this.saving.set(false);
        this.dialogRef.disableClose = false;
        return;
      }
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        this.dialogRef.close('conflict');
        return;
      }
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') {
        // The server spends an upload once it has read it (the proof it keeps is its own copy, BR-PRL-073), whatever the movement
        // answers: the next try asks for a new upload and sends the same file again.
        this.uploaded = null;
      }
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set(
        first ? { key: fieldErrorKey(first.code), params: first.params } : movementFailure(failure.code, failure.params, this.frequencyOf())
      );
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** Asks the upload link for the picked file, sends it to the store and answers its id; the same file keeps its upload until a try ends (it is spent then). */
  private async upload(): Promise<string | null> {
    const file = this.file;
    if (!file) return null;
    if (this.uploaded?.file === file) return this.uploaded.uploadId;
    // write-lock-ignore: called only from save(), which holds `saving`; it only asks for an upload link
    const link = await firstValueFrom(
      this.api.askSuspensionProofUpload({ file: { contentType: file.type as (typeof PROOF_TYPES)[number], size: file.size } })
    );
    await sendToStore(link.file.url, link.file.headers, file).catch(() => {
      throw new SendFailed();
    });
    this.uploaded = { file, uploadId: link.uploadId };
    return link.uploadId;
  }
}
