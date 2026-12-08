import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { FixedAssetClassResponse, FixedAssetResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LIMITS, monthText, rateText } from '../asset-rules';
import { AssetDialog, type AssetDialogData } from './asset-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; asset: FixedAssetResponse };

/**
 * An asset's page (UC-AST-003): its data, its location, its values (the opening amount, the accumulated depreciation and the book
 * value at today), its class's three accounts, and its monthly depreciation (empty until slice 19a stage 4). For who holds
 * `fixed_asset.update`, "Editar" (UC-AST-005) and, on an `ACTIVO` asset, "Anular" with a reason (A2, decision 9: an opening asset
 * loaded by mistake; it posted nothing, so whoever loaded it may void it). Once voided, the reason, who and when.
 */
@Component({
  selector: 'bba-asset-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.asset.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'assets.register.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'assets.asset.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (asset(); as a) {
          <bba-page-header [title]="a.code" [subtitle]="a.description">
            <div meta>
              <bba-status-tag
                data-testid="asset-status"
                [tone]="a.status === 'ACTIVO' ? 'success' : 'neutral'"
                [label]="'assets.status.' + a.status | translate"
              />
            </div>
            <div actions class="actions">
              <bba-button variant="text" icon="arrow_back" [label]="'assets.asset.back' | translate" (clicked)="back()" />
              @if (session.can('fixed_asset.update') && a.status === 'ACTIVO') {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit"
                  [label]="'assets.asset.edit' | translate"
                  (clicked)="edit()"
                />
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void"
                  [label]="'assets.asset.void' | translate"
                  (clicked)="voidAsset()"
                />
              }
            </div>
          </bba-page-header>

          @if (a.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'assets.asset.voidedNote'
                | translate: { date: instant(a.voidedAt ?? ''), name: a.voidedByName ?? '—', reason: a.voidReason ?? '' }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'assets.asset.data' | translate">
              <bba-key-value data-testid="asset-data" [items]="dataItems()" />
            </bba-card>
            <bba-card [heading]="'assets.asset.values' | translate">
              <bba-key-value data-testid="asset-values" [items]="valueItems()" />
            </bba-card>
            <bba-card [heading]="'assets.asset.accounts' | translate">
              <bba-key-value data-testid="asset-accounts" [items]="accountItems()" />
            </bba-card>
            <bba-card [heading]="'assets.asset.depreciation' | translate">
              @if (a.depreciation.length === 0) {
                <bba-empty-state data-testid="depreciation-empty" icon="inbox" [title]="'assets.asset.noDepreciation' | translate" />
              } @else {
                <bba-table data-testid="depreciation" [label]="'assets.asset.depreciation' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'assets.asset.month' | translate }}</th>
                      <th scope="col">{{ 'assets.asset.entry' | translate }}</th>
                      <th scope="col" class="num">{{ 'assets.asset.amount' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (month of a.depreciation; track month.runId) {
                      <tr>
                        <td>{{ month.month.toString().padStart(2, '0') }}/{{ month.year }}</td>
                        <td class="mono">{{ month.entryNumber }}</td>
                        <td class="num">{{ money(month.amount) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            </bba-card>
          </div>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .sections {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--space-4);
      @include bp.down(md) {
        grid-template-columns: 1fr;
      }
    }
  `
})
export class AssetPage {
  readonly id = input.required<string>();

  private readonly api = inject(AstApi);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly confirmation = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly asset = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.asset : null;
  });
  private classes: FixedAssetClassResponse[] | null = null;
  private busy = false;

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const a = this.asset();
    if (!a) return [];
    return [
      { label: this.t('common.code'), value: a.code, mono: true },
      { label: this.t('common.previousCode'), value: a.previousCode ?? null, mono: true },
      { label: this.t('common.description'), value: a.description },
      { label: this.t('common.serial'), value: a.serial ?? null, mono: true },
      { label: this.t('common.custodian'), value: a.custodian ?? null },
      { label: this.t('common.reference'), value: a.reference ?? null },
      { label: this.t('asset.origin'), value: this.label(`origin.${a.origin}`, a.origin) },
      { label: this.t('common.class'), value: `${a.class.code} ${a.class.name}` },
      { label: this.t('asset.rate'), value: `${rateText(a.rateBp)} (${this.t('asset.classRate', { rate: rateText(a.class.rateBp) })})` },
      { label: this.t('common.branch'), value: a.branch ? `${a.branch.code} ${a.branch.name}` : null },
      { label: this.t('common.costCenter'), value: a.costCenter ? `${a.costCenter.code} ${a.costCenter.name}` : null },
      { label: this.t('common.businessLine'), value: a.businessLine ? `${a.businessLine.code} ${a.businessLine.name}` : null },
      { label: this.t('asset.loadedBy'), value: `${a.createdByName ?? '—'} · ${formatInstant(a.createdAt)}` }
    ];
  });

  protected readonly valueItems = computed<KeyValueItem[]>(() => {
    const a = this.asset();
    if (!a) return [];
    return [
      { label: this.t('common.acquisitionDate'), value: formatDate(a.acquisitionDate) },
      { label: this.t('common.cost'), value: formatMoney(a.cost) },
      { label: this.t('common.startMonth'), value: monthText(a.startMonth) },
      { label: this.t('common.openingAccumulated'), value: formatMoney(a.openingAccumulated) },
      { label: this.t('common.depreciatedThrough'), value: monthText(a.depreciatedThrough) || null },
      { label: this.t('asset.firstMonth'), value: monthText(a.firstMonth) || this.t('asset.fullyDepreciated') },
      { label: this.t('common.accumulated'), value: formatMoney(a.accumulated) },
      { label: this.t('common.bookValue'), value: formatMoney(a.bookValue) }
    ];
  });

  protected readonly accountItems = computed<KeyValueItem[]>(() => {
    const a = this.asset();
    if (!a) return [];
    return [
      { label: this.t('classes.assetAccount'), value: `${a.assetAccount.code} ${a.assetAccount.name}` },
      { label: this.t('classes.accumulatedAccount'), value: `${a.accumulatedAccount.code} ${a.accumulatedAccount.name}` },
      { label: this.t('classes.expenseAccount'), value: `${a.expenseAccount.code} ${a.expenseAccount.name}` }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(value: string): string {
    return value ? formatInstant(value) : '—';
  }

  protected back(): void {
    void this.router.navigate(['/activos-fijos/maestro']);
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const asset = await firstValueFrom(this.api.getFixedAsset({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', asset });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async edit(): Promise<void> {
    const asset = this.asset();
    if (!asset || this.busy) return;
    this.busy = true;
    try {
      this.classes ??= (await firstValueFrom(this.api.listFixedAssetClasses())).items;
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      return;
    } finally {
      this.busy = false;
    }
    const saved = await firstValueFrom(
      this.dialog
        .open<AssetDialog, AssetDialogData, FixedAssetResponse>(AssetDialog, {
          ...dialogSize('lg'),
          data: { asset, classes: this.classes },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) {
      if (saved.version !== asset.version) this.toast.success('assets.asset.saved');
      this.load.set({ state: 'ready', asset: saved });
    }
  }

  /** A2: `ANULADO` with a reason; the version on screen goes as `If-Match`, a `412` reloads the page. */
  protected async voidAsset(): Promise<void> {
    const asset = this.asset();
    if (!asset) return;
    const result: { saved: FixedAssetResponse | null } = { saved: null };
    const done = await firstValueFrom(
      this.confirmation.confirm({
        title: 'assets.asset.confirm.title',
        message: 'assets.asset.confirm.message',
        warning: 'assets.asset.confirm.warning',
        params: { code: asset.code },
        tone: 'warn',
        icon: 'block',
        confirmLabel: 'assets.asset.confirm.confirm',
        reason: { label: 'assets.asset.confirm.reason', maxLength: LIMITS.reason },
        action: async (reason) => {
          result.saved = await firstValueFrom(
            this.api.updateFixedAsset(
              { path: { id: asset.id }, header: { 'If-Match': `"${asset.version}"` } },
              { status: 'ANULADO', reason: reason.trim() }
            )
          );
        }
      })
    );
    if (done && result.saved) {
      this.toast.success('assets.asset.voided', { code: asset.code });
      this.load.set({ state: 'ready', asset: result.saved });
    } else if (!done) {
      // A refusal is said in the dialog; a conflict leaves the page stale, so it is read again.
      void this.refreshQuietly(asset.id);
    }
  }

  private async refreshQuietly(id: string): Promise<void> {
    try {
      const fresh = await firstValueFrom(this.api.getFixedAsset({ path: { id } }));
      if (fresh.version !== this.asset()?.version) this.load.set({ state: 'ready', asset: fresh });
    } catch {
      // The page keeps what it shows.
    }
  }

  private label(key: string, raw: string): string {
    const full = `assets.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`assets.${key}`, params) as string;
  }
}
