import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SalePriceChangeView } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_PRICE_CHANGE_SORT,
  PRICE_CHANGE_KINDS,
  type PriceChangeKind,
  dateFilterOf,
  idFilterOf,
  pageOf,
  priceChangeKindOf,
  priceChangeSortOf
} from '../sale-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SalePriceChangeView[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Cambios de precio" (UC-SAL-013, `/ventas/cambios-de-precio`, menu for `price_override.read`): every line sold off its list price
 * and every manual discount, each with the seller, the supervisor who authorised it, the reason and the time, newest sale first;
 * filtered by branch, kind and sale date, sortable by date and number, all in the URL (`?sucursal=&tipo=&desde=&hasta=&orden=&pagina=`).
 * The sale's number opens it for `sale.read`.
 */
@Component({
  selector: 'bba-price-changes-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    FiltersBarComponent,
    ComboboxComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.priceChanges.title' | translate" [subtitle]="'sales.priceChanges.subtitle' | translate" />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @if (canBranches) {
        <bba-combobox
          class="wide"
          data-testid="branch-filter"
          [label]="'sales.priceChanges.branch' | translate"
          [control]="branch"
          [options]="branchChoices()"
        />
      }
      <bba-select
        class="narrow"
        data-testid="kind-filter"
        [label]="'sales.priceChanges.kindLabel' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'sales.priceChanges.anyKind' | translate"
      />
      <bba-date-input class="date" [label]="'sales.priceChanges.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.priceChanges.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.priceChanges.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="sell"
              data-testid="no-price-changes"
              [title]="'sales.priceChanges.emptyTitle' | translate"
              [body]="'sales.priceChanges.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="price-changes"
            [stickyFirstColumn]="true"
            [label]="'sales.priceChanges.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="saleDate" [label]="'sales.priceChanges.date' | translate"></th>
                <th bba-sort-header="number" [label]="'sales.priceChanges.sale' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'sales.priceChanges.branch' | translate }}</th>
                <th scope="col">{{ 'sales.priceChanges.what' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.priceChanges.list' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.priceChanges.sold' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.priceChanges.seller' | translate }}</th>
                <th scope="col">{{ 'sales.priceChanges.cosigner' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'sales.priceChanges.reason' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (change of $any(load()).items; track change.sale.id + '-' + change.lineNo) {
                <tr [attr.data-sale]="change.sale.number" [attr.data-line]="change.lineNo">
                  <td class="cell-nowrap">{{ date(change.sale.saleDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    @if (canSales) {
                      <a class="mono link" data-testid="change-sale" [routerLink]="['/ventas', change.sale.id]" [state]="origin.from()">{{
                        change.sale.number
                      }}</a>
                    } @else {
                      <span class="mono">{{ change.sale.number }}</span>
                    }
                    @if (change.sale.status === 'ANULADA') {
                      <span class="caption text-secondary">{{ 'sales.priceChanges.voided' | translate }}</span>
                    }
                  </th>
                  <td class="hide-sm">{{ change.branch.code }} {{ change.branch.name }}</td>
                  <td data-testid="change-what">
                    @if (change.kind === 'LINE_PRICE') {
                      <span class="block">{{ change.product?.code }} {{ change.product?.name }}</span>
                      <span class="caption text-secondary">{{
                        'sales.priceChanges.lineOf' | translate: { no: change.lineNo, quantity: quantity(change.quantity) }
                      }}</span>
                    } @else {
                      <span class="block">{{ 'sales.priceChanges.kind.DISCOUNT' | translate }}</span>
                      <span class="caption text-secondary">{{
                        'sales.priceChanges.subtotal' | translate: { subtotal: money(change.subtotal) }
                      }}</span>
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="change-list">
                    {{ change.kind === 'LINE_PRICE' ? money(change.listPrice) : '—' }}
                  </td>
                  <td class="num cell-nowrap" data-testid="change-sold">
                    {{ change.kind === 'LINE_PRICE' ? money(change.unitPrice) : '− ' + money(change.discount) }}
                  </td>
                  <td class="hide-sm" data-testid="change-seller">{{ change.seller.name ?? '—' }}</td>
                  <td data-testid="change-cosigner">
                    <span class="block">{{ change.cosigner.name ?? '—' }}</span>
                    <span class="caption text-secondary">{{ instant(change.authorizedAt) }}</span>
                  </td>
                  <td class="wide-col" data-testid="change-reason">{{ change.reason }}</td>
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
    .wide {
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 1 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
    .block,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .wide-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
  `
})
export class PriceChangesPage implements OnInit {
  readonly sucursal = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly dim = inject(DimApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly canBranches = canLookUpDimensions((code) => this.session.can(code));
  protected readonly canSales = this.session.can('sale.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly branchChoices = signal<ComboOption[]>([]);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly kindOptions: SelectOption[] = PRICE_CHANGE_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`sales.priceChanges.kind.${value}`) as string
  }));
  private generation = 0;

  protected readonly branchFilter = computed(() => idFilterOf(this.sucursal()));
  protected readonly kindFilter = computed(() => priceChangeKindOf(this.tipo()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly sort = computed(() => priceChangeSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => !!(this.branchFilter() || this.kindFilter() || this.fromFilter() || this.toFilter()));

  constructor() {
    effect(() => {
      this.branchFilter();
      this.kindFilter();
      this.fromFilter();
      this.toFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canBranches) void this.loadBranchChoices();
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : `Q ${formatMoney(cents)}`;
  }

  protected quantity(thousandths: number | null | undefined): string {
    return thousandths === null || thousandths === undefined ? '—' : formatQuantity(thousandths);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_PRICE_CHANGE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.branch, this.kind]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ sucursal: null, tipo: null, desde: null, hasta: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadBranchChoices(): Promise<void> {
    try {
      this.branchChoices.set([...(await loadDimensionOptions(this.dim)).branches]);
    } catch (error) {
      // A refused or failed lookup is said, never read as \"no branches\" (BR-AUTH-017).
      this.branchChoices.set([]);
      this.toast.error(errorKey(toApiError(error).code));
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const kind: PriceChangeKind | null = this.kindFilter();
      // Dates typed the wrong way round are read as the range they name.
      const [from, to] = [this.fromFilter(), this.toFilter()];
      const range = from && to && from > to ? { from: to, to: from } : { from, to };
      const answer = await firstValueFrom(
        this.api.listSalePriceChanges({
          query: {
            ...(this.branchFilter() ? { branchId: this.branchFilter()! } : {}),
            ...(kind ? { kind } : {}),
            ...(range.from ? { from: range.from } : {}),
            ...(range.to ? { to: range.to } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
