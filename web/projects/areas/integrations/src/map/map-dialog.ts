import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, type ValidationErrors, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import type { DteItemMapResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { InvApi } from '@bba/api/inv';
import { type ApiError, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  FieldComponent,
  KeyValueComponent,
  SpinnerComponent
} from '@bba/ui';
import { loadProducts, productOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ifMatch } from '../dte-rules';
import { MAX_FACTOR, factorOf } from './map-rules';

/** The key to save and what it maps to now, if anything. */
export interface MapDialogData {
  readonly issuerNit: string;
  readonly description: string;
  readonly unit: string;
  /** The key's equivalence now: its version, item and factor; null for a key with none (`If-Match: "0"`). */
  readonly current: { readonly version: number; readonly productId: string; readonly factor: number } | null;
}

function factorValid(control: FormControl<string>): ValidationErrors | null {
  const text = control.value ?? '';
  if (text.trim() === '') return null;
  return factorOf(text) === null ? { server: { key: 'integrations.map.factorInvalid', params: { max: MAX_FACTOR } } } : null;
}

/**
 * "Guardar equivalencia" (UC-INT-012): the supplier's NIT, description and unit (the key, read only), the item (an active good for
 * purchase, searched by code or name) and "Unidades base por unidad del DTE" (1 by default, 1 to 100 000). Saving asks "¿Guardar
 * equivalencia para este NIT, descripción y unidad en futuras compras?" and sends the key's version (`"0"` when it has none; the
 * interceptor has no id to send it by). Closes with the saved equivalence; a `412` says another person saved the key since and
 * closes so the host reads it again.
 */
@Component({
  selector: 'bba-dte-map-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    FieldComponent,
    KeyValueComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ (data.current ? 'integrations.map.update' : 'integrations.map.save') | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <bba-key-value data-testid="map-key" [items]="facts" />
          @if (loading()) {
            <bba-spinner [label]="'integrations.map.loading' | translate" />
          } @else if (loadError(); as error) {
            <bba-banner tone="danger">{{ errorText(error) }}</bba-banner>
          } @else {
            <bba-combobox
              data-testid="map-product"
              [label]="'integrations.map.product' | translate"
              [control]="form.controls.productId"
              [options]="products()"
            />
            <bba-field
              data-testid="map-factor"
              inputMode="numeric"
              [label]="'integrations.map.factor' | translate"
              [hint]="'integrations.map.factorHint' | translate"
              [control]="form.controls.factor"
            />
          }
          @if (failure(); as text) {
            <bba-banner tone="danger" data-testid="map-failure">{{ text }}</bba-banner>
          }
        </div>
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'integrations.common.close' | translate" [disabled]="saving()" (clicked)="close()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="link"
          data-testid="map-save"
          [label]="'integrations.map.confirmSave' | translate"
          [loading]="saving()"
          [disabled]="saving() || loading() || !!loadError()"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    form {
      display: contents;
    }
  `
})
export class MapDialog implements OnInit {
  protected readonly data = inject<MapDialogData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<MapDialog, DteItemMapResponse | 'conflict' | undefined>>(MatDialogRef);
  private readonly api = inject(IntApi);
  private readonly inventory = inject(InvApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);

  protected readonly form = new FormGroup({
    productId: new FormControl<string | null>(this.data.current?.productId ?? null, Validators.required),
    factor: new FormControl(String(this.data.current?.factor ?? 1), {
      nonNullable: true,
      validators: [Validators.required, factorValid]
    })
  });
  protected readonly products = signal<ComboOption[]>([]);
  protected readonly loading = signal(true);
  protected readonly loadError = signal<ApiError | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<string | null>(null);
  /** The confirmation is open: no second one. Not `saving`, which would take the focus Material gives back on "Cancelar". */
  private asking = false;
  protected readonly facts = [
    { label: this.t('map.nit'), value: this.data.issuerNit },
    { label: this.t('map.description'), value: this.data.description },
    { label: this.t('map.unit'), value: this.data.unit || '—' }
  ];

  ngOnInit(): void {
    void this.start();
  }

  private async start(): Promise<void> {
    try {
      this.products.set(productOptions(await loadProducts(this.inventory)));
    } catch (error) {
      this.loadError.set(toApiError(error));
    } finally {
      this.loading.set(false);
    }
  }

  protected async save(): Promise<void> {
    if (this.saving() || this.asking) return;
    this.form.markAllAsTouched();
    const productId = this.form.controls.productId.value;
    const factor = factorOf(this.form.controls.factor.value);
    if (this.form.invalid || !productId || factor === null) return;
    this.asking = true;
    const ok = await firstValueFrom(
      this.confirm.confirm({
        title: 'integrations.map.confirmTitle',
        message: 'integrations.map.confirmMessage',
        confirmLabel: 'integrations.map.confirmSave',
        icon: 'link'
      })
    );
    this.asking = false;
    if (!ok) return;
    // Stays locked through the close: unlocked only when nothing was saved.
    this.saving.set(true);
    this.failure.set(null);
    try {
      const saved = await firstValueFrom(
        this.api.saveDteItemMap(
          { header: { 'If-Match': ifMatch(this.data.current?.version ?? 0) } },
          {
            issuerNit: this.data.issuerNit,
            description: this.data.description,
            unit: this.data.unit,
            kind: 'B',
            productId,
            factor
          }
        )
      );
      this.ref.close(saved);
    } catch (error) {
      const refused = toApiError(error);
      if (refused.code === 'VERSION_CONFLICT') {
        this.ref.close('conflict');
        return;
      }
      this.failure.set(this.errorText(refused));
      this.saving.set(false);
    }
  }

  protected errorText(error: ApiError): string {
    const params = { ...error.params };
    if (typeof params['reason'] === 'string') params['reason'] = this.t(`map.reason.${params['reason']}`);
    return this.translate.instant(errorKey(error.code), params) as string;
  }

  protected close(): void {
    this.ref.close();
  }

  private t(key: string): string {
    return this.translate.instant(`integrations.${key}`) as string;
  }
}
