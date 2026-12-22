import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { FixedAssetMovementRequest, FixedAssetMovementResponse, FixedAssetResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { DimApi } from '@bba/api/dim';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  FieldComponent,
  type KeyValueItem,
  KeyValueComponent,
  MoneyInputComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS, WRITE_OFF_CAUSES, needsEvidence, validSalePrice } from '../asset-rules';

/** The asset the dialog moves and which movement: a transfer (UC-AST-011), a write-off (BR-AST-015) or a sale's authorisation (BR-AST-017). */
export interface MovementDialogData {
  readonly asset: Pick<FixedAssetResponse, 'id' | 'code' | 'description' | 'branch' | 'costCenter' | 'custodian' | 'bookValue'>;
  readonly kind: 'TRASLADO' | 'BAJA' | 'VENTA';
}

const DIMENSION_SIZE = 200;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/**
 * "Trasladar" and "Dar de baja" on an `ACTIVO` asset's page (UC-AST-011). Both show "Ubicación actual" and ask "Motivo". A transfer
 * asks "Sucursal destino" and "Centro de costo destino" (active values, `dimension.read`) and "Nuevo custodio" (optional: empty keeps
 * the asset's, A1). A write-off asks "Causa", "Fecha del hecho" (not after today, E10) and "Referencia de evidencia" (required for a
 * theft or a loss). A sale's authorisation asks "Precio mínimo de venta" (cents, IVA included, 1 or more; slice 19c). The request is sent with one `Idempotency-Key` kept across a retry of the same form and renewed after a refusal;
 * every field error goes under its field, any other refusal on the dialog's error line. Closes with the movement `PENDIENTE`.
 */
@Component({
  selector: 'bba-movement-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    ButtonComponent,
    FieldComponent,
    ComboboxComponent,
    SelectComponent,
    DateInputComponent,
    KeyValueComponent,
    MoneyInputComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'assets.movement.dialog.title.' + kind | translate: { code: asset.code } }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <p class="text-secondary intro">{{ 'assets.movement.dialog.intro.' + kind | translate }}</p>
        <bba-key-value data-testid="movement-from" [items]="facts" />
        <div class="form-stack">
          @if (kind === 'TRASLADO') {
            <div class="pair">
              <bba-combobox
                data-testid="movement-branch"
                [label]="'assets.movement.dialog.toBranch' | translate"
                [control]="form.controls.toBranchId"
                [options]="branches()"
              />
              <bba-combobox
                data-testid="movement-cost-center"
                [label]="'assets.movement.dialog.toCostCenter' | translate"
                [control]="form.controls.toCostCenterId"
                [options]="centers()"
              />
            </div>
            <bba-field
              data-testid="movement-custodian"
              [label]="'assets.movement.dialog.toCustodian' | translate"
              [control]="form.controls.toCustodian"
              [maxLength]="limits.custodian"
              [hint]="'assets.movement.dialog.custodianHint' | translate"
              name="toCustodian"
            />
          } @else if (kind === 'VENTA') {
            <bba-money-input
              data-testid="movement-price"
              [label]="'assets.movement.dialog.price' | translate"
              [control]="form.controls.price"
              [hint]="'assets.movement.dialog.priceHint' | translate"
              infoTip="assets.movement.dialog.priceTip"
              name="price"
            />
          } @else {
            <div class="pair">
              <bba-select
                data-testid="movement-cause"
                [label]="'assets.movement.dialog.cause' | translate"
                [control]="form.controls.cause"
                [options]="causeOptions"
              />
              <bba-date-input
                data-testid="movement-occurred-on"
                [label]="'assets.movement.dialog.occurredOn' | translate"
                [control]="form.controls.occurredOn"
                [max]="today"
                name="occurredOn"
              />
            </div>
            <bba-field
              data-testid="movement-evidence"
              [label]="'assets.movement.dialog.evidence' | translate"
              [control]="form.controls.evidenceReference"
              [maxLength]="limits.reference"
              [hint]="
                (evidenceRequired() ? 'assets.movement.dialog.evidenceRequired' : 'assets.movement.dialog.evidenceOptional') | translate
              "
              name="evidenceReference"
            />
          }
          <bba-field
            data-testid="movement-reason"
            [label]="'assets.movement.dialog.reason' | translate"
            [control]="form.controls.reason"
            [maxLength]="limits.reason"
            [multiline]="true"
            name="reason"
          />
        </div>
        @if (failure(); as failure) {
          <div class="form-error" role="alert" data-testid="movement-error">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failure.key | translate: failure.params }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-reason data-testid="movement-blocked" [text]="sameLocation() ? 'assets.movement.dialog.sameLocation' : null" />
        <bba-button variant="text" [label]="'assets.dialog.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          [tone]="kind === 'BAJA' ? 'warn' : 'default'"
          [icon]="icon"
          [disabled]="sameLocation()"
          data-testid="movement-save"
          [label]="'assets.movement.dialog.save.' + kind | translate"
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
export class MovementDialog implements OnInit {
  private readonly data = inject<MovementDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<MovementDialog, FixedAssetMovementResponse>>(MatDialogRef);
  private readonly api = inject(AstApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly asset = this.data.asset;
  protected readonly kind = this.data.kind;
  protected readonly limits = LIMITS;
  protected readonly today = todayInGuatemala();
  protected readonly icon = this.data.kind === 'BAJA' ? 'playlist_remove' : this.data.kind === 'VENTA' ? 'sell' : 'swap_horiz';
  private readonly key = new IdempotencyKey();

  /** Where the asset is now: the movement's `from` (UC-AST-011 step 1, "Ubicación actual"). */
  protected readonly facts: KeyValueItem[] = [
    // What a sale's minimum price and a write-off's loss are set against (ASSETS-02).
    ...(this.data.kind === 'TRASLADO' ? [] : [{ label: this.t('common.bookValue'), value: formatMoney(this.asset.bookValue) }]),
    { label: this.t('common.branch'), value: this.asset.branch ? `${this.asset.branch.code} ${this.asset.branch.name}` : null },
    {
      label: this.t('common.costCenter'),
      value: this.asset.costCenter ? `${this.asset.costCenter.code} ${this.asset.costCenter.name}` : null
    },
    { label: this.t('common.custodian'), value: this.asset.custodian ?? null }
  ];
  protected readonly causeOptions: SelectOption[] = WRITE_OFF_CAUSES.map((cause) => ({
    value: cause,
    label: this.t(`movement.cause.${cause}`)
  }));
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly branches = signal<ComboOption[]>([]);
  protected readonly centers = signal<ComboOption[]>([]);

  private readonly transfer = this.kind === 'TRASLADO';
  private readonly sale = this.kind === 'VENTA';
  protected readonly form = new FormGroup({
    price: new FormControl<number | null>(null, { validators: this.sale ? [Validators.required, positivePrice] : [] }),
    toBranchId: new FormControl<string | null>(null, { validators: this.transfer ? [Validators.required] : [] }),
    toCostCenterId: new FormControl<string | null>(null, { validators: this.transfer ? [Validators.required] : [] }),
    toCustodian: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.custodian), oneLine] }),
    cause: new FormControl<string | null>(null, { validators: this.transfer || this.sale ? [] : [Validators.required] }),
    occurredOn: new FormControl(this.transfer || this.sale ? '' : this.today, {
      nonNullable: true,
      validators: this.transfer || this.sale ? [] : [Validators.required, notAfter(this.today)]
    }),
    evidenceReference: new FormControl('', { nonNullable: true, validators: [Validators.maxLength(LIMITS.reference), oneLine] }),
    reason: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(LIMITS.reason), notBlank] })
  });
  private readonly toBranch = toSignal(this.form.controls.toBranchId.valueChanges, { initialValue: null });
  private readonly toCenter = toSignal(this.form.controls.toCostCenterId.valueChanges, { initialValue: null });
  /** A transfer to where the asset already is moves nothing: said beside the button, which stays off (UX-1). */
  protected readonly sameLocation = computed(
    () =>
      this.transfer &&
      !!this.toBranch() &&
      !!this.toCenter() &&
      this.toBranch() === this.asset.branch?.id &&
      this.toCenter() === this.asset.costCenter?.id
  );
  private readonly cause = toSignal(this.form.controls.cause.valueChanges, { initialValue: null });
  protected readonly evidenceRequired = computed(() => needsEvidence(this.cause()));

  ngOnInit(): void {
    if (this.transfer) void this.loadDimensions();
    // A theft or a loss asks for its evidence (BR-AST-015); another cause keeps it optional.
    this.form.controls.cause.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((cause) => {
      const evidence = this.form.controls.evidenceReference;
      evidence.setValidators([Validators.maxLength(LIMITS.reference), oneLine, ...(needsEvidence(cause) ? [notBlank] : [])]);
      evidence.updateValueAndValidity({ emitEvent: false });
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
    const reason = v.reason.trim();
    const body: FixedAssetMovementRequest = this.sale
      ? { assetId: this.asset.id, kind: 'VENTA', reason, price: v.price! }
      : this.transfer
        ? {
            assetId: this.asset.id,
            kind: 'TRASLADO',
            reason,
            toBranchId: v.toBranchId!,
            toCostCenterId: v.toCostCenterId!,
            ...(v.toCustodian.trim() !== '' ? { toCustodian: v.toCustodian.trim() } : {})
          }
        : {
            assetId: this.asset.id,
            kind: 'BAJA',
            reason,
            cause: v.cause as FixedAssetMovementRequest['cause'],
            occurredOn: v.occurredOn,
            ...(v.evidenceReference.trim() !== '' ? { evidenceReference: v.evidenceReference.trim() } : {})
          };
    this.saving.set(true);
    this.failure.set(null);
    this.dialogRef.disableClose = true;
    try {
      const saved = await firstValueFrom(this.api.requestFixedAssetMovement({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.dialogRef.close(saved);
    } catch (error) {
      const failure = toApiError(error);
      // A refusal is final for this body: the next try is a new request. A lost answer or a lock wait keeps the key (E8, E9).
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key.renew();
      if (failure.fieldErrors.length > 0) {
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

  /** The active branches and cost centres a transfer may name (BR-AST-014). */
  private async loadDimensions(): Promise<void> {
    const kinds = ['branches', 'cost-centers'] as const;
    try {
      const [branches, centers] = await Promise.all(
        kinds.map((kind) => firstValueFrom(this.dim.listDimensionValues({ path: { kind }, query: { active: true, size: DIMENSION_SIZE } })))
      );
      const options = (items: { id: string; code: string; name: string }[]): ComboOption[] =>
        items.map((value) => ({ value: value.id, code: value.code, label: value.name }));
      this.branches.set(options(branches.items));
      this.centers.set(options(centers.items));
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }

  private t(key: string): string {
    return this.translate.instant(`assets.${key}`) as string;
  }
}

function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

function oneLine(control: AbstractControl<string>): ValidationErrors | null {
  return /[\r\n]/.test(control.value) ? { server: { key: 'assets.movement.dialog.oneLine', params: {} } } : null;
}

function positivePrice(control: AbstractControl<number | null>): ValidationErrors | null {
  return validSalePrice(control.value) ? null : { server: { key: 'assets.movement.dialog.priceInvalid', params: {} } };
}

function notAfter(max: string) {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    ISO.test(control.value) && control.value > max ? { server: { key: 'assets.movement.dialog.afterToday', params: {} } } : null;
}
