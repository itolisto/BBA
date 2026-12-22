import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashVoucherResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ToggleOption,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { idFilterOf, orderPageOf, searchOf } from '../order-rules';
import {
  DEFAULT_VOUCHER_SORT,
  VOUCHER_SORTS,
  VOUCHER_STATUSES,
  VOUCHER_TONE,
  type VoucherStatus,
  voucherListQuery
} from './petty-cash-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PettyCashVoucherResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Comprobantes de caja chica" (UC-PAY-049): what the custodians spent from the funds, newest date first. The open ones by default;
 * status chips (`?estado=todos` for every one), a search of the document or the description, one fund (`?fondo=`, from the fund's
 * page), sortable by date and amount, all in the URL. A row opens the voucher's page; "Nuevo comprobante" is the custodian's
 * (`petty_cash.operate`, UC-PAY-065).
 */
@Component({
  selector: 'bba-petty-cash-vouchers-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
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
    <bba-page-header
      [title]="'purchasing.vouchers.title' | translate"
      [subtitle]="'purchasing.vouchers.subtitle' | translate"
      [back]="arrivedFrom"
    >
      <div actions>
        @if (canOperate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-voucher"
            [label]="'purchasing.vouchers.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="voucher-status-chips"
      [label]="'purchasing.vouchers.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    @if (fundFilter(); as fund) {
      <bba-banner tone="info" data-testid="fund-filter">
        {{ 'purchasing.vouchers.ofFund' | translate: { name: fundName() } }}
        <bba-button variant="text" icon="close" [label]="'purchasing.vouchers.allFunds' | translate" (clicked)="allFunds()" />
      </bba-banner>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="voucher-search"
          [label]="'purchasing.vouchers.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.vouchers.loading' | translate" />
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
              icon="receipt"
              [title]="'purchasing.vouchers.emptyTitle' | translate"
              [body]="'purchasing.vouchers.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="vouchers"
            [label]="'purchasing.vouchers.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="voucherDate" [label]="'purchasing.voucher.date' | translate"></th>
                <th scope="col">{{ 'purchasing.voucher.number' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.voucher.fund' | translate }}</th>
                <th scope="col">{{ 'purchasing.voucher.document' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'purchasing.voucher.description' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'purchasing.voucher.amount' | translate"></th>
                <th scope="col">{{ 'purchasing.voucher.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (voucher of $any(load()).items; track voucher.id) {
                <tr [attr.data-id]="voucher.id" [attr.data-ref]="voucher.documentRef">
                  <td class="cell-nowrap">{{ date(voucher.voucherDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="link"
                      data-testid="voucher-link"
                      [routerLink]="['/compras/comprobantes-caja-chica', voucher.id]"
                      [state]="origin.from()"
                      >{{ voucher.voucherNo }}</a
                    >
                  </th>
                  <td class="hide-xs">{{ voucher.fund.name }}</td>
                  <td>{{ voucher.documentRef }}</td>
                  <td class="hide-sm">{{ voucher.description }}</td>
                  <td class="num cell-nowrap" data-testid="voucher-amount">{{ money(voucher.amount) }}</td>
                  <td>
                    <bba-status-tag data-testid="voucher-status" [tone]="tone(voucher.status)" [label]="statusLabel(voucher.status)" />
                  </td>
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
    .search {
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
  `
})
export class PettyCashVouchersPage {
  readonly estado = input<string | undefined>();
  readonly fondo = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <the page that sent the person here>" (UX-2); none when the page was reached from the menu or a bookmark. Read once. */
  protected readonly arrivedFrom = this.origin.arrived();
  private readonly session = inject(SessionStore);

  protected readonly canOperate = this.session.can('petty_cash.operate');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = VOUCHER_STATUSES.map((value) => ({
    value,
    label: this.label(`voucherStatus.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    fondo: this.fondo(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  /** No `estado`: the open vouchers, the ones waiting for their replenishment; `todos` is every status. */
  protected readonly statusFilter = computed<VoucherStatus[]>(() => {
    const estado = this.estado();
    return estado === undefined ? ['ABIERTO'] : statusesOf(VOUCHER_STATUSES, estado);
  });
  protected readonly fundFilter = computed(() => idFilterOf(this.fondo()));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (VOUCHER_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_VOUCHER_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(() => this.statusFilter().length > 0 || !!(this.fundFilter() || this.qFilter()));
  /** The filtered fund's name, read from the rows the list answers. */
  protected readonly fundName = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? (load.items[0]?.fund.name ?? '') : '';
  });

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: VoucherStatus) {
    return VOUCHER_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`voucherStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected create(): void {
    void this.origin.open(
      this.router.createUrlTree(['/compras/comprobantes-caja-chica/nuevo'], { queryParams: { fondo: this.fundFilter() } })
    );
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = VOUCHER_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : 'todos', pagina: null });
  }

  protected search(text: string): void {
    const statuses = this.statusFilter();
    this.navigate({ q: searchOf(text), estado: statuses.length > 0 ? statuses.join(',') : 'todos', pagina: null });
  }

  protected allFunds(): void {
    this.navigate({ fondo: null, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_VOUCHER_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: 'todos', fondo: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = voucherListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listPettyCashVouchers({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
