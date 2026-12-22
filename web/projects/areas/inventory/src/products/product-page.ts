import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { EffectiveRef, MovementResponse, ProductPurchase, ProductResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { ActionLock, type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  InfoTipComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ThumbnailComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { linkExpired } from './photo';
import { PhotoDialog, type PhotoDialogData, type PhotoDialogResult } from './photo-dialog';
import { PhotoViewer, type PhotoViewerData } from './photo-viewer';
import { ProductDialog, type ProductDialogData } from './product-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; product: ProductResponse };
type Purchases =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: ProductPurchase[]; page: number; more: boolean };
type Kardex =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: MovementResponse[]; next: string | null };

const KARDEX_SIZE = 50;
const PURCHASES_SIZE = 20;

/**
 * A product's page (UC-INV-002): its data with its class, the accounts that apply and where each comes from (BR-INV-015), its volume
 * prices, its stock per branch with the low flag (BR-INV-004), and for who holds
 * `stock.read` the kardex of one branch (UC-INV-003), newest first with "Cargar más"; the branch is one of the product's and is
 * in the URL (`?sucursal=<id>`), the first by default. Cost columns only with `stock_cost.read`. "Editar" and "Desactivar" /
 * "Activar" for who holds `product.update` (UC-INV-005); each sends the version on screen as `If-Match` itself. Since slice
 * 12a-2 its item card (origin, use flags, main supplier, coverage days) and, for `supplier_invoice.read`, its purchases (UC-INV-015).
 */
@Component({
  selector: 'bba-product-page',
  imports: [
    PageHeaderComponent,
    BannerComponent,
    InfoTipComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    SelectComponent,
    StatusTagComponent,
    TableComponent,
    ThumbnailComponent,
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
        <bba-spinner [label]="'inventory.product.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'inventory.products.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (product(); as p) {
          <bba-page-header [title]="p.name" [subtitle]="p.code + (p.category ? ' · ' + p.category : '')" [back]="back">
            <div meta class="meta">
              <bba-status-tag
                data-testid="product-status"
                [tone]="p.active ? 'success' : 'neutral'"
                [label]="(p.active ? 'inventory.state.active' : 'inventory.state.inactive') | translate"
              />
              @if (p.kind === 'SERVICIO') {
                <bba-status-tag data-testid="service-tag" tone="info" [label]="'inventory.kind.SERVICIO' | translate" />
              }
            </div>
            <div actions class="actions" data-testid="product-actions">
              @if (session.can('product.update')) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit"
                  [disabled]="busy()"
                  [label]="'inventory.product.edit' | translate"
                  (clicked)="edit()"
                />
                @if (p.active) {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="deactivate"
                    [disabled]="busy()"
                    [label]="'inventory.product.deactivate' | translate"
                    (clicked)="setActive(false)"
                  />
                } @else {
                  <bba-button
                    variant="outlined"
                    icon="restart_alt"
                    data-testid="activate"
                    [disabled]="busy()"
                    [label]="'inventory.product.activate' | translate"
                    (clicked)="setActive(true)"
                  />
                }
              }
            </div>
          </bba-page-header>

          @if (p.reviewNote) {
            <!-- Slice 12g (BR-INV-033): the reason the item import left; cleared once seen (UC-INV-005 A6). Blocks nothing. -->
            <bba-banner tone="warning" data-testid="review-note">
              {{ 'inventory.product.reviewNote' | translate: { note: p.reviewNote } }}
              @if (session.can('product.update')) {
                <bba-button
                  action
                  variant="text"
                  icon="task_alt"
                  data-testid="review-note-clear"
                  [disabled]="acting.running()"
                  [label]="'inventory.product.reviewNoteClear' | translate"
                  [loading]="reviewLock.running()"
                  (clicked)="clearReviewNote()"
                />
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'inventory.product.data' | translate">
              <div class="photo" data-testid="product-photo">
                <bba-thumbnail
                  size="lg"
                  data-testid="photo-thumbnail"
                  [src]="p.photo?.thumbnailUrl"
                  [alt]="p.name"
                  [openable]="!!p.photo"
                  (open)="viewPhoto()"
                />
                @if (session.can('product.update')) {
                  <div class="photo-actions">
                    <bba-button
                      variant="outlined"
                      size="sm"
                      icon="image"
                      data-testid="photo-change"
                      [label]="(p.photo ? 'inventory.photo.change' : 'inventory.photo.add') | translate"
                      [disabled]="busy()"
                      (clicked)="changePhoto()"
                    />
                    @if (p.photo) {
                      <bba-button
                        variant="text"
                        tone="warn"
                        size="sm"
                        icon="hide_image"
                        data-testid="photo-remove"
                        [label]="'inventory.photo.remove' | translate"
                        [disabled]="busy()"
                        (clicked)="removePhoto()"
                      />
                    }
                  </div>
                }
              </div>
              <bba-key-value data-testid="product-data" [items]="facts()" />
              <p class="text-secondary note-tip" data-testid="data-tip">
                {{ 'inventory.product.dataTipLead' | translate }}
                <bba-info-tip text="inventory.product.dataTip" [topic]="'inventory.product.data' | translate" />
              </p>
            </bba-card>

            <bba-card [heading]="'inventory.product.accounts' | translate">
              <bba-key-value data-testid="product-accounts" [items]="accountItems()" />
              <p class="text-secondary note-tip" data-testid="accounts-tip">
                {{ 'inventory.product.accountsTipLead' | translate }}
                <bba-info-tip text="inventory.product.accountsTip" [topic]="'inventory.product.accounts' | translate" />
              </p>
            </bba-card>

            <bba-card [heading]="'inventory.product.prices' | translate">
              <bba-table data-testid="price-tiers" [label]="'inventory.product.prices' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'inventory.product.fromQuantity' | translate }}</th>
                    <th scope="col" class="num">{{ 'inventory.product.unitPrice' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (tier of p.priceTiers ?? []; track tier.fromQuantity) {
                    <tr>
                      <td>
                        {{
                          tier.fromQuantity === 0
                            ? ('inventory.product.fromZero' | translate)
                            : ('inventory.product.orMore' | translate: { quantity: quantity(tier.fromQuantity) })
                        }}
                      </td>
                      <td class="num cell-nowrap">{{ money(tier.unitPrice) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
              <!-- UC-INV-002 revision 12d: the product's own price at a branch replaces the tiers there (BR-INV-024). -->
              @if (p.branchPrices?.length) {
                <h3 class="text-section prices-heading">{{ 'inventory.product.branchPrices' | translate }}</h3>
                <p class="text-secondary note">{{ 'inventory.product.branchPricesNote' | translate }}</p>
                <bba-table data-testid="branch-prices" [label]="'inventory.product.branchPrices' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
                      <th scope="col" class="num">{{ 'inventory.product.unitPrice' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of p.branchPrices; track row.branch.id) {
                      <tr [attr.data-branch]="row.branch.code">
                        <td>{{ row.branch.code }} {{ row.branch.name }}</td>
                        <td class="num cell-nowrap">{{ money(row.unitPrice) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
              <a
                class="link history-link"
                data-testid="price-history-link"
                [routerLink]="['/inventario/precios']"
                [queryParams]="{ vista: 'historial', articulo: p.id }"
                >{{ 'inventory.product.priceHistory' | translate }}</a
              >
            </bba-card>
          </div>

          @if (session.can('supplier_invoice.read')) {
            <bba-card [heading]="'inventory.purchases.title' | translate">
              @switch (purchases().state) {
                @case ('loading') {
                  <bba-spinner [label]="'inventory.purchases.loading' | translate" [compact]="true" />
                }
                @case ('error') {
                  <bba-error-state [error]="$any(purchases()).error" [compact]="true" (retry)="loadPurchases()" />
                }
                @case ('ready') {
                  @if ($any(purchases()).items.length === 0) {
                    <bba-empty-state icon="shopping_cart" [title]="'inventory.purchases.emptyTitle' | translate" />
                  } @else {
                    <bba-table data-testid="purchases" [label]="'inventory.purchases.title' | translate">
                      <thead>
                        <tr>
                          <th scope="col">{{ 'inventory.purchases.date' | translate }}</th>
                          <th scope="col">{{ 'inventory.purchases.invoice' | translate }}</th>
                          <th scope="col">{{ 'inventory.purchases.supplier' | translate }}</th>
                          <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
                          <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                          <th scope="col" class="num">{{ 'inventory.purchases.unitCost' | translate }}</th>
                          <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        @for (row of $any(purchases()).items; track row.invoice.id + '-' + row.lineNo) {
                          <tr>
                            <td class="cell-nowrap">{{ date(row.invoiceDate) }}</td>
                            <td class="mono cell-nowrap">
                              <a
                                class="link"
                                data-testid="purchase-invoice"
                                [routerLink]="['/compras/facturas', row.invoice.id]"
                                [state]="origin.from()"
                                >{{ row.invoice.number }}</a
                              >
                            </td>
                            <td>
                              {{ row.supplier.name }} <span class="text-secondary mono">{{ row.supplier.nit }}</span>
                            </td>
                            <td>
                              <span class="mono">{{ row.branch.code }}</span> {{ row.branch.name }}
                            </td>
                            <td class="num cell-nowrap">{{ quantity(row.quantity) }}</td>
                            <td class="num cell-nowrap">{{ money(row.unitCost) }}</td>
                            <td class="num cell-nowrap">{{ money(row.base) }}</td>
                          </tr>
                        }
                      </tbody>
                    </bba-table>
                    @if ($any(purchases()).more) {
                      <div class="more">
                        <bba-button
                          variant="outlined"
                          icon="expand_more"
                          data-testid="purchases-more"
                          [label]="'inventory.kardex.loadMore' | translate"
                          [loading]="loadingPurchases()"
                          (clicked)="morePurchases()"
                        />
                      </div>
                    }
                  }
                }
              }
            </bba-card>
          }

          @if (p.kind === 'PRODUCTO') {
            <bba-card [heading]="'inventory.product.stock' | translate">
              @if ((p.stock ?? []).length === 0) {
                <bba-empty-state
                  icon="warehouse"
                  [title]="'inventory.product.noStockTitle' | translate"
                  [body]="'inventory.product.noStockBody' | translate"
                />
              } @else {
                <bba-table data-testid="branch-stock" [label]="'inventory.product.stock' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
                      <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                      @if (costs) {
                        <th scope="col" class="num">{{ 'inventory.common.averageCost' | translate }}</th>
                        <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                      }
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of p.stock ?? []; track row.branch.id) {
                      <tr [attr.data-branch]="row.branch.code">
                        <th scope="row">
                          <span class="mono">{{ row.branch.code }}</span> {{ row.branch.name }}
                          @if (!row.branch.active) {
                            <bba-status-tag tone="neutral" [label]="'inventory.state.inactiveBranch' | translate" />
                          }
                        </th>
                        <td class="num">
                          <span class="qty">
                            <span class="cell-nowrap">{{ quantity(row.quantity) }}</span>
                            @if (row.low) {
                              <bba-status-tag data-testid="low-tag" tone="warning" [label]="'inventory.common.low' | translate" />
                            }
                          </span>
                        </td>
                        @if (costs) {
                          <td class="num cell-nowrap">{{ money(row.averageCost) }}</td>
                          <td class="num cell-nowrap">{{ money(row.value) }}</td>
                        }
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            </bba-card>

            @if (session.can('stock.read') && branchOptions().length > 0) {
              <bba-card [heading]="'inventory.kardex.title' | translate">
                <div class="kardex-filter">
                  <bba-select
                    class="branch"
                    data-testid="kardex-branch"
                    [label]="'inventory.common.branch' | translate"
                    [control]="branch"
                    [options]="branchOptions()"
                  />
                </div>
                @switch (kardex().state) {
                  @case ('loading') {
                    <bba-spinner [label]="'inventory.kardex.loading' | translate" [compact]="true" />
                  }
                  @case ('error') {
                    <bba-error-state [error]="$any(kardex()).error" [compact]="true" (retry)="loadKardex()" />
                  }
                  @case ('ready') {
                    @if ($any(kardex()).items.length === 0) {
                      <bba-empty-state icon="receipt_long" [title]="'inventory.kardex.emptyTitle' | translate" />
                    } @else {
                      <bba-table data-testid="kardex" [label]="'inventory.kardex.title' | translate">
                        <thead>
                          <tr>
                            <th scope="col">{{ 'inventory.kardex.date' | translate }}</th>
                            <th scope="col">{{ 'inventory.kardex.kind' | translate }}</th>
                            <th scope="col">{{ 'inventory.kardex.document' | translate }}</th>
                            <th scope="col" class="num">{{ 'inventory.kardex.in' | translate }}</th>
                            <th scope="col" class="num">{{ 'inventory.kardex.out' | translate }}</th>
                            <th scope="col" class="num">{{ 'inventory.kardex.balance' | translate }}</th>
                            @if (costs) {
                              <th scope="col" class="num">{{ 'inventory.kardex.unitCost' | translate }}</th>
                              <th scope="col" class="num">{{ 'inventory.kardex.valueIn' | translate }}</th>
                              <th scope="col" class="num">{{ 'inventory.kardex.valueOut' | translate }}</th>
                              <th scope="col" class="num">{{ 'inventory.kardex.balanceValue' | translate }}</th>
                            }
                          </tr>
                        </thead>
                        <tbody>
                          @for (move of $any(kardex()).items; track move.sequence) {
                            <tr [attr.data-sequence]="move.sequence" [attr.data-kind]="move.kind">
                              <td class="cell-nowrap">{{ date(move.date) }}</td>
                              <td>{{ kindKey(move) | translate }}</td>
                              <td class="mono cell-nowrap">
                                @if (costs && move.documentType === 'STOCK_OPENING' && move.documentId && move.documentNumber) {
                                  <!-- Slice 12f: an opening load and its void open the load's page (UC-INV-020, stock_cost.read). -->
                                  <a
                                    class="link"
                                    data-testid="kardex-opening-link"
                                    [routerLink]="['/inventario/carga-inicial', move.documentId]"
                                    [state]="origin.from()"
                                    >{{ move.documentNumber }}</a
                                  >
                                } @else if (
                                  canAdjustments && move.documentType === 'STOCK_ADJUSTMENT' && move.documentId && move.documentNumber
                                ) {
                                  <!-- Slice 17-adj: an adjustment's movement opens the adjustment (UC-INV-031, stock_adjustment.read). -->
                                  <a
                                    class="link"
                                    data-testid="kardex-adjustment-link"
                                    [routerLink]="['/inventario/ajustes', move.documentId]"
                                    [state]="origin.from()"
                                    >{{ move.documentNumber }}</a
                                  >
                                } @else if (canSales && move.documentType === 'SALE' && move.documentId && move.documentNumber) {
                                  <!-- INVENTORY-06: a sale's movement opens the sale (UC-INV-003 7b-1, sale.read). -->
                                  <a
                                    class="link"
                                    data-testid="kardex-sale-link"
                                    [routerLink]="['/ventas', move.documentId]"
                                    [state]="origin.from()"
                                    >{{ move.documentNumber }}</a
                                  >
                                } @else if (
                                  canInvoices && move.documentType === 'SUPPLIER_INVOICE' && move.documentId && move.documentNumber
                                ) {
                                  <a
                                    class="link"
                                    data-testid="kardex-invoice-link"
                                    [routerLink]="['/compras/facturas', move.documentId]"
                                    [state]="origin.from()"
                                    >{{ move.documentNumber }}</a
                                  >
                                } @else {
                                  {{ move.documentNumber ?? '—' }}
                                }
                              </td>
                              <td class="num cell-nowrap">{{ move.quantityIn ? quantity(move.quantityIn) : '' }}</td>
                              <td class="num cell-nowrap">{{ move.quantityOut ? quantity(move.quantityOut) : '' }}</td>
                              <td class="num cell-nowrap strong">{{ quantity(move.balanceQuantity) }}</td>
                              @if (costs) {
                                <td class="num cell-nowrap">{{ money(move.unitCost) }}</td>
                                <td class="num cell-nowrap">{{ move.valueIn ? money(move.valueIn) : '' }}</td>
                                <td class="num cell-nowrap">{{ move.valueOut ? money(move.valueOut) : '' }}</td>
                                <td class="num cell-nowrap strong">{{ money(move.balanceValue) }}</td>
                              }
                            </tr>
                          }
                        </tbody>
                      </bba-table>
                      @if ($any(kardex()).next) {
                        <div class="more">
                          <bba-button
                            variant="outlined"
                            icon="expand_more"
                            data-testid="load-more"
                            [label]="'inventory.kardex.loadMore' | translate"
                            [loading]="loadingMore()"
                            (clicked)="loadMore()"
                          />
                        </div>
                      }
                    }
                  }
                }
              </bba-card>
            }
          }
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
    .meta,
    .actions,
    .qty {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .qty {
      flex-direction: column;
      align-items: flex-end;
      gap: var(--space-1);
    }
    .note-tip {
      margin: var(--space-3) 0 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(22rem, 1fr));
      gap: var(--space-4);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .prices-heading {
      margin: var(--space-4) 0 var(--space-1);
    }
    .note {
      margin: 0 0 var(--space-2);
    }
    .history-link {
      display: inline-block;
      margin-top: var(--space-3);
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .kardex-filter {
      display: flex;
      margin-bottom: var(--space-3);
    }
    .branch {
      flex: 0 1 20rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .strong {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .more {
      display: flex;
      justify-content: center;
      margin-top: var(--space-3);
    }
    .photo {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-4);
      margin-bottom: var(--space-4);
    }
    .photo-actions {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-2);
    }
  `
})
export class ProductPage implements OnInit {
  readonly id = input.required<string>();
  readonly sucursal = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly costs = this.session.can('stock_cost.read');
  protected readonly canAdjustments = this.session.can('stock_adjustment.read');
  protected readonly canSales = this.session.can('sale.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the user came from>": Existencias, Lista de venta, Artículos, a document; Artículos on a direct link (INVENTORY-07). */
  protected readonly back = this.origin.back({
    url: '/inventario/articulos',
    label: this.translate.instant('inventory.products.title') as string
  });
  /** "Marcar como revisado" in flight (slice 12g). */
  protected readonly reviewLock = new ActionLock();
  /** The product's data or photo being edited, until the page shows it. */
  protected readonly acting = new ActionLock();
  /** Either of the two: the other actions would send the version on screen. */
  protected readonly busy = computed(() => this.acting.running() || this.reviewLock.running());

  /** A movement's kind in words; an opening load's entry reads "Carga inicial" (slice 12f), a seeded opening "Apertura". */
  protected kindKey(move: { kind: string; documentType?: string | null }): string {
    return move.kind === 'APERTURA' && move.documentType === 'STOCK_OPENING'
      ? 'inventory.kardex.openingLoad'
      : `inventory.movementKind.${move.kind}`;
  }
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly kardex = signal<Kardex>({ state: 'idle' });
  protected readonly loadingMore = signal(false);
  protected readonly purchases = signal<Purchases>({ state: 'idle' });
  protected readonly loadingPurchases = signal(false);
  protected readonly branch = new FormControl<string | null>(null);
  private kardexGeneration = 0;

  protected readonly product = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.product : null;
  });
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    (this.product()?.stock ?? []).map((row) => ({ value: row.branch.id, label: `${row.branch.code} ${row.branch.name}` }))
  );
  /** The kardex's branch: the URL's when it is one of the product's, else the first of the stock table. */
  private readonly kardexBranch = computed(() => {
    const options = this.branchOptions();
    const wanted = this.sucursal();
    return options.find((option) => option.value === wanted)?.value ?? options[0]?.value ?? null;
  });
  protected readonly facts = computed<KeyValueItem[]>(() => {
    const p = this.product()!;
    return [
      { label: this.t('fields.code'), value: p.code, mono: true },
      { label: this.t('fields.barcode'), value: p.barcode ?? null, mono: true },
      { label: this.t('fields.category'), value: p.category ?? null },
      { label: this.t('fields.kind'), value: this.t(`kind.${p.kind}`) },
      { label: this.t('fields.itemClass'), value: p.itemClass ? `${p.itemClass.path} ${p.itemClass.name}` : null },
      { label: this.t('fields.unit'), value: p.unit },
      {
        label: this.t('fields.minimum'),
        value: p.kind === 'SERVICIO' ? null : p.minimum === 0 ? this.t('product.noMinimum') : formatQuantity(p.minimum)
      },
      ...(p.kind === 'PRODUCTO' && p.quantity !== null && p.quantity !== undefined
        ? [{ label: this.t('product.totalStock'), value: formatQuantity(p.quantity) }]
        : []),
      // Slice 12a-2: the item card (BR-INV-017; origin, main supplier, coverage days).
      { label: this.t('fields.origin'), value: p.origin ? this.t(`origin.${p.origin}`) : null },
      { label: this.t('fields.use'), value: this.uses(p) },
      ...(p.mainSupplier
        ? [
            {
              label: this.t('fields.mainSupplier'),
              value: `${p.mainSupplier.code} ${p.mainSupplier.name}`,
              ...(p.mainSupplier.status !== 'ACTIVO' ? { tag: { tone: 'neutral' as const, label: this.t('product.supplierStopped') } } : {})
            }
          ]
        : []),
      {
        label: this.t('fields.coverageDays'),
        value: p.coverageDays === null || p.coverageDays === undefined ? null : this.t('product.days', { days: p.coverageDays })
      },
      // Slice 12c (BR-INV-016): how it is bought; a purchase line copies it.
      ...(p.kind === 'PRODUCTO'
        ? [
            {
              label: this.t('fields.purchasePresentation'),
              value:
                p.purchasePresentation === 'UNIDAD'
                  ? this.t('presentation.UNIDAD')
                  : this.t('product.presentationOf', {
                      presentation: this.t(`presentation.${p.purchasePresentation}`),
                      units: p.unitsPerPresentation
                    })
            }
          ]
        : [])
    ];
  });

  /** BR-INV-015: the accounts and the business line that apply, each with where it comes from (UC-INV-002, revision 12a). */
  protected readonly accountItems = computed<KeyValueItem[]>(() => {
    const p = this.product()!;
    const keys: ('inventoryAccount' | 'salesAccount' | 'costAccount')[] =
      p.kind === 'PRODUCTO' ? ['inventoryAccount', 'salesAccount', 'costAccount'] : ['salesAccount'];
    const item = (key: string, ref: EffectiveRef | null | undefined, none: string): KeyValueItem => ({
      label: this.t(`catalogue.fields.${key}`),
      value: ref ? `${ref.code} ${ref.name}` : this.t(none),
      ...(ref?.source
        ? { tag: { tone: ref.source === 'PRODUCT' ? 'accent' : 'neutral', label: this.t(`product.source.${ref.source}`) } }
        : {})
    });
    // Slice 12b: once fixed by the stock movements (BR-INV-015), the inventory account says so instead of where it came from.
    const fixed = (key: string, row: KeyValueItem): KeyValueItem =>
      key === 'inventoryAccount' && p.inventoryAccountFixed ? { ...row, tag: { tone: 'neutral', label: this.t('product.fixed') } } : row;
    return [
      ...keys.map((key) => fixed(key, item(key, p.effective?.[key], 'catalogue.card.noAccount'))),
      item('businessLine', p.effective?.businessLine, 'catalogue.card.noBusinessLine')
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
    effect(() => {
      const branch = this.kardexBranch();
      untracked(() => {
        this.branch.setValue(branch, { emitEvent: false });
        void this.loadKardex();
      });
    });
  }

  ngOnInit(): void {
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      void this.router.navigate([], { queryParams: { sucursal: value }, queryParamsHandling: 'merge', replaceUrl: true });
    });
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', product: await firstValueFrom(this.api.getProduct({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
      return;
    }
    void this.loadPurchases();
  }

  /** UC-INV-003: the newest movements of the product at the chosen branch. */
  protected async loadKardex(): Promise<void> {
    const product = this.product();
    const branch = this.kardexBranch();
    const generation = ++this.kardexGeneration;
    if (!product || !branch || product.kind !== 'PRODUCTO' || !this.session.can('stock.read')) {
      this.kardex.set({ state: 'idle' });
      return;
    }
    if (this.kardex().state !== 'ready') this.kardex.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listProductMovements({ path: { id: product.id }, query: { branchId: branch, size: KARDEX_SIZE } })
      );
      if (generation === this.kardexGeneration)
        this.kardex.set({ state: 'ready', items: answer.items, next: answer.page.nextCursor ?? null });
    } catch (error) {
      if (generation === this.kardexGeneration) this.kardex.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadMore(): Promise<void> {
    const current = this.kardex();
    const product = this.product();
    const branch = this.kardexBranch();
    if (current.state !== 'ready' || !current.next || !product || !branch || this.loadingMore()) return;
    const generation = this.kardexGeneration;
    this.loadingMore.set(true);
    try {
      const answer = await firstValueFrom(
        this.api.listProductMovements({ path: { id: product.id }, query: { branchId: branch, size: KARDEX_SIZE, cursor: current.next } })
      );
      if (generation === this.kardexGeneration)
        this.kardex.set({ state: 'ready', items: [...current.items, ...answer.items], next: answer.page.nextCursor ?? null });
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.loadingMore.set(false);
    }
  }

  /** UC-INV-005. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const product = this.product()!;
      const saved = await firstValueFrom(
        this.dialog
          .open<ProductDialog, ProductDialogData, ProductResponse>(ProductDialog, {
            ...dialogSize('lg'),
            data: { product },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved && saved.version !== product.version) this.toast.success('inventory.dialog.saved');
      // A refused save may have reloaded the product inside the dialog (412): the page shows what is stored now.
      await this.reload();
    });
  }

  /** UC-INV-005 A6 (slice 12g): "Marcar como revisado" clears the import's review note, with the version on screen. */
  protected async clearReviewNote(): Promise<void> {
    const p = this.product()!;
    // Locked until the page shows the product without its note: a second press on the old one would answer a version conflict.
    await this.reviewLock.run(async () => {
      try {
        await firstValueFrom(
          this.api.updateProduct({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { reviewNote: null })
        );
        this.toast.success('inventory.product.reviewNoteCleared');
      } catch (error) {
        this.toast.error(errorKey(toApiError(error).code));
      }
      await this.reload();
    });
  }

  /** UC-INV-005 A2: "Desactivar" (it keeps its stock and stays listed; no new transfers of it) and "Activar". */
  protected async setActive(active: boolean): Promise<void> {
    const p = this.product()!;
    const verb = active ? 'activate' : 'deactivate';
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: `inventory.product.confirm.${verb}.title`,
        message: `inventory.product.confirm.${verb}.message`,
        params: { code: p.code, name: p.name },
        tone: active ? 'default' : 'warn',
        confirmLabel: `inventory.product.confirm.${verb}.confirm`,
        icon: active ? 'restart_alt' : 'block',
        refresh: () => this.reload(),
        action: () => firstValueFrom(this.api.updateProduct({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { active }))
      })
    );
    // After a success the confirmation has already read the product again.
    if (done) this.toast.success(`inventory.product.done.${verb}`);
    else await this.reload();
  }

  /** BR-INV-019: the photo as picked, its link renewed first when it is about to stop working (UC-INV-002, revision 12a-3). */
  protected async viewPhoto(): Promise<void> {
    if (!this.product()?.photo) return;
    if (linkExpired(this.product()!.photo!.expiresAt)) await this.reload();
    const p = this.product();
    if (!p?.photo?.url) return;
    this.dialog.open<PhotoViewer, PhotoViewerData>(PhotoViewer, { ...dialogSize('xl'), data: { name: p.name, url: p.photo.url } });
  }

  /** UC-INV-016 and UC-INV-017: "Agregar foto" / "Cambiar foto". */
  protected changePhoto(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const product = this.product()!;
      const result = await firstValueFrom(
        this.dialog
          .open<PhotoDialog, PhotoDialogData, PhotoDialogResult>(PhotoDialog, { ...dialogSize('md'), data: { product } })
          .afterClosed()
      );
      if (result === 'conflict') this.toast.error('inventory.photo.conflict');
      else if (result) this.toast.success('inventory.photo.saved');
      await this.reload();
    });
  }

  /** UC-INV-018: "Quitar foto", after a confirmation. */
  protected async removePhoto(): Promise<void> {
    const p = this.product()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.photo.confirm.title',
        message: 'inventory.photo.confirm.message',
        params: { code: p.code, name: p.name },
        tone: 'warn',
        confirmLabel: 'inventory.photo.confirm.confirm',
        icon: 'hide_image',
        refresh: () => this.reload(),
        action: () => firstValueFrom(this.api.removeProductPhoto({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }))
      })
    );
    if (done) this.toast.success('inventory.photo.removed');
    else await this.reload();
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }

  /** BR-INV-017: what the item may be used for, in words ("Compras, ventas"), or that it is for none. */
  private uses(p: ProductResponse): string {
    const on = (['purchasable', 'sellable', 'consumable'] as const).filter((flag) => p[flag]).map((flag) => this.t(`use.${flag}`));
    return on.length === 0 ? this.t('use.none') : on.join(', ');
  }

  /** UC-INV-015: the product's purchases, newest first, a page at a time. */
  protected async loadPurchases(): Promise<void> {
    const product = this.product();
    if (!product || !this.session.can('supplier_invoice.read')) {
      this.purchases.set({ state: 'idle' });
      return;
    }
    if (this.purchases().state !== 'ready') this.purchases.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listProductPurchases({ path: { id: product.id }, query: { size: PURCHASES_SIZE } }));
      this.purchases.set({ state: 'ready', items: answer.items, page: 1, more: answer.page.hasNext });
    } catch (error) {
      this.purchases.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async morePurchases(): Promise<void> {
    const current = this.purchases();
    const product = this.product();
    if (current.state !== 'ready' || !current.more || !product || this.loadingPurchases()) return;
    this.loadingPurchases.set(true);
    try {
      const page = current.page + 1;
      const answer = await firstValueFrom(
        this.api.listProductPurchases({ path: { id: product.id }, query: { size: PURCHASES_SIZE, page } })
      );
      this.purchases.set({ state: 'ready', items: [...current.items, ...answer.items], page, more: answer.page.hasNext });
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.loadingPurchases.set(false);
    }
  }
}
