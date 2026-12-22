import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { EstablishmentResponse } from '@bba/api';
import { OrgApi } from '@bba/api/org';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEPARTMENTS } from '../dimensions/kinds';
import { ADDRESS_LENGTH, ESTABLISHMENT_NAME_LENGTH, establishmentCodeIsValid } from './company-rules';

/** What the page hands the dialog: the establishment to edit (none to create) and the code it proposes for a new one. */
export interface EstablishmentDialogData {
  readonly establishment: EstablishmentResponse | null;
  readonly proposedCode: number | null;
}

/**
 * "Nuevo establecimiento" (UC-ORG-003) and "Editar establecimiento" (UC-ORG-004): the code SAT gave it, its name, address and
 * department. The code never changes once created (BR-ORG-003), so editing shows it read only and sends only what changed; the
 * establishment's `If-Match` is sent by the interceptor. Creating keeps one `Idempotency-Key` for the dialog's life.
 */
@Component({
  selector: 'bba-establishment-dialog',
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
    <h2 mat-dialog-title>{{ (data.establishment ? 'org.company.establishments.edit' : 'org.company.establishments.new') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-field
            data-testid="establishment-code"
            [label]="'org.company.establishments.code' | translate"
            [control]="form.controls.code"
            [maxLength]="3"
            inputMode="numeric"
            name="code"
            [hint]="(data.establishment ? 'org.company.establishments.codeFixed' : 'org.company.establishments.codeHint') | translate"
          />
          <bba-field
            data-testid="establishment-name"
            [label]="'org.company.establishments.name' | translate"
            [control]="form.controls.name"
            [maxLength]="nameLength"
            name="name"
          />
          <bba-field
            data-testid="establishment-address"
            [label]="'org.company.establishments.address' | translate"
            [control]="form.controls.address"
            [maxLength]="addressLength"
            name="address"
          />
          <bba-select
            data-testid="establishment-department"
            [label]="'org.company.establishments.department' | translate"
            [control]="department"
            [options]="departments"
            [emptyLabel]="'org.company.establishments.noDepartment' | translate"
          />
        </div>
        <p class="text-secondary note">{{ 'org.company.establishments.branchesNote' | translate }}</p>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="establishment-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed.key | translate: failed.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'org.company.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          data-testid="save-establishment"
          [icon]="data.establishment ? 'check' : 'add'"
          [label]="(data.establishment ? 'org.company.save' : 'org.company.create') | translate"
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
    .note {
      margin: var(--space-3) 0 0;
    }
  `
})
export class EstablishmentDialog {
  protected readonly data = inject<EstablishmentDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<EstablishmentDialog, EstablishmentResponse>>(MatDialogRef);
  private readonly api = inject(OrgApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = ESTABLISHMENT_NAME_LENGTH;
  protected readonly addressLength = ADDRESS_LENGTH;
  protected readonly departments: SelectOption[] = DEPARTMENTS.map((code) => ({
    value: code,
    label: this.translate.instant(`org.dim.departments.${code}`) as string
  }));

  protected readonly form = new FormGroup({
    code: new FormControl(
      { value: String(this.data.establishment?.code ?? this.data.proposedCode ?? ''), disabled: !!this.data.establishment },
      { nonNullable: true, validators: [Validators.required] }
    ),
    name: new FormControl(this.data.establishment?.name ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(ESTABLISHMENT_NAME_LENGTH)]
    }),
    address: new FormControl(this.data.establishment?.address ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(ADDRESS_LENGTH)]
    })
  });
  protected readonly department = new FormControl<string | null>(this.data.establishment?.department ?? null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const codeText = this.form.controls.code.value.trim();
    if (!this.data.establishment && codeText !== '' && !establishmentCodeIsValid(codeText)) {
      this.form.controls.code.setErrors({ server: { key: 'org.company.establishments.codeShape', params: {} } });
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    const name = this.form.controls.name.value.trim();
    const address = this.form.controls.address.value.trim();
    const department = this.department.value;
    const current = this.data.establishment;
    try {
      const saved = current
        ? await firstValueFrom(
            this.api.updateEstablishment(
              { path: { id: current.id } },
              {
                ...(name !== current.name ? { name } : {}),
                ...(address !== current.address ? { address } : {}),
                ...(department !== (current.department ?? null) ? { department } : {})
              }
            )
          )
        : await firstValueFrom(
            this.api.createEstablishment(
              { header: { 'Idempotency-Key': this.key.current() } },
              { code: Number(codeText), name, address, ...(department ? { department } : {}) }
            )
          );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'ORG_ESTABLISHMENT_CODE_TAKEN') {
        this.form.controls.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = item.field === 'code' || item.field === 'name' || item.field === 'address' ? this.form.get(item.field) : null;
          if (control) control.setErrors({ server: { key: fieldErrorKey(item.code), params: item.params } });
          else this.failure.set({ key: fieldErrorKey(item.code), params: item.params });
        }
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      // A refused request did nothing, so the next attempt is a new one; after a lost answer the same key is sent again.
      if (failure.status >= 400 && failure.status < 500) this.key.renew();
      this.saving.set(false);
      this.ref.disableClose = false;
    }
  }
}
