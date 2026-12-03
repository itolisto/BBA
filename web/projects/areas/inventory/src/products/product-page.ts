import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { type EffectiveRef, InvApi, type MovementResponse, type ProductResponse } from '@bba/api';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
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
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ProductDialog, type ProductDialogData } from './product-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; product: ProductResponse };
type Kardex =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: MovementResponse[]; next: string | null };

const KARDEX_SIZE = 50;

/**
 * A product's page (UC-INV-002): its data with its class, the accounts that apply and where each comes from (BR-INV-015), its volume
 * prices, its stock per branch with the low flag (BR-INV-004), and for who holds
 * `stock.read` the kardex of one branch (UC-INV-003), newest first with "Cargar más"; the branch is one of the product's and is
 * in the URL (`?sucursal=<id>`), the first by default. Cost columns only with `stock_cost.read`. "Editar" and "Desactivar" /
 * "Activar" for who holds `product.update` (UC-INV-005); each sends the version on screen as `If-Match` itself.
 */
@Component({
  selector: 'bba-product-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    SelectComponent,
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
        <bba-spinner [label]="'inventory.product.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'inventory.products.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'inventory.product.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (product(); as p) {
          <bba-page-header [title]="p.name" [subtitle]="p.code + (p.category ? ' · ' + p.category : '')">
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
              <bba-button variant="text" icon="arrow_back" [label]="'inventory.product.back' | translate" (clicked)="back()" />
              @if (session.can('product.update')) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit"
                  [label]="'inventory.product.edit' | translate"
                  (clicked)="edit()"
                />
                @if (p.active) {
                  <bba-button
                    variant="outlined"
                    tone="warn"
                    icon="block"
                    data-testid="deactivate"
                    [label]="'inventory.product.deactivate' | translate"
                    (clicked)="setActive(false)"
                  />
                } @else {
                  <bba-button
                    variant="outlined"
                    icon="restart_alt"
                    data-testid="activate"
                    [label]="'inventory.product.activate' | translate"
                    (clicked)="setActive(true)"
                  />
                }
              }
            </div>
          </bba-page-header>

          <div class="sections">
            <bba-card [heading]="'inventory.product.data' | translate">
              <bba-key-value data-testid="product-data" [items]="facts()" />
            </bba-card>

            <bba-card [heading]="'inventory.product.accounts' | translate">
              <bba-key-value data-testid="product-accounts" [items]="accountItems()" />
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
            </bba-card>
          </div>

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
                              <td>{{ 'inventory.movementKind.' + move.kind | translate }}</td>
                              <td class="mono cell-nowrap">{{ move.documentNumber ?? '—' }}</td>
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
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(22rem, 1fr));
      gap: var(--space-4);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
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
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly kardex = signal<Kardex>({ state: 'idle' });
  protected readonly loadingMore = signal(false);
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

  protected back(): void {
    void this.router.navigate(['/inventario/articulos']);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', product: await firstValueFrom(this.api.getProduct({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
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
  protected async edit(): Promise<void> {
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
        action: () => firstValueFrom(this.api.updateProduct({ path: { id: p.id }, header: { 'If-Match': `"${p.version}"` } }, { active }))
      })
    );
    if (done) this.toast.success(`inventory.product.done.${verb}`);
    await this.reload();
  }

  private t(key: string): string {
    return this.translate.instant(`inventory.${key}`) as string;
  }
}
