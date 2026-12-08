import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { FixedAssetCompleteRequest, FixedAssetResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { DimApi } from '@bba/api/dim';
import { errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS, monthAfter, monthText, parseMonthText, rateText } from '../asset-rules';
import { periodText } from './asset-dialog';

/** The pending asset the dialog completes: what the master's row or the asset's page already has. */
export interface CompleteDialogData {
  readonly asset: {
    readonly id: string;
    readonly code: string;
    readonly description: string;
    readonly acquisitionDate: string;
    readonly cost: number;
    readonly version: number;
    readonly class: { readonly id: string; readonly code: string; readonly name: string; readonly rateBp: number };
  };
}

const DIMENSION_SIZE = 200;

function monthValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  return text === '' || parseMonthText(text) ? null : { server: { key: 'assets.dialog.monthInvalid', params: {} } };
}

/**
 * "Completar" of a pending asset (UC-AST-004): its class shown read only (the invoice line's account set it, BR-AST-007), its branch
 * and cost centre (required), its business line (optional; required when the class's expense account asks for one), its start month
 * (the month after the acquisition by default, provisional a-68 c) and its description. The version shown goes as `If-Match`; a `412`
 * says so and the next try sends the stored version. Every field error goes under its field. Closes with the completed asset.
 */
@Component({
  selector: 'bba-complete-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    ComboboxComponent,
    KeyValueComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'assets.complete.title' | translate: { code: asset.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'assets.complete.intro' | translate }}</p>
        <bba-key-value data-testid="complete-facts" [items]="facts" />
        <div class="form-stack">
          <div class="pair">
            <bba-combobox
              data-testid="complete-branch"
              [label]="'assets.common.branch' | translate"
              [control]="form.controls.branchId"
              [options]="branches()"
            />
            <bba-combobox
              data-testid="complete-cost-center"
              [label]="'assets.common.costCenter' | translate"
              [control]="form.controls.costCenterId"
              [options]="centers()"
            />
          </div>
          <bba-combobox
            data-testid="complete-business-line"
            [label]="'assets.common.businessLine' | translate"
            [control]="form.controls.businessLineId"
            [options]="businessLines()"
            [hint]="'assets.dialog.businessLineHint' | translate"
          />
          <bba-field
            data-testid="complete-start-month"
            [label]="'assets.common.startMonth' | translate"
            [control]="form.controls.startMonth"
            [hint]="'assets.complete.monthHint' | translate"
            name="startMonth"
          />
          <bba-field
            data-testid="complete-description"
            [label]="'assets.common.description' | translate"
            [control]="form.controls.description"
            [maxLength]="limits.description"
            name="description"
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
          icon="task_alt"
          data-testid="complete-save"
          [label]="'assets.complete.save' | translate"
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
    .form-stack {
      margin-top: var(--space-3);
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
export class CompleteDialog implements OnInit {
  private readonly data = inject<CompleteDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<CompleteDialog, FixedAssetResponse>>(MatDialogRef);
  private readonly api = inject(AstApi);
  private readonly dim = inject(DimApi);

  protected readonly asset = this.data.asset;
  protected readonly limits = LIMITS;
  private readonly translate = inject(TranslateService);
  /** What completing does not change: the class the invoice line set (with its rate), the acquisition date and the cost. */
  protected readonly facts: KeyValueItem[] = [
    {
      label: this.translate.instant('assets.common.class') as string,
      value: `${this.asset.class.code} ${this.asset.class.name} (${rateText(this.asset.class.rateBp)})`
    },
    { label: this.translate.instant('assets.common.acquisitionDate') as string, value: formatDate(this.asset.acquisitionDate) },
    { label: this.translate.instant('assets.common.cost') as string, value: formatMoney(this.asset.cost) }
  ];
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly centers = signal<ComboOption[]>([]);
  protected readonly businessLines = signal<ComboOption[]>([]);
  /** The version the next try sends: the one shown, or the stored one after a `412`. */
  private version = this.asset.version;

  protected readonly form = new FormGroup({
    branchId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    costCenterId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    businessLineId: new FormControl<string | null>(null),
    startMonth: new FormControl(monthText(monthAfter(this.asset.acquisitionDate)), {
      nonNullable: true,
      validators: [Validators.required, monthValidator]
    }),
    description: new FormControl(this.asset.description, { nonNullable: true, validators: [Validators.required] })
  });

  ngOnInit(): void {
    void this.loadDimensions();
  }

  protected cancel(): void {
    if (!this.saving()) this.dialogRef.close();
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const v = this.form.getRawValue();
    const description = v.description.trim();
    const body: FixedAssetCompleteRequest = {
      classId: this.asset.class.id,
      branchId: v.branchId!,
      costCenterId: v.costCenterId!,
      businessLineId: v.businessLineId ?? null,
      startMonth: parseMonthText(v.startMonth)!,
      ...(description !== this.asset.description ? { description } : {})
    } as FixedAssetCompleteRequest;
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(
        this.api.completeFixedAsset({ path: { id: this.asset.id }, header: { 'If-Match': `"${this.version}"` } }, body)
      );
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'VERSION_CONFLICT') {
        // E10: another person changed it; the next try sends the stored version (a completed asset then answers E4).
        const current = Number(failure.params['current']);
        if (Number.isInteger(current)) this.version = current;
        this.failure.set({ key: 'assets.complete.conflict', params: {} });
      } else if (failure.fieldErrors.length > 0) {
        for (const field of failure.fieldErrors) {
          const control = this.form.get(field.field);
          control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
          control?.markAsTouched();
        }
        const first = failure.fieldErrors[0];
        this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
      } else if (failure.code === 'AST_DIMENSION_REQUIRED') {
        this.failure.set({ key: `assets.dialog.dimensionRequired.${String(failure.params['dimension'] ?? '')}`, params: {} });
      } else if (failure.code === 'JRN_PERIOD_CLOSED' || failure.code === 'JRN_PERIOD_MISSING') {
        this.failure.set({ key: `assets.complete.periodRefused.${failure.code}`, params: { month: periodText(failure.params) } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: failure.params });
      }
      this.saving.set(false);
      this.dialogRef.disableClose = false;
    }
  }

  /** The active branches, cost centres and business lines (`dimension.read`; the page offers "Completar" only with it). */
  private async loadDimensions(): Promise<void> {
    const kinds = ['branches', 'cost-centers', 'business-lines'] as const;
    try {
      const [branches, centers, lines] = await Promise.all(
        kinds.map((kind) => firstValueFrom(this.dim.listDimensionValues({ path: { kind }, query: { active: true, size: DIMENSION_SIZE } })))
      );
      const options = (items: { id: string; code: string; name: string }[]): ComboOption[] =>
        items.map((value) => ({ value: value.id, code: value.code, label: value.name }));
      this.branches.set(options(branches.items));
      this.centers.set(options(centers.items));
      this.businessLines.set(options(lines.items));
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }
}
