import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { CustomerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CustomerDialog, type CustomerDialogData } from './customer-dialog';
import { ALL_SEGMENTS, type CustomerSegment, type CustomerStatus, STATUSES, STATUS_TONE } from './customer-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: CustomerResponse[]; hasNext: boolean; total: number; receivablesTotal: number | null };

/** The five tiles: a key, the statuses it counts (none: every customer). */
const TILES: readonly { key: string; statuses: readonly CustomerStatus[] }[] = [
  { key: 'all', statuses: [] },
  { key: 'ACTIVO', statuses: ['ACTIVO'] },
  { key: 'PENDIENTE_VALIDACION', statuses: ['PENDIENTE_VALIDACION'] },
  { key: 'PENDIENTE_APROBACION', statuses: ['PENDIENTE_APROBACION'] },
  { key: 'STOPPED', statuses: ['INACTIVO', 'BLOQUEADO'] }
];

const SIZE = 50;
const SORTS = ['code', '-code', 'legalName', '-legalName'] as const;

/**
 * "Clientes" (UC-CLI-001), parallel to "Proveedores": the tiles count by status and filter the list when pressed; search by code,
 * names or NIT; a status filter; code order by default, sortable by name. All in the URL (`?q=&estado=ACTIVO&orden=legalName&pagina=2`;
 * the "stopped" tile is `estado=STOPPED`). The consumer final is listed with its tag. "Nuevo cliente" for who may request one
 * (UC-CLI-003); a row opens the customer. 7b-1 (UC-CLI-001 A3): when the API sends the receivables (`sale.read`), the tile "Cartera
 * abierta" (the company's total, not a filter), the column "Saldo" and the available credit under "Crédito"; "Facturar" on an
 * ACTIVO row for `sale.create` opens the issue page with the customer chosen (a route of the sales area, never its code). Since
 * T-AR (BR-CLI-013): a second row of tiles counts the customers by segment and filters by it when pressed, "Pendiente de clasificar"
 * the customers from before the segments; a segment filter (`?segmento=SOCIO`), the column "Segmento", and the search also finds a
 * CUI and an employee code.
 */
@Component({
  selector: 'bba-customers-page',
  // V231's navy workspace (ADR-0024, 1i): the Cuentas por cobrar workspace, as the suppliers'.
  host: { class: 'navy-workspace' },
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    SelectComponent,
    KpiTileComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.customers.list.title' | translate" [subtitle]="'partners.customers.list.subtitle' | translate">
      <div actions>
        @if (canApprovals) {
          <bba-button
            variant="outlined"
            icon="fact_check"
            data-testid="open-approvals"
            [label]="'partners.customers.list.approvals' | translate"
            (clicked)="openApprovals()"
          />
        }
        @if (session.can('customer.block')) {
          <bba-button
            variant="outlined"
            icon="playlist_remove"
            data-testid="open-cleanup"
            [label]="'partners.cleanup.open' | translate"
            (clicked)="openCleanup()"
          />
        }
        @if (session.can('customer.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-customer"
            [label]="'partners.customers.list.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <ul
      class="tiles"
      [class.six]="receivablesTotal() !== null"
      data-testid="customer-tiles"
      [attr.aria-label]="'partners.customers.list.tiles' | translate"
    >
      @for (tile of tiles; track tile.key) {
        <li [class.wide]="tile.key === 'all'">
          <bba-kpi-tile
            [attr.data-tile]="tile.key"
            [label]="'partners.customers.list.tile.' + tile.key | translate"
            [value]="counts()[tile.key] === undefined ? '…' : formatCount(counts()[tile.key]!)"
            [pressed]="statusFilter() === tile.key || (tile.key === 'all' && statusFilter() === null)"
            (toggled)="pickTile(tile.key)"
          />
        </li>
      }
      @if (receivablesTotal() !== null) {
        <li>
          <bba-kpi-tile
            data-tile="receivables"
            [label]="'partners.customers.list.tile.receivables' | translate"
            [value]="'Q ' + money(receivablesTotal()!)"
          />
        </li>
      }
    </ul>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search
        class="search"
        [label]="'partners.customers.list.search' | translate"
        [value]="q() ?? ''"
        (valueChange)="search($event)"
      />
      <bba-select
        class="status"
        [label]="'partners.list.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'partners.list.allStatuses' | translate"
      />
      <bba-select
        class="status"
        data-field="segment"
        [label]="'partners.customers.fields.segment' | translate"
        [control]="segment"
        [options]="segmentOptions()"
        [emptyLabel]="'partners.customers.list.allSegments' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.customers.list.loading' | translate" />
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
              icon="badge"
              [title]="'partners.customers.list.emptyTitle' | translate"
              [body]="'partners.customers.list.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="customer-count">
            {{
              (filtered() ? 'partners.list.countFiltered' : 'partners.customers.list.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="customers"
            [label]="'partners.customers.list.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="code" [label]="'partners.list.code' | translate"></th>
                <th bba-sort-header="legalName" [label]="'partners.customers.list.customer' | translate"></th>
                <th scope="col">{{ 'partners.list.nit' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'partners.customers.fields.segment' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'partners.customers.list.contact' | translate }}</th>
                <th scope="col" class="hide-xs">
                  {{ 'partners.customers.list.credit' | translate
                  }}<bba-info-tip text="partners.customers.list.creditTip" [topic]="'partners.customers.list.credit' | translate" />
                </th>
                @if (showBalance()) {
                  <th scope="col" class="num hide-xs">{{ 'partners.customers.list.balance' | translate }}</th>
                }
                <th scope="col" class="hide-sm">{{ 'partners.customers.list.vat' | translate }}</th>
                @if (canInvoice) {
                  <th scope="col">
                    <span class="sr-only">{{ 'partners.customers.list.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (customer of $any(load()).items; track customer.id) {
                <tr [attr.data-code]="customer.code">
                  <td class="mono cell-nowrap">{{ customer.code }}</td>
                  <th scope="row">
                    <a
                      class="link name"
                      data-testid="customer-link"
                      [routerLink]="['/socios/clientes', customer.id]"
                      [state]="origin.from()"
                      >{{ customer.legalName }}</a
                    >
                    <!-- PARTNERS-03: the status sits under the name, so the column that says whether a customer can be invoiced never clips. -->
                    <bba-status-tag
                      class="tag"
                      data-testid="customer-status"
                      [tone]="tone(customer.status)"
                      [label]="'partners.status.' + customer.status | translate"
                    />
                    @if (customer.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'partners.barred.' + bar.role" />
                    }
                    @if (customer.tradeName) {
                      <span class="sub text-secondary">{{ customer.tradeName }}</span>
                    }
                    @if (customer.finalConsumer) {
                      <bba-status-tag
                        class="tag"
                        data-testid="final-consumer"
                        tone="info"
                        [label]="'partners.customers.finalConsumer' | translate"
                      />
                    }
                  </th>
                  <td class="mono">{{ customer.nit }}</td>
                  <td class="hide-sm" data-testid="customer-segment">
                    <span class="line">{{ 'partners.customers.segment.' + customer.segment | translate }}</span>
                    @if (customer.employeeCode) {
                      <span class="sub text-secondary mono">{{ customer.employeeCode }}</span>
                    }
                  </td>
                  <td class="wide-col">
                    @if (customer.contactName || customer.phone || customer.email) {
                      @if (customer.contactName) {
                        <span class="line">{{ customer.contactName }}</span>
                      }
                      @if (customer.phone) {
                        <span class="sub text-secondary">{{ customer.phone }}</span>
                      }
                      @if (customer.email) {
                        <span class="sub text-secondary">{{ customer.email }}</span>
                      }
                    } @else {
                      <span class="text-secondary">—</span>
                    }
                  </td>
                  <td class="hide-xs cell-nowrap">
                    <span class="line" data-testid="customer-credit">{{ credit(customer) }}</span>
                    @if (available(customer); as text) {
                      <span class="sub text-secondary" data-testid="customer-available">{{ text }}</span>
                    }
                  </td>
                  @if (showBalance()) {
                    <td class="num hide-xs cell-nowrap" data-testid="customer-balance">{{ money(customer.receivablesBalance ?? 0) }}</td>
                  }
                  <td class="hide-sm">
                    @if (customer.vatExempt) {
                      <bba-status-tag tone="info" [label]="'partners.customers.vat.exempt' | translate" />
                    } @else {
                      <span class="text-secondary">{{ 'partners.customers.vat.subject' | translate }}</span>
                    }
                  </td>
                  @if (canInvoice) {
                    <td class="cell-nowrap">
                      @if (customer.status === 'ACTIVO') {
                        <bba-button
                          variant="text"
                          size="sm"
                          icon="sell"
                          data-testid="invoice-customer"
                          [label]="'partners.customers.invoice' | translate"
                          (clicked)="invoice(customer)"
                        />
                      }
                    </td>
                  }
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
    .tiles {
      display: grid;
      /* Three tiles a row beside the menu, all five from xl, two on a phone with the total across both. */
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
      @include bp.up(xl) {
        grid-template-columns: repeat(5, minmax(0, 1fr));
      }
      &.six {
        @include bp.up(xl) {
          grid-template-columns: repeat(6, minmax(0, 1fr));
        }
      }
      @include bp.down(xs) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
    .wide {
      @include bp.down(xs) {
        grid-column: 1 / -1;
      }
    }
    .search {
      flex: 1 1 16rem;
    }
    .status {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .name,
    .sub,
    .line {
      display: block;
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .sub {
      font-weight: var(--font-weight-regular);
      font-size: var(--font-size-caption);
    }
    .tag {
      display: inline-block;
      margin-top: var(--space-1);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .hide-xs {
      @include bp.down(xs) {
        display: none;
      }
    }
    /* Below xl the contact is on the customer's page: the balance and "Facturar" (7b-1) need the width. */
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .count {
      margin: 0;
    }
  `
})
export class CustomersPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  /** T-AR (BR-CLI-013): one segment, `?segmento=SOCIO`. */
  readonly segmento = input<string | undefined>();
  /** 15a (UC-SAL-003 A13): `?nuevo=si&nombre=&nit=` opens "Solicitar cliente" with a quote's prospect, then leaves the URL. */
  readonly nuevo = input<string | undefined>();
  readonly nombre = input<string | undefined>();
  readonly nit = input<string | undefined>();

  private readonly api = inject(CliApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly tiles = TILES;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly counts = signal<Record<string, number | undefined>>({});
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`partners.status.${value}`) as string
  }));
  protected readonly segmentCounts = signal<Record<string, number | undefined>>({});
  protected readonly segment = new FormControl<string | null>(null);
  /** PARTNERS-12: the segment counts live in the filter's options ("Institucional (4)"), not in four more tiles. */
  protected readonly segmentOptions = computed<SelectOption[]>(() =>
    ALL_SEGMENTS.map((value) => {
      const label = this.translate.instant(`partners.customers.segment.${value}`) as string;
      const count = this.segmentCounts()[value];
      return {
        value,
        label: count === undefined ? label : (this.translate.instant('partners.customers.list.segmentOption', { label, count }) as string)
      };
    })
  );
  protected readonly formatCount = formatCount;
  protected readonly canInvoice = this.session.can('sale.create');
  /** UC-CLI-001 A5: the tray is offered to who reviews, approves or loads rosters; `customer.read` alone keeps the list. */
  protected readonly canApprovals =
    this.session.can('customer.review') || this.session.can('customer.approve') || this.session.can('customer.create');
  private generation = 0;

  /** 7b-1, UC-CLI-001 A3: the receivables, only when the API sends them (`sale.read`); never shown as 0 when it does not. */
  protected readonly receivablesTotal = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.receivablesTotal : null;
  });
  protected readonly showBalance = computed(() => this.receivablesTotal() !== null);

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : 'code'));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly statusFilter = computed(() => {
    const value = this.estado() ?? '';
    return (STATUSES as readonly string[]).includes(value) || value === 'STOPPED' ? value : null;
  });
  protected readonly segmentFilter = computed<CustomerSegment | null>(() => {
    const value = this.segmento() ?? '';
    return (ALL_SEGMENTS as readonly string[]).includes(value) ? (value as CustomerSegment) : null;
  });
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter() || this.segmentFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.segmentFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter() === 'STOPPED' ? null : this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.segment.setValue(this.segmentFilter(), { emitEvent: false });
    this.segment.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ segmento: value, pagina: null }));
    void this.loadCounts();
    void this.loadSegmentCounts();
    if (this.nuevo() === 'si') {
      const prefill = { legalName: (this.nombre() ?? '').slice(0, 200), nit: this.nit()?.slice(0, 20) ?? null };
      this.navigate({ nuevo: null, nombre: null, nit: null });
      if (this.session.can('customer.create')) void this.create(prefill);
    }
  }

  protected tone(status: CustomerStatus) {
    return STATUS_TONE[status] ?? 'neutral';
  }

  /** "Q 50,000.00 · 30 días" or "Contado" (BR-CLI-003). */
  protected credit(customer: CustomerResponse): string {
    return customer.creditEnabled
      ? (this.translate.instant('partners.customers.creditValue', {
          amount: formatMoney(customer.creditLimit),
          days: customer.creditDays
        }) as string)
      : (this.translate.instant('partners.customers.cash') as string);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** "Disponible Q 39,000.00" for a credit customer whose balance the API sends. */
  protected available(customer: CustomerResponse): string | null {
    if (!customer.creditEnabled || customer.receivablesBalance === null || customer.receivablesBalance === undefined) return null;
    return this.translate.instant('partners.customers.available', {
      amount: formatMoney(Math.max(0, customer.creditLimit - customer.receivablesBalance))
    }) as string;
  }

  /** UC-SAL-003 trigger: the issue page with this customer chosen. */
  protected invoice(customer: CustomerResponse): void {
    void this.origin.open(this.router.createUrlTree(['/ventas/nueva'], { queryParams: { cliente: customer.id } }));
  }

  protected pickTile(key: string): void {
    const estado = key === 'all' || this.statusFilter() === key ? null : key;
    this.status.setValue(estado === 'STOPPED' ? null : estado, { emitEvent: false });
    this.navigate({ estado, pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === 'code' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.segment.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, segmento: null, pagina: null });
  }

  protected openApprovals(): void {
    void this.router.navigate(['/socios/clientes/aprobaciones']);
  }

  /** UC-CLI-013: "Depuración de clientes". */
  protected openCleanup(): void {
    void this.router.navigate(['/socios/clientes/depuracion']);
  }

  /** UC-CLI-003: the new customer opens on its page. */
  protected async create(prefill?: CustomerDialogData['prefill']): Promise<void> {
    const data: CustomerDialogData = { customer: null, ...(prefill ? { prefill } : {}) };
    const saved = await firstValueFrom(
      this.dialog
        .open<CustomerDialog, CustomerDialogData, CustomerResponse>(CustomerDialog, {
          ...dialogSize('lg', { look: 'navy' }),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('partners.customers.dialog.created');
    void this.origin.open(`/socios/clientes/${saved.id}`);
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private statusesOf(key: string | null): CustomerStatus[] {
    if (key === null) return [];
    return [...(TILES.find((tile) => tile.key === key)?.statuses ?? [key as CustomerStatus])];
  }

  /** Each tile is the `total` of the list with its statuses and one row (UC-CLI-001, "Counts"). */
  private async loadCounts(): Promise<void> {
    await Promise.all(
      TILES.map(async (tile) => {
        try {
          const answer = await firstValueFrom(
            this.api.listCustomers({ query: { ...(tile.statuses.length ? { status: [...tile.statuses] } : {}), size: 1 } })
          );
          this.counts.update((counts) => ({ ...counts, [tile.key]: answer.page.total ?? 0 }));
        } catch {
          // The list shows its own error state; a tile without a count shows "…".
        }
      })
    );
  }

  /** Each segment tile is the `total` of the list with that segment and one row (BR-CLI-013; UC-CLI-001, "Counts"). */
  private async loadSegmentCounts(): Promise<void> {
    await Promise.all(
      ALL_SEGMENTS.map(async (segment) => {
        try {
          const answer = await firstValueFrom(this.api.listCustomers({ query: { segment: [segment], size: 1 } }));
          this.segmentCounts.update((counts) => ({ ...counts, [segment]: answer.page.total ?? 0 }));
        } catch {
          // The list shows its own error state; a tile without a count shows "…".
        }
      })
    );
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const statuses = this.statusesOf(this.statusFilter());
    try {
      const answer = await firstValueFrom(
        this.api.listCustomers({
          query: {
            ...(this.q() ? { q: this.q() } : {}),
            ...(statuses.length ? { status: statuses } : {}),
            ...(this.segmentFilter() ? { segment: [this.segmentFilter()!] } : {}),
            sort: this.sort(),
            page: this.page(),
            size: SIZE
          }
        })
      );
      if (generation === this.generation)
        this.load.set({
          state: 'ready',
          items: answer.items,
          hasNext: answer.page.hasNext,
          total: answer.page.total ?? answer.items.length,
          receivablesTotal: answer.receivablesTotal ?? null
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
