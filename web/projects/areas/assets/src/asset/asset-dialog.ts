import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { FixedAssetClassResponse, FixedAssetPatchRequest, FixedAssetResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { DimApi } from '@bba/api/dim';
import { SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FROZEN_FIELDS, INVOICE_FIELDS, LIMITS, monthText, parseMonthText, parsePercent, percentText, rateText } from '../asset-rules';

export interface AssetDialogData {
  readonly asset: FixedAssetResponse;
  /** The company's classes (UC-AST-001), for the class picker and its rates. */
  readonly classes: readonly FixedAssetClassResponse[];
  /** The asset has a live depreciation (UC-AST-003's months): the fields it freezes are shown disabled (UC-AST-005 E12). */
  readonly frozen?: boolean;
}

type TextField = 'description' | 'serial' | 'custodian' | 'previousCode' | 'reference';
const TEXT_FIELDS: readonly TextField[] = ['description', 'serial', 'custodian', 'previousCode', 'reference'];
const DIMENSION_SIZE = 200;

function monthValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  return text === '' || parseMonthText(text) ? null : { server: { key: 'assets.dialog.monthInvalid', params: {} } };
}

function percentValidator(control: AbstractControl<string>): ValidationErrors | null {
  const value = parsePercent(control.value);
  return value === undefined || value === 0 ? { server: { key: 'assets.dialog.rateInvalid', params: {} } } : null;
}

/**
 * "Editar" of an asset (UC-AST-005): its texts, its class and own rate (never above the class's, BR-AST-002, provisional a-76), its
 * business line (for who reads the dimensions), its start month and, for an opening asset, its acquisition date and opening amounts
 * (BR-AST-008). An invoice asset keeps what its invoice line set (E11) and a depreciated asset what its depreciation froze (E12,
 * slice 19a stage 4): those fields show disabled, with a note saying why. The code, the branch and the cost centre are not changed here (a move is slice 19b's transfer). Sends only what
 * changed with the version shown as `If-Match`; on a `412` it reloads the asset and keeps what the user typed; every field error
 * goes under its field. Closes with the saved asset.
 */
@Component({
  selector: 'bba-asset-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    SelectComponent,
    ComboboxComponent,
    DateInputComponent,
    MoneyInputComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'assets.dialog.title' | translate: { code: baseline().code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        @for (note of notes; track note) {
          <p class="text-secondary note" [attr.data-testid]="'dialog-note-' + note">{{ 'assets.dialog.' + note | translate }}</p>
        }
        <div class="form-stack">
          <bba-field
            [label]="'assets.common.description' | translate"
            [control]="form.controls.description"
            [maxLength]="limits.description"
            name="description"
          />
          <div class="pair">
            <bba-field
              [label]="'assets.common.serial' | translate"
              [control]="form.controls.serial"
              [maxLength]="limits.serial"
              name="serial"
            />
            <bba-field
              data-testid="custodian"
              [label]="'assets.common.custodian' | translate"
              [control]="form.controls.custodian"
              [maxLength]="limits.custodian"
              name="custodian"
            />
          </div>
          <div class="pair">
            <bba-field
              [label]="'assets.common.previousCode' | translate"
              [control]="form.controls.previousCode"
              [maxLength]="limits.previousCode"
              name="previousCode"
            />
            <bba-field
              [label]="'assets.common.reference' | translate"
              [control]="form.controls.reference"
              [maxLength]="limits.reference"
              name="reference"
            />
          </div>
          <div class="pair">
            <bba-select
              data-testid="class"
              [label]="'assets.common.class' | translate"
              [control]="form.controls.classId"
              [options]="classOptions"
            />
            <bba-field
              data-testid="rate"
              [label]="'assets.dialog.rate' | translate"
              [control]="form.controls.rate"
              inputMode="decimal"
              [hint]="'assets.dialog.rateHint' | translate: { max: classRate() }"
              name="rate"
            />
          </div>
          @if (readDimensions) {
            <bba-combobox
              data-testid="business-line"
              [label]="'assets.common.businessLine' | translate"
              [control]="form.controls.businessLineId"
              [options]="businessLines()"
              [hint]="'assets.dialog.businessLineHint' | translate"
            />
          }
          <div class="pair">
            <bba-date-input
              [label]="'assets.common.acquisitionDate' | translate"
              [control]="form.controls.acquisitionDate"
              [max]="today"
              name="acquisitionDate"
            />
            <bba-field
              [label]="'assets.common.startMonth' | translate"
              [control]="form.controls.startMonth"
              [hint]="'assets.dialog.monthHint' | translate"
              name="startMonth"
            />
          </div>
          <div class="pair">
            <bba-money-input [label]="'assets.common.cost' | translate" [control]="form.controls.cost" name="cost" />
            <bba-money-input
              [label]="'assets.common.openingAccumulated' | translate"
              [control]="form.controls.openingAccumulated"
              name="openingAccumulated"
            />
          </div>
          <bba-field
            [label]="'assets.common.depreciatedThrough' | translate"
            [control]="form.controls.depreciatedThrough"
            [hint]="'assets.dialog.depreciatedThroughHint' | translate"
            name="depreciatedThrough"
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
        <bba-button variant="text" [label]="'assets.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="check"
          data-testid="save-asset"
          [label]="'assets.dialog.save' | translate"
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
    .note {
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
export class AssetDialog implements OnInit {
  private readonly data = inject<AssetDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<AssetDialog, FixedAssetResponse>>(MatDialogRef);
  private readonly api = inject(AstApi);
  private readonly dim = inject(DimApi);
  protected readonly readDimensions = inject(SessionStore).can('dimension.read');

  protected readonly limits = LIMITS;
  protected readonly today = todayInGuatemala();
  protected readonly baseline = signal(this.data.asset);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly businessLines = signal<ComboOption[]>([]);
  protected readonly classOptions: SelectOption[] = this.data.classes
    .filter((type) => type.active || type.id === this.data.asset.class.id)
    .map((type) => ({ value: type.id, label: `${type.code} ${type.name} (${rateText(type.rateBp)})` }));

  protected readonly form = new FormGroup({
    description: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    serial: new FormControl('', { nonNullable: true }),
    custodian: new FormControl('', { nonNullable: true }),
    previousCode: new FormControl('', { nonNullable: true }),
    reference: new FormControl('', { nonNullable: true }),
    classId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    rate: new FormControl('', { nonNullable: true, validators: [Validators.required, percentValidator] }),
    businessLineId: new FormControl<string | null>(null),
    acquisitionDate: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    startMonth: new FormControl('', { nonNullable: true, validators: [Validators.required, monthValidator] }),
    cost: new FormControl<number | null>(null, { validators: [Validators.required] }),
    openingAccumulated: new FormControl<number | null>(null, { validators: [Validators.required] }),
    depreciatedThrough: new FormControl('', { nonNullable: true, validators: [monthValidator] })
  });

  /** Why some fields are disabled: an invoice asset (E11), a depreciated one (E12). */
  protected readonly notes: string[] = [
    ...(this.data.asset.origin === 'FACTURA' ? ['invoiceNote'] : []),
    ...(this.data.frozen ? ['frozenNote'] : [])
  ];

  constructor() {
    this.fill(this.data.asset);
    const fixed = new Set<string>([
      ...(this.data.asset.origin === 'FACTURA' ? INVOICE_FIELDS : []),
      ...(this.data.frozen ? FROZEN_FIELDS : [])
    ]);
    for (const field of fixed) this.form.get(field)?.disable({ emitEvent: false });
    // A3: a new class brings its own rate, which the user may then lower (never above it, BR-AST-002).
    this.form.controls.classId.valueChanges.pipe(takeUntilDestroyed()).subscribe((id) => {
      const type = this.data.classes.find((c) => c.id === id);
      if (type) this.form.controls.rate.setValue(percentText(type.rateBp));
    });
  }

  ngOnInit(): void {
    if (this.readDimensions) void this.loadBusinessLines();
  }

  protected classRate(): string {
    const type = this.data.classes.find((c) => c.id === this.form.controls.classId.value);
    return type ? rateText(type.rateBp) : '—';
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const current = this.baseline();
    const body = this.diff(current);
    if (Object.keys(body).length === 0) {
      this.dialogRef.close(current);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.updateFixedAsset({ path: { id: current.id }, header: { 'If-Match': `"${current.version}"` } }, body)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E9: the next save compares with what is stored now and sends its version; what the user typed stays.
        try {
          this.baseline.set(await firstValueFrom(this.api.getFixedAsset({ path: { id: current.id } })));
        } catch {
          // The conflict is said below either way.
        }
        this.failure.set({ key: 'assets.dialog.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field === 'rateBp' ? 'rate' : field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else if (failure.code === 'AST_DIMENSION_REQUIRED') {
        this.failure.set({ key: `assets.dialog.dimensionRequired.${String(failure.params['dimension'] ?? '')}`, params: {} });
      } else if (failure.code === 'JRN_PERIOD_CLOSED' || failure.code === 'JRN_PERIOD_MISSING') {
        this.failure.set({ key: `assets.periodRefused.${failure.code}`, params: { month: periodText(failure.params) } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  private fill(asset: FixedAssetResponse): void {
    this.form.setValue({
      description: asset.description,
      serial: asset.serial ?? '',
      custodian: asset.custodian ?? '',
      previousCode: asset.previousCode ?? '',
      reference: asset.reference ?? '',
      classId: asset.class.id,
      rate: percentText(asset.rateBp),
      businessLineId: asset.businessLine?.id ?? null,
      acquisitionDate: asset.acquisitionDate,
      startMonth: monthText(asset.startMonth),
      cost: asset.cost,
      openingAccumulated: asset.openingAccumulated,
      depreciatedThrough: monthText(asset.depreciatedThrough)
    });
  }

  /** UC-AST-005: only what differs from the asset as stored; an emptied optional text or business line as null. */
  private diff(asset: FixedAssetResponse): FixedAssetPatchRequest {
    const v = this.form.getRawValue();
    const body: Record<string, unknown> = {};
    for (const field of TEXT_FIELDS) {
      const value = v[field].trim();
      if (value !== (asset[field] ?? '')) body[field] = value === '' && field !== 'description' ? null : value;
    }
    if (v.classId && v.classId !== asset.class.id) body['classId'] = v.classId;
    const rate = parsePercent(v.rate);
    if (typeof rate === 'number' && (rate !== asset.rateBp || body['classId'])) body['rateBp'] = rate;
    if (this.readDimensions && (v.businessLineId ?? null) !== (asset.businessLine?.id ?? null)) body['businessLineId'] = v.businessLineId;
    if (v.acquisitionDate !== asset.acquisitionDate) body['acquisitionDate'] = v.acquisitionDate;
    const start = parseMonthText(v.startMonth);
    if (start && start !== asset.startMonth) body['startMonth'] = start;
    if (v.cost !== null && v.cost !== asset.cost) body['cost'] = v.cost;
    if (v.openingAccumulated !== null && v.openingAccumulated !== asset.openingAccumulated)
      body['openingAccumulated'] = v.openingAccumulated;
    const through = v.depreciatedThrough.trim() === '' ? null : parseMonthText(v.depreciatedThrough);
    if (through !== (asset.depreciatedThrough ?? null)) body['depreciatedThrough'] = through;
    return body as FixedAssetPatchRequest;
  }

  /** The business lines the asset may name (`dimension.read`): the active ones and the one it names now. */
  private async loadBusinessLines(): Promise<void> {
    try {
      const answer = await firstValueFrom(
        this.dim.listDimensionValues({ path: { kind: 'business-lines' }, query: { active: true, size: DIMENSION_SIZE } })
      );
      const options: ComboOption[] = answer.items.map((value) => ({ value: value.id, code: value.code, label: value.name }));
      const kept = this.data.asset.businessLine;
      if (kept && !options.some((option) => option.value === kept.id)) options.push({ value: kept.id, code: kept.code, label: kept.name });
      this.businessLines.set(options);
    } catch {
      // Without the list the picker stays empty; the asset keeps its line.
    }
  }
}

/** A refused period's month as `MM/YYYY` from the API's `year` and `month` params. */
export function periodText(params: Readonly<Record<string, unknown>>): string {
  return `${String(params['month'] ?? '').padStart(2, '0')}/${String(params['year'] ?? '')}`;
}
