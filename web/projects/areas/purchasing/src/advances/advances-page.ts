import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AdvanceRefundResponse, AdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  type TabLink,
  TableComponent,
  TabsComponent,
  ToastService,
  type ToggleOption,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  ADVANCE_KINDS,
  ADVANCE_STATUSES,
  ADVANCE_TONE,
  DEFAULT_ADVANCE_SORT,
  DEFAULT_REFUND_SORT,
  REFUND_STATUSES,
  REFUND_TONE,
  advanceKindOf,
  advanceListQuery,
  advanceSearchOf,
  advanceShownOf,
  advanceSortOf,
  advanceStatusFilterOf,
  advancesViewOf,
  refundListQuery,
  refundSortOf,
  refundStatusFilterOf
} from '../advance-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { AdvanceDialog } from './advance-dialog';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: T[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Anticipos" (UC-PAY-027, UC-PAY-031; slice 14c-1 stage d), in the rail's "Cuentas por pagar": two tabs, `?vista=`.
 * - "Anticipos": the advances to suppliers and imports, newest first, filtered by status chips, kind, supplier, "Con saldo"
 *   (`open=true`), dates and a search of the ANT number or the purpose, sortable by date, number and amount; a paid advance with
 *   nothing left shows "Liquidado". "Nuevo anticipo" for who holds `advance.create` (UC-PAY-029).
 * - "Reintegros": the refunds of the advances (RAN), newest first, by status chips and a search of the RAN, ANT or reference.
 * Everything in the URL; pages say only whether there is a next one. V231 has no such screen (its advances are funds handed to
 * employees, the scout's report of 2026-12-11); the design is ours.
 */
@Component({
  selector: 'bba-advances-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
    ComboboxComponent,
    SelectComponent,
    SwitchComponent,
    DateInputComponent,
    TableComponent,
    TabsComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'purchasing.advances.title' | translate" [subtitle]="'purchasing.advances.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-advance"
            [label]="'purchasing.advances.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-tabs [label]="'purchasing.advances.tabs' | translate" [tabs]="tabs()">
      @if (view() === 'anticipos') {
        <div class="region">
          <bba-button-toggle-group
            data-testid="advance-status-chips"
            [label]="'purchasing.advances.status' | translate"
            [options]="statusOptions"
            [selected]="statusFilter()"
            (selectedChange)="pickStatuses($event)"
          />
          <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
            @for (key of [searchKey()]; track key) {
              <bba-search
                class="search"
                data-testid="advance-search"
                [label]="'purchasing.advances.search' | translate"
                [value]="qFilter() ?? ''"
                (valueChange)="search($event)"
              />
            }
            <bba-select
              class="kind"
              data-testid="advance-kind-filter"
              [label]="'purchasing.advance.kind' | translate"
              [control]="kind"
              [options]="kindOptions"
              [emptyLabel]="'purchasing.advances.anyKind' | translate"
            />
            @if (canSuppliers) {
              <bba-combobox
                class="supplier"
                data-testid="advance-supplier-filter"
                [label]="'purchasing.advance.supplier' | translate"
                [control]="supplier"
                [options]="supplierChoices()"
              />
            }
            <bba-date-input class="date" [label]="'purchasing.payments.from' | translate" [control]="from" name="desde" />
            <bba-date-input class="date" [label]="'purchasing.payments.to' | translate" [control]="to" name="hasta" />
            <div class="open">
              <bba-switch data-testid="advance-open-filter" [label]="'purchasing.advances.withBalance' | translate" [control]="open" />
            </div>
          </bba-filters-bar>

          @switch (advances().state) {
            @case ('loading') {
              <bba-spinner [label]="'purchasing.advances.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state [error]="$any(advances()).error" (retry)="reload()" />
            }
            @default {
              @if ($any(advances()).items.length === 0 && page() === 1) {
                @if (filtered()) {
                  <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
                } @else {
                  <bba-empty-state
                    icon="savings"
                    [title]="'purchasing.advances.emptyTitle' | translate"
                    [body]="(canCreate ? 'purchasing.advances.emptyBody' : 'purchasing.advances.emptyBodyReader') | translate"
                  />
                }
              } @else {
                <bba-table
                  data-testid="advances"
                  [label]="'purchasing.advances.title' | translate"
                  [sort]="sort()"
                  [paged]="true"
                  [page]="page()"
                  [hasNext]="$any(advances()).hasNext"
                  (sortChange)="sortBy($event)"
                  (pageChange)="goToPage($event)"
                >
                  <thead>
                    <tr>
                      <th class="hide-xs" bba-sort-header="advanceDate" [label]="'purchasing.advance.date' | translate"></th>
                      <th bba-sort-header="number" [label]="'purchasing.advance.number' | translate"></th>
                      <th scope="col">{{ 'purchasing.advance.supplier' | translate }}</th>
                      <th scope="col" class="wide-col">{{ 'purchasing.advance.purpose' | translate }}</th>
                      <th class="num" bba-sort-header="amount" [label]="'purchasing.advance.amount' | translate"></th>
                      <th scope="col" class="num hide-xs">{{ 'purchasing.advance.balance' | translate }}</th>
                      <th scope="col">{{ 'purchasing.advance.status' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (advance of $any(advances()).items; track advance.id) {
                      <tr [attr.data-id]="advance.id" [attr.data-number]="advance.number">
                        <td class="cell-nowrap hide-xs">{{ date(advance.advanceDate) }}</td>
                        <th scope="row" class="cell-nowrap">
                          <a
                            class="mono link"
                            data-testid="advance-link"
                            [routerLink]="['/compras/anticipos', advance.id]"
                            [state]="origin.from()"
                            >{{ advance.number }}</a
                          >
                          <span class="caption text-secondary">{{ kindLabel(advance.kind) }}</span>
                          <span class="caption text-secondary date-inline">{{ date(advance.advanceDate) }}</span>
                        </th>
                        <td>
                          <span class="block">{{ advance.supplier.legalName }}</span>
                          <span class="caption text-secondary narrow-only">{{ advance.purpose }}</span>
                        </td>
                        <td class="wide-col">{{ advance.purpose }}</td>
                        <td class="num cell-nowrap" data-testid="advance-amount">{{ money(advance.amount) }}</td>
                        <td class="num cell-nowrap hide-xs" data-testid="advance-balance">{{ money(advance.balance) }}</td>
                        <td>
                          <bba-status-tag data-testid="advance-status" [tone]="tone(advance)" [label]="shownLabel(advance)" />
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            }
          }
        </div>
      } @else {
        <div class="region">
          <bba-button-toggle-group
            data-testid="refund-status-chips"
            [label]="'purchasing.advances.status' | translate"
            [options]="refundStatusOptions"
            [selected]="refundStatusFilter()"
            (selectedChange)="pickRefundStatuses($event)"
          />
          <bba-filters-bar [active]="refundFiltered()" (clear)="clearFilters()">
            @for (key of [searchKey()]; track key) {
              <bba-search
                class="search"
                data-testid="refund-search"
                [label]="'purchasing.refunds.search' | translate"
                [value]="qFilter() ?? ''"
                (valueChange)="search($event)"
              />
            }
          </bba-filters-bar>
          @switch (refunds().state) {
            @case ('loading') {
              <bba-spinner [label]="'purchasing.refunds.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state [error]="$any(refunds()).error" (retry)="reload()" />
            }
            @default {
              @if ($any(refunds()).items.length === 0 && page() === 1) {
                @if (refundFiltered()) {
                  <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
                } @else {
                  <bba-empty-state
                    icon="savings"
                    [title]="'purchasing.refunds.emptyTitle' | translate"
                    [body]="'purchasing.refunds.emptyBody' | translate"
                  />
                }
              } @else {
                <bba-table
                  data-testid="refunds"
                  [label]="'purchasing.refunds.title' | translate"
                  [sort]="refundSort()"
                  [paged]="true"
                  [page]="page()"
                  [hasNext]="$any(refunds()).hasNext"
                  (sortChange)="sortBy($event)"
                  (pageChange)="goToPage($event)"
                >
                  <thead>
                    <tr>
                      <th class="hide-xs" bba-sort-header="refundDate" [label]="'purchasing.refund.date' | translate"></th>
                      <th bba-sort-header="number" [label]="'purchasing.refund.number' | translate"></th>
                      <th scope="col">{{ 'purchasing.refund.advance' | translate }}</th>
                      <th scope="col" class="wide-col">{{ 'purchasing.refund.bankAccount' | translate }}</th>
                      <th scope="col" class="wide-col">{{ 'purchasing.refund.reference' | translate }}</th>
                      <th class="num" bba-sort-header="amount" [label]="'purchasing.refund.amount' | translate"></th>
                      <th scope="col">{{ 'purchasing.refund.status' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (refund of $any(refunds()).items; track refund.id) {
                      <tr [attr.data-id]="refund.id" [attr.data-number]="refund.number">
                        <td class="cell-nowrap hide-xs">{{ date(refund.refundDate) }}</td>
                        <th scope="row" class="cell-nowrap">
                          <a
                            class="mono link"
                            data-testid="refund-link"
                            [routerLink]="['/compras/anticipos/reintegros', refund.id]"
                            [state]="origin.from()"
                            >{{ refund.number }}</a
                          >
                          <span class="caption text-secondary date-inline">{{ date(refund.refundDate) }}</span>
                        </th>
                        <td>
                          <span class="block mono">{{ refund.advance.number }}</span>
                          <span class="caption text-secondary">{{ refund.supplier.legalName }}</span>
                        </td>
                        <td class="wide-col">{{ refund.bankAccount.name }}</td>
                        <td class="wide-col mono">{{ refund.reference }}</td>
                        <td class="num cell-nowrap" data-testid="refund-amount">{{ money(refund.amount) }}</td>
                        <td>
                          <bba-status-tag
                            data-testid="refund-status"
                            [tone]="refundTone(refund)"
                            [label]="label('refundStatus.' + refund.status, refund.status)"
                          />
                        </td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            }
          }
        </div>
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .region {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .search {
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier {
      flex: 1 1 16rem;
    }
    .kind {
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
    .open {
      display: flex;
      align-items: center;
    }
    .block,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
    }
    .wide-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
    .narrow-only {
      @include bp.up(lg) {
        display: none;
      }
    }
    .date-inline {
      display: none;
      font-weight: var(--font-weight-regular);
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class AdvancesPage implements OnInit {
  readonly vista = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly saldo = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('advance.create');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly advances = signal<Load<AdvanceResponse>>({ state: 'loading' });
  protected readonly refunds = signal<Load<AdvanceRefundResponse>>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly open = new FormControl(false, { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = ADVANCE_STATUSES.map((value) => ({
    value,
    label: this.label(`advanceStatus.${value}`, value)
  }));
  protected readonly refundStatusOptions: ToggleOption[] = REFUND_STATUSES.map((value) => ({
    value,
    label: this.label(`refundStatus.${value}`, value)
  }));
  protected readonly kindOptions: SelectOption[] = ADVANCE_KINDS.map((value) => ({
    value,
    label: this.label(`advanceKind.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    vista: this.vista(),
    estado: this.estado(),
    tipo: this.tipo(),
    proveedor: this.proveedor(),
    saldo: this.saldo(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly view = computed(() => advancesViewOf(this.vista()));
  protected readonly statusFilter = computed(() => advanceStatusFilterOf(this.estado()));
  protected readonly refundStatusFilter = computed(() => refundStatusFilterOf(this.estado()));
  protected readonly qFilter = computed(() => advanceSearchOf(this.q()));
  protected readonly sort = computed(() => advanceSortOf(this.orden()));
  protected readonly refundSort = computed(() => refundSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      !!(
        advanceKindOf(this.tipo()) ||
        idFilterOf(this.proveedor()) ||
        dateFilterOf(this.desde()) ||
        dateFilterOf(this.hasta()) ||
        this.saldo() === '1' ||
        this.qFilter()
      )
  );
  protected readonly refundFiltered = computed(() => this.refundStatusFilter().length > 0 || !!this.qFilter());
  protected readonly tabs = computed<TabLink[]>(() => {
    const route = '/compras/anticipos';
    const view = this.view();
    // A tab change starts its list afresh: the other tab's filters mean nothing there.
    const reset = { estado: null, tipo: null, proveedor: null, saldo: null, desde: null, hasta: null, q: null, orden: null, pagina: null };
    return [
      {
        id: 'anticipos',
        label: this.t('advances.tabAdvances'),
        route,
        queryParams: { ...reset, vista: null },
        active: view === 'anticipos'
      },
      {
        id: 'reintegros',
        label: this.t('advances.tabRefunds'),
        route,
        queryParams: { ...reset, vista: 'reintegros' },
        active: view === 'reintegros'
      }
    ];
  });

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.supplier.setValue(idFilterOf(this.proveedor()), { emitEvent: false });
    this.kind.setValue(advanceKindOf(this.tipo()), { emitEvent: false });
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.open.setValue(this.saldo() === '1', { emitEvent: false });
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ proveedor: value }));
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ tipo: value }));
    this.open.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ saldo: value ? '1' : null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canSuppliers) void this.loadSupplierChoices();
  }

  protected tone(advance: AdvanceResponse) {
    return ADVANCE_TONE[advanceShownOf(advance)] ?? 'neutral';
  }

  protected refundTone(refund: AdvanceRefundResponse) {
    return REFUND_TONE[refund.status] ?? 'neutral';
  }

  protected shownLabel(advance: AdvanceResponse): string {
    const shown = advanceShownOf(advance);
    return shown === 'LIQUIDADO' ? this.label('advance.paidSettled', shown) : this.label(`advanceStatus.${shown}`, shown);
  }

  protected kindLabel(kind: string): string {
    return this.label(`advanceKind.${kind}`, kind);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = ADVANCE_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : null, pagina: null });
  }

  protected pickRefundStatuses(statuses: readonly string[]): void {
    const ordered = REFUND_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: advanceSearchOf(text) });
  }

  private filterBy(params: Record<string, string | null>): void {
    this.navigate({ ...params, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    const fallback = this.view() === 'reintegros' ? DEFAULT_REFUND_SORT : DEFAULT_ADVANCE_SORT;
    this.navigate({ orden: sort === fallback ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.kind.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.open.setValue(false, { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, tipo: null, proveedor: null, saldo: null, desde: null, hasta: null, q: null, pagina: null });
  }

  /** UC-PAY-029: the dialog records the advance and the page opens it. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<AdvanceDialog, unknown, AdvanceResponse>(AdvanceDialog, { ...dialogSize('md'), autoFocus: 'first-tabbable' })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('purchasing.advanceDialog.done', { number: saved.number });
    void this.origin.open(this.router.createUrlTree(['/compras/anticipos', saved.id]));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
    } catch {
      this.supplierChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const url = this.url();
    if (this.view() === 'reintegros') {
      if (this.refunds().state !== 'ready') this.refunds.set({ state: 'loading' });
      try {
        const answer = await firstValueFrom(this.api.listAdvanceRefunds({ query: refundListQuery(url, SIZE) }));
        if (generation === this.generation) this.refunds.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
      } catch (error) {
        if (generation === this.generation) this.refunds.set({ state: 'error', error: toApiError(error) });
      }
      return;
    }
    if (this.advances().state !== 'ready') this.advances.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listAdvances({ query: advanceListQuery(url, SIZE) }));
      if (generation === this.generation) this.advances.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.advances.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
