import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { MemberResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, DateInputComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MEMBER_STATUSES, type MemberStatus, type MemberValues, blankToNull, memberDiff } from './member-rules';

export interface MemberDialogData {
  /** Null for a new member (UC-ASO-005), else the member to change (UC-ASO-006). */
  readonly member: MemberResponse | null;
}

const NAME_LENGTH = 200;
const CODE_LENGTH = 20;
const TEXT_LENGTH = 200;

/**
 * "Nuevo asociado" and "Editar asociado" (UC-ASO-005, UC-ASO-006): the employer's code, the name, the contact data, the dates and
 * the status. A change sends only the changed fields under `If-Match`; a `412` reloads the member and asks to review (E2). A date
 * rule the server refuses (BR-ASO-003) and a duplicated code show on the form. Closes with the saved member.
 */
@Component({
  selector: 'bba-member-dialog',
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
    <h2 mat-dialog-title>
      {{ (baseline() ? 'association.members.dialog.editTitle' : 'association.members.dialog.newTitle') | translate }}
    </h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <div class="row">
            <bba-field
              name="employerCode"
              [label]="'association.members.fields.employerCode' | translate"
              [control]="form.controls.employerCode"
              [maxLength]="codeLength"
            />
            <bba-field
              name="legacyCode"
              [label]="'association.members.fields.legacyCode' | translate"
              [control]="form.controls.legacyCode"
              [maxLength]="codeLength"
            />
          </div>
          <bba-field
            name="name"
            [label]="'association.members.fields.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
          />
          <div class="row">
            <bba-field
              name="position"
              [label]="'association.members.fields.position' | translate"
              [control]="form.controls.position"
              [maxLength]="textLength"
            />
            <bba-field
              name="area"
              [label]="'association.members.fields.area' | translate"
              [control]="form.controls.area"
              [maxLength]="textLength"
            />
          </div>
          <div class="row">
            <bba-field
              name="workEmail"
              type="email"
              [label]="'association.members.fields.workEmail' | translate"
              [control]="form.controls.workEmail"
              [maxLength]="textLength"
            />
            <bba-field
              name="phone"
              inputMode="tel"
              [label]="'association.members.fields.phone' | translate"
              [control]="form.controls.phone"
            />
          </div>
          <bba-field
            name="address"
            [label]="'association.members.fields.address' | translate"
            [control]="form.controls.address"
            [maxLength]="textLength"
          />
          <div class="row three">
            <bba-date-input name="hiredOn" [label]="'association.members.fields.hiredOn' | translate" [control]="form.controls.hiredOn" />
            <bba-date-input
              name="affiliatedOn"
              [label]="'association.members.fields.affiliatedOn' | translate"
              [control]="form.controls.affiliatedOn"
            />
            <bba-date-input name="leftOn" [label]="'association.members.fields.leftOn' | translate" [control]="form.controls.leftOn" />
          </div>
          <bba-select
            data-testid="member-status"
            [label]="'association.members.fields.status' | translate"
            [control]="form.controls.status"
            [options]="statusOptions"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'association.members.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-member"
          [label]="'association.members.dialog.save' | translate"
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
    .row {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .row.three {
      grid-template-columns: repeat(3, minmax(0, 1fr));
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class MemberDialog {
  private readonly data = inject<MemberDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<MemberDialog, MemberResponse>>(MatDialogRef);
  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = NAME_LENGTH;
  protected readonly codeLength = CODE_LENGTH;
  protected readonly textLength = TEXT_LENGTH;
  protected readonly statusOptions: SelectOption[] = MEMBER_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`association.members.status.${value}`) as string
  }));
  protected readonly baseline = signal<MemberResponse | null>(this.data.member);
  protected readonly form = new FormGroup({
    employerCode: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(CODE_LENGTH)] }),
    legacyCode: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(CODE_LENGTH)] }),
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(NAME_LENGTH)] }),
    position: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(TEXT_LENGTH)] }),
    area: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(TEXT_LENGTH)] }),
    workEmail: new FormControl('', { nonNullable: true, validators: [Validators.email, Validators.maxLength(TEXT_LENGTH)] }),
    phone: new FormControl('', { nonNullable: true }),
    address: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(TEXT_LENGTH)] }),
    hiredOn: new FormControl('', { nonNullable: true }),
    affiliatedOn: new FormControl('', { nonNullable: true }),
    leftOn: new FormControl('', { nonNullable: true }),
    status: new FormControl<string | null>('POR_CONFIRMAR', { validators: [Validators.required] })
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    this.fill(this.data.member);
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.controls.name.value.trim() === '') this.form.controls.name.setErrors({ required: true });
    if (this.form.controls.employerCode.value.trim() === '') this.form.controls.employerCode.setErrors({ required: true });
    if (this.form.invalid) return;
    const values = this.values();
    const current = this.baseline();
    const body = current ? memberDiff(this.valuesOf(current), values) : values;
    if (current && Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = current
        ? await firstValueFrom(
            this.api.updateAssociationMember({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body)
          )
        : await firstValueFrom(this.api.createAssociationMember({ header: { 'Idempotency-Key': this.key.current() } }, values));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT' && current) {
        // UC-ASO-006 E2: the next save compares with what is stored now and sends its version; the user's edits stay in the form.
        try {
          const stored = await firstValueFrom(this.api.getAssociationMember({ path: { id: current.id } }));
          this.baseline.set(stored);
          // A field the person did not touch shows what is stored now, so the next save never undoes the other person's change.
          this.fill(stored, true);
          this.failure.set({ key: 'association.members.dialog.conflict', params: {} });
        } catch (readError) {
          // The record could not be read: say why; the dialog unlocks and nothing is compared with it.
          const read = toApiError(readError);
          this.failure.set({ key: errorKey(read.code), params: read.params });
        }
      } else if (failure.code === 'ASO_EMPLOYER_CODE_DUPLICATE') {
        const field = failure.params['field'] === 'legacyCode' ? 'legacyCode' : 'employerCode';
        const control = this.form.controls[field];
        control.setErrors({ server: { key: 'association.members.dialog.codeTaken', params: {} } });
        control.markAsTouched();
        this.failure.set({ key: 'association.members.dialog.codeTaken', params: {} });
      } else if (failure.code === 'ASO_MEMBER_DATES_INVALID') {
        this.failure.set({ key: `association.members.dialog.dates.${String(failure.params['rule'])}`, params: {} });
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

  /** Puts [member]'s values in the form; with [pristineOnly] only the controls the person has not edited. */
  private fill(member: MemberResponse | null, pristineOnly = false): void {
    if (!member) return;
    const values = {
      employerCode: member.employerCode,
      legacyCode: member.legacyCode ?? '',
      name: member.name,
      position: member.position ?? '',
      area: member.area ?? '',
      workEmail: member.workEmail ?? '',
      phone: member.phone ?? '',
      address: member.address ?? '',
      hiredOn: member.hiredOn ?? '',
      affiliatedOn: member.affiliatedOn ?? '',
      leftOn: member.leftOn ?? '',
      status: member.status
    };
    for (const key of Object.keys(values) as (keyof typeof values)[]) {
      const control = this.form.controls[key];
      if (pristineOnly && control.dirty) continue;
      control.setValue(values[key] as never, { emitEvent: false });
    }
  }

  private values(): MemberValues {
    const raw = this.form.getRawValue();
    return {
      name: raw.name.trim(),
      employerCode: raw.employerCode.trim(),
      legacyCode: blankToNull(raw.legacyCode),
      position: blankToNull(raw.position),
      area: blankToNull(raw.area),
      workEmail: blankToNull(raw.workEmail),
      phone: blankToNull(raw.phone),
      address: blankToNull(raw.address),
      hiredOn: blankToNull(raw.hiredOn),
      affiliatedOn: blankToNull(raw.affiliatedOn),
      leftOn: blankToNull(raw.leftOn),
      status: (raw.status ?? 'POR_CONFIRMAR') as MemberStatus
    };
  }

  private valuesOf(member: MemberResponse): MemberValues {
    return {
      name: member.name,
      employerCode: member.employerCode,
      legacyCode: member.legacyCode ?? null,
      position: member.position ?? null,
      area: member.area ?? null,
      workEmail: member.workEmail ?? null,
      phone: member.phone ?? null,
      address: member.address ?? null,
      hiredOn: member.hiredOn ?? null,
      affiliatedOn: member.affiliatedOn ?? null,
      leftOn: member.leftOn ?? null,
      status: member.status as MemberStatus
    };
  }
}
