import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { DimensionValueResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { OrgApi } from '@bba/api/org';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import { ButtonComponent, FieldComponent, type SelectOption, SelectComponent, formatCount } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEPARTMENTS, type KindConfig, USAGE_LIMIT, codeIsValid } from './kinds';

/** What a list hands the dialog: the kind, the value to edit (none to create), the proposed code and, for a branch, its region. */
export interface ValueDialogData {
  readonly config: KindConfig;
  readonly value: DimensionValueResponse | null;
  readonly proposedCode: string | null;
  readonly region: DimensionValueResponse | null;
}

const NAME_LENGTH = 80;

/**
 * "Nuevo …" (UC-DIM-002) and "Editar" (UC-DIM-003) for every kind. Creating sends the code, the name and the kind's own field
 * with one `Idempotency-Key` for the dialog's life; editing sends only what changed, and the code (and a branch's region) is read
 * only: it never changes (BR-DIM-003, BR-ORG-001). Closes with the saved value.
 */
@Component({
  selector: 'bba-value-dialog',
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
    <h2 mat-dialog-title>{{ title | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          @if (data.region; as region) {
            <p class="text-secondary" data-testid="dialog-region">
              {{ 'org.dim.dialog.inRegion' | translate: { code: region.code, name: region.name } }}
            </p>
          }
          <bba-field
            [label]="'org.dim.dialog.code' | translate"
            [control]="form.controls.code"
            [maxLength]="data.config.codeLength"
            name="code"
            [hint]="codeHint() | translate: codeHintParams"
          />
          <bba-field [label]="'org.dim.dialog.name' | translate" [control]="form.controls.name" [maxLength]="nameLength" name="name" />
          @switch (data.config.extra) {
            @case ('owner') {
              <bba-field
                [label]="'org.dim.fields.owner' | translate"
                [control]="form.controls.extra"
                [maxLength]="80"
                name="owner"
                [hint]="'org.dim.dialog.ownerHint' | translate"
              />
            }
            @case ('legacyCode') {
              <bba-field
                [label]="'org.dim.fields.legacyCode' | translate"
                [control]="form.controls.extra"
                [maxLength]="20"
                name="legacyCode"
                [hint]="'org.dim.tips.legacyCode' | translate"
              />
            }
            @case ('department') {
              <bba-select
                [label]="'org.dim.fields.department' | translate"
                [control]="department"
                [options]="departments"
                [emptyLabel]="'org.dim.dialog.noDepartment' | translate"
              />
            }
          }
          @if (data.config.kind === 'branches') {
            <bba-select
              data-testid="branch-establishment"
              [label]="'org.dim.fields.establishment' | translate"
              [control]="establishment"
              [options]="establishments()"
              [emptyLabel]="'org.dim.dialog.noEstablishment' | translate"
              [hint]="'org.dim.dialog.establishmentHint' | translate"
            />
          }
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'org.dim.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [icon]="data.value ? 'check' : 'add'"
          [label]="(data.value ? 'org.dim.dialog.save' : 'org.dim.dialog.create') | translate"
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
export class ValueDialog {
  protected readonly data = inject<ValueDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ValueDialog, DimensionValueResponse>>(MatDialogRef);
  private readonly api = inject(DimApi);
  private readonly org = inject(OrgApi);
  private readonly translate = inject(TranslateService);
  private readonly key = new IdempotencyKey();

  protected readonly nameLength = NAME_LENGTH;
  protected readonly title = `org.dim.kinds.${this.data.config.key}.${this.data.value ? 'edit' : 'new'}`;
  private readonly prefix = this.data.config.kind === 'branches' ? (this.data.region?.code ?? this.data.value?.regionCode ?? '') : '';
  protected readonly codeHintParams = {
    length: this.data.config.codeLength,
    region: this.prefix,
    count:
      formatCount(Math.min(this.data.value?.lineCount ?? 0, USAGE_LIMIT - 1)) +
      ((this.data.value?.lineCount ?? 0) >= USAGE_LIMIT ? '+' : '')
  };
  protected readonly departments: SelectOption[] = DEPARTMENTS.map((code) => ({
    value: code,
    label: this.translate.instant(`org.dim.departments.${code}`) as string
  }));

  protected readonly form = new FormGroup({
    code: new FormControl(
      { value: this.data.value?.code ?? this.data.proposedCode ?? '', disabled: !!this.data.value },
      { nonNullable: true, validators: [Validators.required] }
    ),
    name: new FormControl(this.data.value?.name ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(NAME_LENGTH)]
    }),
    extra: new FormControl(this.extraOf(this.data.value) ?? '', { nonNullable: true })
  });
  protected readonly department = new FormControl<string | null>(this.data.value?.department ?? null);
  /** A branch's FEL establishment (BR-ORG-003): the active ones, and the branch's own even when inactive, shown as such. */
  protected readonly establishment = new FormControl<string | null>(this.data.value?.establishmentId ?? null);
  protected readonly establishments = signal<SelectOption[]>([]);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  constructor() {
    if (this.data.config.kind === 'branches') void this.loadEstablishments();
  }

  protected codeHint(): string {
    if (this.data.value) return 'org.dim.dialog.codeFixed';
    return this.prefix ? 'org.dim.dialog.branchCodeHint' : 'org.dim.dialog.codeHint';
  }

  protected cancel(): void {
    if (!this.saving()) this.ref.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const code = this.form.controls.code.value.trim();
    if (!this.data.value && code !== '' && !codeIsValid(code, this.data.config.codeLength, this.prefix)) {
      this.form.controls.code.setErrors({
        server: {
          key: this.prefix && /^\d+$/.test(code) && code.length === 4 ? 'org.dim.dialog.codeOutsideRegion' : 'org.dim.dialog.codeShape',
          params: this.codeHintParams
        }
      });
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    this.failure.set(null);
    this.ref.disableClose = true;
    const name = this.form.controls.name.value.trim();
    const extra = this.extraValue();
    const kind = this.data.config.kind;
    try {
      const value = this.data.value;
      const saved = value
        ? await firstValueFrom(
            this.api.updateDimensionValue(
              { path: { kind, id: value.id } },
              {
                ...(name !== value.name ? { name } : {}),
                ...(this.data.config.extra && extra !== (this.extraOf(value) ?? null) ? { [this.data.config.extra]: extra } : {}),
                ...(kind === 'branches' && this.establishment.value !== (value.establishmentId ?? null)
                  ? { establishmentId: this.establishment.value }
                  : {})
              }
            )
          )
        : await firstValueFrom(
            this.api.createDimensionValue(
              { path: { kind }, header: { 'Idempotency-Key': this.key.current() } },
              {
                code,
                name,
                ...(kind === 'branches' && this.data.region ? { regionId: this.data.region.id } : {}),
                ...(this.data.config.extra && extra !== null ? { [this.data.config.extra]: extra } : {}),
                ...(kind === 'branches' && this.establishment.value ? { establishmentId: this.establishment.value } : {})
              }
            )
          );
      this.ref.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'DIM_CODE_TAKEN' || failure.code === 'DIM_BRANCH_CODE_NOT_UNDER_REGION') {
        this.form.controls.code.setErrors({ server: { key: errorKey(failure.code), params: failure.params } });
      } else if (failure.code === 'VALIDATION_FAILED' && failure.fieldErrors.length > 0) {
        for (const item of failure.fieldErrors) {
          const control = item.field === 'code' || item.field === 'name' ? this.form.get(item.field) : null;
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

  /** The company's establishments (UC-ORG-001, any signed-in user); a failure leaves only "Sin establecimiento" and the save says why. */
  private async loadEstablishments(): Promise<void> {
    try {
      const company = await firstValueFrom(this.org.getCompany());
      const own = this.data.value?.establishmentId ?? null;
      this.establishments.set(
        company.establishments
          .filter((item) => item.active || item.id === own)
          .map((item) => ({
            value: item.id,
            label: item.active
              ? `${item.code} · ${item.name}`
              : (this.translate.instant('org.dim.dialog.establishmentInactive', { code: item.code, name: item.name }) as string)
          }))
      );
    } catch {
      // The picker stays with "Sin establecimiento"; the branch keeps what it had unless the user changes it.
    }
  }

  private extraOf(value: DimensionValueResponse | null): string | null {
    switch (this.data.config.extra) {
      case 'owner':
        return value?.owner ?? null;
      case 'legacyCode':
        return value?.legacyCode ?? null;
      case 'department':
        return value?.department ?? null;
      default:
        return null;
    }
  }

  /** The kind's own field as the form holds it: an empty text, or no department, is none. */
  private extraValue(): string | null {
    if (this.data.config.extra === 'department') return this.department.value;
    const text = this.form.controls.extra.value.trim();
    return text === '' ? null : text;
  }
}
