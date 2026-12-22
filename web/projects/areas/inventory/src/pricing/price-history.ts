import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BranchRef, PriceChangeResponse, PriceTier } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BASE_SCOPE, isId, isoDay, scopeOf, sortedTiers } from './pricing-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PriceChangeResponse[]; hasNext: boolean };

const SIZE = 50;
/** A price batch's number (BR-NUM-002), as UC-INV-026's filter accepts it. */
const BATCH_NUMBER = /^MP-[0-9]{4}-[0-9]{6,7}$/;

/**
 * "Historial de cambios" of "Fijación de precios" (UC-INV-026, `product.read`): the price history newest first (BR-INV-025),
 * filtered by branch (`?ambito=<id>`, or `BASE` for the base and tier changes), dates (`?desde=&hasta=`) and, from a product's page,
 * the product (`?articulo=<id>`), in pages (`?hpagina=`). Each row: Fecha, Artículo, Sucursal, Anterior, Nuevo, Usuario, Motivo,
 * "Bajo el costo" when confirmed below cost (BR-INV-026) and, for `stock_cost.read`, the average cost then. Its filters are its own:
 * the price list's branch does not narrow it, so the base changes stay in view.
 */
@Component({
  selector: 'bba-price-history',
  imports: [
    FiltersBarComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="select"
        data-testid="history-scope"
        [label]="'inventory.pricing.history.scope' | translate"
        [control]="scopeControl"
        [options]="scopeOptions()"
        [emptyLabel]="'inventory.pricing.history.allScopes' | translate"
      />
      <bba-date-input class="date" [label]="'inventory.pricing.history.from' | translate" [control]="fromControl" name="from" />
      <bba-date-input class="date" [label]="'inventory.pricing.history.to' | translate" [control]="toControl" name="to" />
    </bba-filters-bar>
    @if (batchFilter(); as batch) {
      <p class="text-secondary only" data-testid="history-batch">
        {{ 'inventory.pricing.history.onlyBatch' | translate: { number: batch } }}
      </p>
    }
    @if (productFilter()) {
      <p class="text-secondary only" data-testid="history-product">
        {{ 'inventory.pricing.history.onlyProduct' | translate: { product: productLabel() } }}
      </p>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.pricing.history.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="history"
              [title]="'inventory.pricing.history.emptyTitle' | translate"
              [body]="'inventory.pricing.history.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="price-history"
            [stickyFirstColumn]="true"
            [label]="'inventory.pricing.tabs.history' | translate"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'inventory.pricing.history.date' | translate }}</th>
                <th scope="col">{{ 'inventory.pricing.history.product' | translate }}</th>
                <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.pricing.history.before' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.pricing.history.after' | translate }}</th>
                @if (costs) {
                  <th scope="col" class="num">{{ 'inventory.pricing.history.costThen' | translate }}</th>
                }
                <th scope="col">{{ 'inventory.pricing.history.user' | translate }}</th>
                <th scope="col">{{ 'inventory.pricing.history.reason' | translate }}</th>
                <th scope="col">{{ 'inventory.pricing.history.batch' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of $any(load()).items; track row.id) {
                <tr [attr.data-product]="row.product.code" [attr.data-branch]="row.branch?.code ?? 'BASE'">
                  <td class="cell-nowrap">{{ instant(row.changedAt) }}</td>
                  <th scope="row">
                    <span class="mono">{{ row.product.code }}</span> {{ row.product.name }}
                  </th>
                  <td>{{ row.branch ? row.branch.code + ' ' + row.branch.name : ('inventory.pricing.history.base' | translate) }}</td>
                  <td class="num" data-testid="history-before">
                    @for (line of prices(row.before, !!row.branch); track $index) {
                      <span class="price-line cell-nowrap">{{ line }}</span>
                    }
                  </td>
                  <td class="num" data-testid="history-after">
                    @for (line of prices(row.after, !!row.branch); track $index) {
                      <span class="price-line cell-nowrap">{{ line }}</span>
                    }
                    @if (row.belowCost) {
                      <bba-status-tag
                        data-testid="below-cost-tag"
                        tone="warning"
                        [label]="'inventory.pricing.history.belowCost' | translate"
                      />
                    }
                  </td>
                  @if (costs) {
                    <td class="num cell-nowrap">{{ money(row.averageCost) }}</td>
                  }
                  <td data-testid="history-user">{{ row.changedBy.name ?? '—' }}</td>
                  <td data-testid="history-reason">{{ row.reason ?? ('inventory.pricing.history.created' | translate) }}</td>
                  <td class="mono cell-nowrap" data-testid="history-batch-number">{{ row.batchNumber ?? '—' }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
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
    .select,
    .date {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .only {
      margin: 0;
    }
    .price-line {
      display: block;
    }
  `
})
export class PriceHistory implements OnInit {
  /** The company's branches, for the branch filter. */
  readonly branches = input.required<readonly BranchRef[]>();
  readonly ambito = input<string | undefined>();
  readonly articulo = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly hpagina = input<string | undefined>();
  /** One batch's rows (`?lote=MP-…`), where a published batch opens (UC-INV-042). */
  readonly lote = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly costs = inject(SessionStore).can('stock_cost.read');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly scopeControl = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  protected readonly scope = computed(() => scopeOf(this.ambito()));
  protected readonly productFilter = computed(() => (isId(this.articulo()) ? this.articulo()! : null));
  protected readonly batchFilter = computed(() => (BATCH_NUMBER.test(this.lote() ?? '') ? this.lote()! : null));
  private readonly from = computed(() => isoDay(this.desde()));
  private readonly to = computed(() => isoDay(this.hasta()));
  protected readonly page = computed(() => Math.max(1, Number(this.hpagina()) || 1));
  protected readonly filtered = computed(() => !!(this.scope() || this.productFilter() || this.batchFilter() || this.from() || this.to()));
  protected readonly scopeOptions = computed<SelectOption[]>(() => [
    { value: BASE_SCOPE, label: this.translate.instant('inventory.pricing.history.base') as string },
    ...this.branches().map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  ]);
  /** The product of `?articulo=`, named from the rows (the history carries it); its id until a row says. */
  protected readonly productLabel = computed(() => {
    const load = this.load();
    const product = load.state === 'ready' ? load.items.find((row) => row.product.id === this.productFilter())?.product : undefined;
    return product ? `${product.code} ${product.name}` : (this.translate.instant('inventory.pricing.history.thisProduct') as string);
  });

  constructor() {
    effect(() => {
      const [scope, from, to] = [this.scope(), this.from(), this.to()];
      this.productFilter();
      this.batchFilter();
      this.page();
      untracked(() => {
        // The URL leads: a menu entry or a link may change it while the tab stays open.
        if (this.scopeControl.value !== scope) this.scopeControl.setValue(scope, { emitEvent: false });
        if (this.fromControl.value !== (from ?? '')) this.fromControl.setValue(from ?? '', { emitEvent: false });
        if (this.toControl.value !== (to ?? '')) this.toControl.setValue(to ?? '', { emitEvent: false });
        void this.reload();
      });
    });
  }

  ngOnInit(): void {
    this.scopeControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ ambito: value, hpagina: null }));
    this.fromControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ desde: isoDay(value), hpagina: null }));
    this.toControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ hasta: isoDay(value), hpagina: null }));
  }

  /**
   * A row's prices, one line each: the base alone as its price, a tier as "12 o más: 9.00". None reads "Sin precio" on a base row
   * and "Sin precio propio" on a branch's (the list applied there before, or applies again after a removal).
   */
  protected prices(tiers: readonly PriceTier[], branch: boolean): string[] {
    if (tiers.length === 0)
      return [this.translate.instant(branch ? 'inventory.pricing.history.noOwnPrice' : 'inventory.pricing.noPrice') as string];
    return sortedTiers(tiers).map((tier) =>
      tier.fromQuantity === 0
        ? formatMoney(tier.unitPrice)
        : (this.translate.instant('inventory.pricing.history.tier', {
            quantity: formatQuantity(tier.fromQuantity),
            price: formatMoney(tier.unitPrice)
          }) as string)
    );
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected goToPage(page: number): void {
    this.navigate({ hpagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.scopeControl.setValue(null, { emitEvent: false });
    this.fromControl.setValue('', { emitEvent: false });
    this.toControl.setValue('', { emitEvent: false });
    this.navigate({ ambito: null, articulo: null, lote: null, desde: null, hasta: null, hpagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const [from, to] = [this.from(), this.to()];
    // The API refuses a range whose start is after its end; the later date alone is kept until the user fixes it.
    const reversed = !!(from && to && from > to);
    if (reversed) {
      this.fromControl.setErrors({ server: { key: 'inventory.pricing.history.rangeInvalid', params: {} } });
      this.fromControl.markAsTouched();
    }
    const range = reversed ? { to: to! } : { ...(from ? { from } : {}), ...(to ? { to } : {}) };
    try {
      const answer = await firstValueFrom(
        this.api.listPriceChanges({
          query: {
            ...(this.scope() ? { branchId: this.scope()! } : {}),
            ...(this.productFilter() ? { productId: this.productFilter()! } : {}),
            ...(this.batchFilter() ? { batchNumber: this.batchFilter()! } : {}),
            ...range,
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
