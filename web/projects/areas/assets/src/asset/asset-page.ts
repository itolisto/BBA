import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { FixedAssetClassResponse, FixedAssetMovementResponse, FixedAssetResponse } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError, ActionLock } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  LIMITS,
  assetTone,
  assetVoidState,
  monthText,
  movementCancelState,
  movementTone,
  movementVoidState,
  rateText,
  yearMonthText
} from '../asset-rules';
import { MovementActions } from '../movements/movement-actions';
import { AssetDialog, type AssetDialogData } from './asset-dialog';
import { CompleteDialog, type CompleteDialogData } from './complete-dialog';
import { MovementDialog, type MovementDialogData } from './movement-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; asset: FixedAssetResponse };

/**
 * An asset's page (UC-AST-003): its data, its location, its values (the opening amount, the accumulated depreciation and the book
 * value at today), its class's three accounts, and its monthly depreciation with each run's entry (since slice 19a stage 4). An
 * invoice asset (stage 2) names its supplier invoice, linked for who reads invoices. For who holds `fixed_asset.update`: on a
 * `PENDIENTE` asset "Completar" (UC-AST-004, which also needs the dimensions to choose from, `dimension.read`); on an `ACTIVO` one
 * "Editar" (UC-AST-005, the fields a live depreciation freezes shown disabled) and, on an opening asset with no live depreciation,
 * "Anular" with a reason (A2, decision 9: loaded by mistake), shown disabled with the reason to whoever loaded it (E13, BR-APR-007:
 * the user's decision 2026-12-08); an invoice asset is voided only with its invoice, E11, and a depreciated one only after its runs,
 * E12. Once voided, the reason, who and when.
 *
 * Slice 19b: for who holds `fixed_asset.move`, on an `ACTIVO` asset with no movement waiting, "Trasladar" (which also needs
 * `dimension.read`) and "Dar de baja" (UC-AST-011); a waiting movement is said in a banner that leads to "Traslados y bajas"; a
 * `BAJA` asset shows its write-off date and "Anular baja" (UC-AST-015), disabled with the reason to its requester. The section
 * "Movimientos" lists the asset's transfers and write-offs, newest first.
 */
@Component({
  selector: 'bba-asset-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    InfoTipComponent,
    KeyValueComponent,
    ReasonComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.asset.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'assets.register.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (asset(); as a) {
          <bba-page-header [title]="a.code" [subtitle]="a.description" [back]="back">
            <div meta>
              <bba-status-tag data-testid="asset-status" [tone]="tone(a.status)" [label]="'assets.status.' + a.status | translate" />
            </div>
            <div actions class="actions">
              @if (session.can('fixed_asset.update') && a.status === 'PENDIENTE' && canReadDimensions) {
                <bba-button
                  variant="filled"
                  icon="task_alt"
                  data-testid="complete"
                  [disabled]="changing.running()"
                  [label]="'assets.complete.action' | translate"
                  (clicked)="complete()"
                />
              }
              @if (session.can('fixed_asset.update') && a.status === 'ACTIVO') {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit"
                  [disabled]="changing.running()"
                  [label]="'assets.asset.edit' | translate"
                  (clicked)="edit()"
                />
                @switch (voidState(a)) {
                  @case ('allowed') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="block"
                      data-testid="void"
                      [label]="'assets.asset.void' | translate"
                      [disabled]="changing.running()"
                      (clicked)="voidAsset()"
                    />
                  }
                  @case ('author') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="block"
                      data-testid="void"
                      [label]="'assets.asset.void' | translate"
                      [disabled]="true"
                    />
                    <bba-reason data-testid="void-barred" text="assets.asset.voidBarred" />
                  }
                }
              }
              @if (canMove && a.status === 'ACTIVO' && !a.pendingMovement) {
                @if (canReadDimensions) {
                  <bba-button
                    variant="outlined"
                    icon="swap_horiz"
                    data-testid="transfer"
                    [disabled]="changing.running()"
                    [label]="'assets.asset.transfer' | translate"
                    (clicked)="requestMovement('TRASLADO')"
                  />
                }
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="playlist_remove"
                  data-testid="write-off"
                  [disabled]="changing.running()"
                  [label]="'assets.asset.writeOff' | translate"
                  (clicked)="requestMovement('BAJA')"
                />
                <bba-button
                  variant="outlined"
                  icon="sell"
                  data-testid="authorise-sale"
                  [disabled]="changing.running()"
                  [label]="'assets.asset.authoriseSale' | translate"
                  (clicked)="requestMovement('VENTA')"
                />
              }
              @if (a.status === 'ACTIVO' && saleAuthorisation(); as auth) {
                @switch (cancelState(auth)) {
                  @case ('allowed') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="cancel"
                      data-testid="cancel-sale"
                      [label]="'assets.asset.cancelSale' | translate"
                      [disabled]="changing.running()"
                      (clicked)="cancelSale(auth)"
                    />
                  }
                  @case ('requester') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="cancel"
                      data-testid="cancel-sale"
                      [label]="'assets.asset.cancelSale' | translate"
                      [disabled]="true"
                    />
                    <bba-reason data-testid="cancel-sale-barred" text="assets.asset.cancelSaleBarred" />
                  }
                }
              }
              @if (a.status === 'BAJA' && writeOff(); as w) {
                @switch (writeOffVoidState(w)) {
                  @case ('allowed') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="undo"
                      data-testid="void-write-off"
                      [label]="'assets.asset.voidWriteOff' | translate"
                      (clicked)="voidWriteOff(w)"
                    />
                  }
                  @case ('requester') {
                    <bba-button
                      variant="outlined"
                      tone="warn"
                      icon="undo"
                      data-testid="void-write-off"
                      [label]="'assets.asset.voidWriteOff' | translate"
                      [disabled]="true"
                    />
                    <bba-reason data-testid="void-write-off-barred" text="assets.asset.voidWriteOffBarred" />
                  }
                }
              }
            </div>
          </bba-page-header>

          @if (a.status === 'PENDIENTE') {
            <bba-banner tone="warning" data-testid="pending-note">{{ 'assets.complete.pendingNote' | translate }}</bba-banner>
          }
          @if (a.status === 'ACTIVO' && a.depreciation.length > 0 && session.can('fixed_asset.update')) {
            <bba-banner tone="info" data-testid="frozen-note">{{ 'assets.asset.frozenNote' | translate }}</bba-banner>
          }
          @if (waiting(); as pending) {
            <bba-banner tone="warning" data-testid="pending-movement">
              {{
                'assets.asset.pendingMovement'
                  | translate: { code: pending.code, kind: ('assets.movement.kinds.' + pending.kind | translate) }
              }}
              <a class="link" routerLink="/activos-fijos/movimientos" [state]="origin.from()" data-testid="to-movements">{{
                'assets.asset.toMovements' | translate
              }}</a>
            </bba-banner>
          }
          @if (a.status === 'ACTIVO' && saleAuthorisation(); as auth) {
            <bba-banner tone="info" data-testid="sale-authorisation">
              {{
                'assets.asset.saleAuthorised'
                  | translate: { price: money(auth.sale?.price ?? 0), date: date(auth.sale?.authorizedUntil ?? '') }
              }}
            </bba-banner>
          }
          @if (a.status === 'VENDIDO') {
            <bba-banner tone="info" data-testid="sold-note">
              {{ 'assets.asset.soldNoteStart' | translate: { date: date(a.disposedOn ?? '') } }}
              @if (canReadSales && sold(); as sale) {
                <a class="link" [routerLink]="['/ventas', sale.saleId]" [state]="origin.from()">{{ sale.saleNumber }}</a>
              } @else {
                {{ soldNumber() }}
              }
              {{ 'assets.asset.soldNoteEnd' | translate }}
            </bba-banner>
          }
          @if (a.status === 'BAJA') {
            <bba-banner tone="info" data-testid="disposed-note">{{
              'assets.asset.disposedNote' | translate: { date: date(a.disposedOn ?? '') }
            }}</bba-banner>
          }
          @if (a.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'assets.asset.voidedNote'
                | translate: { date: instant(a.voidedAt ?? ''), name: a.voidedByName ?? '—', reason: a.voidReason ?? '' }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'assets.asset.data' | translate">
              <bba-key-value data-testid="asset-data" [items]="dataItems()" />
              @if (a.invoice; as invoice) {
                <p class="invoice" data-testid="asset-invoice">
                  {{ 'assets.asset.invoice' | translate }}:
                  @if (session.can('supplier_invoice.read')) {
                    <a
                      class="link"
                      [routerLink]="['/compras/facturas', invoice.id]"
                      [state]="origin.from()"
                      data-testid="asset-invoice-link"
                      >{{ invoice.number }}</a
                    >
                  } @else {
                    <span class="mono">{{ invoice.number }}</span>
                  }
                  · {{ 'assets.asset.invoiceLine' | translate: { line: invoice.lineNo } }} · {{ invoice.supplierName }} ·
                  {{ 'assets.asset.dte' | translate: { series: invoice.dteSeries, number: invoice.dteNumber } }}
                </p>
              }
            </bba-card>
            <bba-card [heading]="'assets.asset.values' | translate">
              <dl class="facts" data-testid="asset-values">
                @for (item of valueItems(); track item.label) {
                  <div class="pair">
                    <dt class="text-caption">
                      {{ item.label }}
                      @if (item.tip; as tip) {
                        <bba-info-tip [text]="tip" [topic]="item.label" />
                      }
                    </dt>
                    <dd>{{ item.value || '—' }}</dd>
                  </div>
                }
              </dl>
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
                      <tr data-testid="depreciation-row">
                        <td>{{ yearMonth(month.year, month.month) }}</td>
                        <td class="mono">
                          @if (session.can('journal.read')) {
                            <a class="link" [routerLink]="['/contabilidad/partidas', month.entryId]" [state]="origin.from()">{{
                              month.entryNumber
                            }}</a>
                          } @else {
                            {{ month.entryNumber }}
                          }
                        </td>
                        <td class="num cell-nowrap">{{ money(month.amount) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            </bba-card>
            <bba-card class="wide" [heading]="'assets.asset.movements' | translate" data-testid="asset-movements">
              @if (a.movements.length === 0) {
                <bba-empty-state data-testid="movements-empty" icon="swap_horiz" [title]="'assets.asset.noMovements' | translate" />
              } @else {
                <bba-table [label]="'assets.asset.movements' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'assets.movement.code' | translate }}</th>
                      <th scope="col">{{ 'assets.movement.kind' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'assets.movement.origin' | translate }}</th>
                      <th scope="col">{{ 'assets.movement.destination' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'assets.movement.date' | translate }}</th>
                      <th scope="col">{{ 'assets.common.status' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (m of a.movements; track m.id) {
                      <tr data-testid="movement-row" [attr.data-code]="m.code" [attr.data-status]="m.status" [attr.data-kind]="m.kind">
                        <th scope="row" class="mono cell-nowrap">{{ m.code }}</th>
                        <td>{{ 'assets.movement.kinds.' + m.kind | translate }}</td>
                        <td class="hide-xs">{{ place(m.from) }}</td>
                        <td>
                          @if (m.writeOff; as w) {
                            {{ 'assets.movement.cause.' + w.cause | translate }} · {{ date(w.occurredOn) }}
                            @if (w.entry; as entry) {
                              <div class="sub">
                                @if (session.can('journal.read')) {
                                  <a class="link" [routerLink]="['/contabilidad/partidas', entry.id]" [state]="origin.from()">{{
                                    entry.number
                                  }}</a>
                                } @else {
                                  {{ entry.number }}
                                }
                                @if (entry.reversalNumber) {
                                  ({{ 'assets.movement.reversal' | translate: { number: entry.reversalNumber } }})
                                }
                              </div>
                            }
                          } @else if (m.sale; as sale) {
                            {{ 'assets.movement.salePrice' | translate: { amount: money(sale.price) } }}
                            @if (sale.saleNumber) {
                              <div class="sub">
                                {{ 'assets.movement.saleNumberLabel' | translate }}
                                @if (canReadSales && sale.saleId) {
                                  <a class="link" [routerLink]="['/ventas', sale.saleId]" [state]="origin.from()">{{ sale.saleNumber }}</a>
                                } @else {
                                  {{ sale.saleNumber }}
                                }
                              </div>
                            }
                          } @else {
                            {{ place(m.to) }}
                          }
                        </td>
                        <td class="hide-xs cell-nowrap">{{ m.effectiveDate ? date(m.effectiveDate) : instant(m.requestedAt) }}</td>
                        <td>
                          <bba-status-tag [tone]="movementTone(m.status)" [label]="'assets.movement.status.' + m.status | translate" />
                          @if (m.rejectReason || m.voidReason) {
                            <div class="sub">{{ m.rejectReason ?? m.voidReason }}</div>
                          }
                        </td>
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
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    .facts dd {
      margin: 0;
    }
    .invoice {
      margin: var(--space-3) 0 0;
      color: var(--text-secondary);
    }
    .sub {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .wide {
      grid-column: 1 / -1;
    }
    .sections {
      display: grid;
      grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
      gap: var(--space-4);
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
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
  /** The asset's actions wait while one that reads the page again runs. */
  protected readonly changing = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly movementActions = inject(MovementActions);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the user came from>": the register, the location view, the movements, the book; the master on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/activos-fijos/maestro',
    label: this.translate.instant('assets.register.title') as string
  });
  protected readonly canReadSales = this.session.can('sale.read');
  protected readonly canReadDimensions = this.session.can('dimension.read');
  protected readonly canMove = this.session.can('fixed_asset.move');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly asset = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.asset : null;
  });
  /** A `BAJA` asset's approved write-off (UC-AST-015 voids it). */
  protected readonly writeOff = computed(() => this.asset()?.movements.find((m) => m.kind === 'BAJA' && m.status === 'APROBADO') ?? null);
  /** An approved authorisation to sell the asset still in force today (UC-AST-011, BR-AST-017), which UC-AST-016 may cancel. */
  protected readonly saleAuthorisation = computed(() => {
    const today = todayInGuatemala();
    return (
      this.asset()?.movements.find((m) => m.kind === 'VENTA' && m.status === 'APROBADO' && (m.sale?.authorizedUntil ?? '') >= today) ?? null
    );
  });
  /** The asset's waiting movement; an authorisation in force is said by its own banner. */
  protected readonly waiting = computed(() => (this.saleAuthorisation() ? null : (this.asset()?.pendingMovement ?? null)));
  /** The sale that sold the asset, from its applied authorisation (its number and id, to link it). */
  protected readonly sold = computed(() => {
    const sale = this.asset()?.movements.find((m) => m.kind === 'VENTA' && m.status === 'APLICADO')?.sale;
    return sale?.saleId && sale.saleNumber ? { saleId: sale.saleId, saleNumber: sale.saleNumber } : null;
  });
  /** The sale that sold the asset, from its applied authorisation. */
  protected readonly soldNumber = computed(
    () => this.asset()?.movements.find((m) => m.kind === 'VENTA' && m.status === 'APLICADO')?.sale?.saleNumber ?? '—'
  );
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
      // An invoice asset's reference is its invoice's number, which the line "Factura de origen" below links.
      ...(a.invoice && a.reference === a.invoice.number ? [] : [{ label: this.t('common.reference'), value: a.reference ?? null }]),
      { label: this.t('asset.origin'), value: this.label(`origin.${a.origin}`, a.origin) },
      { label: this.t('common.class'), value: `${a.class.code} ${a.class.name}` },
      {
        label: this.t('asset.rate'),
        value:
          a.rateBp === a.class.rateBp
            ? rateText(a.rateBp)
            : `${rateText(a.rateBp)} (${this.t('asset.classRate', { rate: rateText(a.class.rateBp) })})`
      },
      { label: this.t('common.branch'), value: a.branch ? `${a.branch.code} ${a.branch.name}` : null },
      { label: this.t('common.costCenter'), value: a.costCenter ? `${a.costCenter.code} ${a.costCenter.name}` : null },
      { label: this.t('common.businessLine'), value: a.businessLine ? `${a.businessLine.code} ${a.businessLine.name}` : null },
      {
        label: this.t('asset.loadedBy'),
        value: a.createdByName
          ? `${a.createdByName} · ${formatInstant(a.createdAt)}`
          : `${this.t('asset.loadedNoUser')} · ${formatInstant(a.createdAt)}`
      }
    ];
  });

  /** The values card: the computed ones carry an ⓘ with how they come about (ASSETS-05, UX-1). */
  protected readonly valueItems = computed<(KeyValueItem & { tip?: string })[]>(() => {
    const a = this.asset();
    if (!a) return [];
    return [
      { label: this.t('common.acquisitionDate'), value: formatDate(a.acquisitionDate) },
      { label: this.t('common.cost'), value: formatMoney(a.cost) },
      { label: this.t('common.startMonth'), value: monthText(a.startMonth) },
      { label: this.t('common.openingAccumulated'), value: formatMoney(a.openingAccumulated), tip: 'assets.tip.openingAccumulated' },
      { label: this.t('common.depreciatedThrough'), value: monthText(a.depreciatedThrough) || null, tip: 'assets.tip.depreciatedThrough' },
      {
        label: this.t('asset.firstMonth'),
        value: monthText(a.firstMonth) || this.t('asset.fullyDepreciated'),
        tip: 'assets.tip.firstMonth'
      },
      { label: this.t('common.accumulated'), value: formatMoney(a.accumulated), tip: 'assets.tip.accumulated' },
      { label: this.t('common.bookValue'), value: formatMoney(a.bookValue), tip: 'assets.tip.bookValue' }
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

  protected voidState(asset: FixedAssetResponse): 'hidden' | 'author' | 'allowed' {
    return assetVoidState(asset, this.session.can('fixed_asset.update'), this.session.me()?.user.id ?? null);
  }

  protected tone(status: string): 'success' | 'warning' | 'neutral' {
    return assetTone(status);
  }

  protected movementTone(status: string): 'success' | 'warning' | 'danger' | 'neutral' {
    return movementTone(status);
  }

  protected writeOffVoidState(m: FixedAssetMovementResponse): 'hidden' | 'requester' | 'allowed' {
    return movementVoidState(m);
  }

  protected place(location: FixedAssetMovementResponse['from'] | null | undefined): string {
    if (!location) return '—';
    const parts = [location.branch, location.costCenter].filter((v) => !!v).map((v) => `${v!.code} ${v!.name}`);
    return parts.length > 0 ? parts.join(' · ') : '—';
  }

  protected date(iso: string): string {
    return iso ? formatDate(iso) : '—';
  }

  protected yearMonth(year: number, month: number): string {
    return yearMonthText(year, month);
  }

  protected instant(value: string): string {
    return value ? formatInstant(value) : '—';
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
          data: { asset, classes: this.classes, frozen: asset.depreciation.length > 0 },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) {
      if (saved.version !== asset.version) this.toast.success('assets.asset.saved');
      this.load.set({ state: 'ready', asset: saved });
    }
  }

  /** UC-AST-004: the completion dialog; the completed asset replaces the page's. */
  protected complete(): Promise<void> {
    return runFromTrigger(this.changing, async () => {
      const asset = this.asset();
      if (!asset || asset.status !== 'PENDIENTE') return;
      const saved = await firstValueFrom(
        this.dialog
          .open<CompleteDialog, CompleteDialogData, FixedAssetResponse>(CompleteDialog, {
            ...dialogSize('md'),
            data: { asset },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) {
        this.toast.success('assets.complete.done', { code: saved.code });
        this.load.set({ state: 'ready', asset: saved });
      } else {
        await this.refreshQuietly(asset.id);
      }
    });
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
        // The request answers the asset as it now is: the page shows it while the confirmation is still open.
        refresh: async () => this.load.set({ state: 'ready', asset: result.saved! }),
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
    } else if (!done) {
      // A refusal is said in the dialog; a conflict leaves the page stale, so it is read again.
      void this.refreshQuietly(asset.id);
    }
  }

  /** UC-AST-011: "Trasladar" or "Dar de baja"; the page is read again to show the waiting movement. */
  protected requestMovement(kind: 'TRASLADO' | 'BAJA' | 'VENTA'): Promise<void> {
    return runFromTrigger(this.changing, async () => {
      const asset = this.asset();
      if (!asset || asset.status !== 'ACTIVO') return;
      const saved = await firstValueFrom(
        this.dialog
          .open<MovementDialog, MovementDialogData, FixedAssetMovementResponse>(MovementDialog, {
            ...dialogSize('md'),
            data: { asset, kind },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success(`assets.movement.dialog.requested.${kind}`);
      await this.refreshQuietly(asset.id);
    });
  }

  /** UC-AST-015: the asset `ACTIVO` again; the page is read again either way. */
  protected cancelState(m: FixedAssetMovementResponse): 'hidden' | 'requester' | 'allowed' {
    return movementCancelState(m);
  }

  /** UC-AST-016: the authorisation ends `CANCELADO`; the page is read again either way. */
  protected async cancelSale(m: FixedAssetMovementResponse): Promise<void> {
    const refresh = () => this.refreshQuietly(m.asset.id);
    if (!(await this.movementActions.cancelSale(m, refresh))) void refresh();
  }

  protected async voidWriteOff(m: FixedAssetMovementResponse): Promise<void> {
    const refresh = () => this.refreshQuietly(m.asset.id);
    if (!(await this.movementActions.voidWriteOff(m, refresh))) void refresh();
  }

  private async refreshQuietly(id: string): Promise<void> {
    try {
      const fresh = await firstValueFrom(this.api.getFixedAsset({ path: { id } }));
      // A movement's request or decision changes what the page shows without the asset's version (its pending movement, the list).
      this.load.set({ state: 'ready', asset: fresh });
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
