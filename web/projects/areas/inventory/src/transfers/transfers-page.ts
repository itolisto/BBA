import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { BranchRef, TransferResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ConfirmDialogService,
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
  TableComponent,
  ToastService,
  dialogSize,
  formatCount,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { TRANSFER_STATUSES, TRANSFER_TONE, type TransferStatus, transferBarred } from '../inventory-rules';
import { TransferDialog, type TransferDialogData } from './transfer-dialog';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: TransferResponse[]; hasNext: boolean; total: number };

const SIZE = 50;
const SORTS = ['number', '-number', 'requestedOn', '-requestedOn'] as const;
const DEFAULT_SORT = '-number';
const REASON_LENGTH = 500;

/**
 * "Traslados entre sucursales" (UC-INV-008): the company's transfers, newest number first, with a status filter, a search over the
 * number and the product, and the sort by number or date; all in the URL (`?estado=PENDIENTE&q=&orden=requestedOn&pagina=2`).
 * "Nuevo traslado" for who may request one (UC-INV-009). On a pending row, "Autorizar" and "Rechazar" for who holds
 * `stock_transfer.approve` (UC-INV-010, UC-INV-011); the person who requested it sees them disabled with the reason
 * (BR-APR-002), and the API decides. Each action sends the version on screen as `If-Match`.
 */
@Component({
  selector: 'bba-transfers-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.transfers.title' | translate" [subtitle]="'inventory.transfers.subtitle' | translate">
      <div actions>
        @if (session.can('stock_transfer.create')) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-transfer"
            [label]="'inventory.transfers.new' | translate"
            [loading]="opening()"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-search class="search" [label]="'inventory.transfers.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
      <bba-select
        class="select"
        data-testid="status-filter"
        [label]="'inventory.transfers.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'inventory.transfers.allStatuses' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.transfers.loading' | translate" />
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
              icon="swap_horiz"
              [title]="'inventory.transfers.emptyTitle' | translate"
              [body]="'inventory.transfers.emptyBody' | translate"
            />
          }
        } @else {
          <p class="text-secondary count" data-testid="transfer-count">
            {{
              ($any(load()).total === 1 ? 'inventory.transfers.countOne' : 'inventory.transfers.count')
                | translate: { count: formatCount($any(load()).total) }
            }}
          </p>
          <bba-table
            data-testid="transfers"
            [label]="'inventory.transfers.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'inventory.transfers.number' | translate"></th>
                <th bba-sort-header="requestedOn" [label]="'inventory.transfers.requested' | translate"></th>
                <th scope="col">{{ 'inventory.transfers.route' | translate }}</th>
                <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                <th scope="col">{{ 'inventory.transfers.status' | translate }}</th>
                @if (costs) {
                  <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                }
                @if (canDecide) {
                  <th scope="col" class="actions cell-nowrap">{{ 'inventory.transfers.actions' | translate }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (transfer of $any(load()).items; track transfer.id) {
                <tr [attr.data-number]="transfer.number" [attr.data-status]="transfer.status">
                  <th scope="row" class="mono cell-nowrap">{{ transfer.number }}</th>
                  <td data-testid="requested">
                    <span class="cell-nowrap">{{ date(transfer.requestedOn) }}</span>
                    <span class="person text-secondary">{{
                      transfer.requestedBy.name ?? ('inventory.transfers.unknownUser' | translate)
                    }}</span>
                  </td>
                  <td>
                    <span class="route">
                      <span class="mono cell-nowrap"
                        >{{ transfer.origin.code }} <span aria-hidden="true">→</span
                        ><span class="sr-only"> {{ 'inventory.transfers.to' | translate }}</span> {{ transfer.destination.code }}</span
                      >
                      <span class="names text-secondary" aria-hidden="true"
                        >{{ transfer.origin.name }} → {{ transfer.destination.name }}</span
                      >
                      <span class="sr-only"
                        >{{ transfer.origin.name }} {{ 'inventory.transfers.to' | translate }} {{ transfer.destination.name }}</span
                      >
                    </span>
                  </td>
                  <td class="product">
                    <span class="mono">{{ transfer.product.code }}</span> {{ transfer.product.name }}
                  </td>
                  <td class="num cell-nowrap">
                    {{ quantity(transfer.quantity) }} <span class="unit">{{ transfer.product.unit }}</span>
                  </td>
                  <td>
                    <bba-status-tag
                      data-testid="transfer-status"
                      [tone]="tone(transfer.status)"
                      [label]="'inventory.transferStatus.' + transfer.status | translate"
                    />
                    @if (transfer.decidedBy) {
                      <span class="when text-secondary" data-testid="decided">
                        {{
                          'inventory.transfers.decidedByAt'
                            | translate
                              : {
                                  name: transfer.decidedBy.name ?? ('inventory.transfers.unknownUser' | translate),
                                  at: transfer.decidedAt ? instant(transfer.decidedAt) : ''
                                }
                        }}
                      </span>
                    }
                    @if (transfer.status === 'RECHAZADO' && transfer.rejectionReason) {
                      <span class="reason text-secondary" data-testid="rejection-reason">{{ transfer.rejectionReason }}</span>
                    }
                  </td>
                  @if (costs) {
                    <td class="num cell-nowrap">{{ money(transfer.value) }}</td>
                  }
                  @if (canDecide) {
                    <td class="actions">
                      @if (transfer.status === 'PENDIENTE') {
                        <span class="row-actions">
                          <bba-button
                            variant="outlined"
                            size="sm"
                            icon="check"
                            data-testid="approve"
                            [label]="'inventory.transfers.approve' | translate"
                            [disabled]="!!barred(transfer) || (acting() !== null && acting() !== transfer.id)"
                            [loading]="acting() === transfer.id"
                            (clicked)="approve(transfer)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            icon="close"
                            data-testid="reject"
                            [label]="'inventory.transfers.reject' | translate"
                            [disabled]="!!barred(transfer) || acting() !== null"
                            (clicked)="reject(transfer)"
                          />
                        </span>
                        @if (barred(transfer)) {
                          <span class="barred text-secondary" data-testid="barred">{{ 'inventory.transfers.barred' | translate }}</span>
                        }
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
    .search {
      flex: 1 1 16rem;
    }
    .select {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .count {
      margin: 0;
    }
    .route {
      display: flex;
      flex-direction: column;
    }
    .names {
      font-size: var(--font-size-caption);
      min-width: 8rem;
    }
    .product {
      min-width: 9rem;
    }
    .arrow {
      color: var(--text-secondary);
    }
    .unit,
    .person,
    .when,
    .reason,
    .barred {
      font-size: var(--font-size-caption);
    }
    .person,
    .when,
    .reason,
    .barred {
      display: block;
    }
    .reason {
      margin-top: var(--space-1);
      max-width: 16rem;
      overflow-wrap: anywhere;
    }
    // Stacked, so the column stays narrow enough for the row to fit the page at desktop widths; the decision column keeps its width:
    // "Autorizar"/"Rechazar" and the reason beside them were cut at 1280 (INVENTORY-04).
    .actions {
      min-inline-size: 11rem;
    }
    .row-actions {
      display: inline-flex;
      flex-direction: column;
      align-items: stretch;
      gap: var(--space-1);
    }
    .barred {
      margin-top: var(--space-1);
    }
  `
})
export class TransfersPage implements OnInit {
  readonly q = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly costs = this.session.can('stock_cost.read');
  protected readonly canDecide = this.session.can('stock_transfer.approve');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly acting = signal<string | null>(null);
  protected readonly opening = signal(false);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = TRANSFER_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`inventory.transfers.statusFilter.${value}`) as string
  }));
  protected readonly formatCount = formatCount;
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  private generation = 0;

  protected readonly sort = computed(() => ((SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_SORT));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly statusFilter = computed(() =>
    (TRANSFER_STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as TransferStatus) : null
  );
  protected readonly filtered = computed(() => !!(this.q() || this.statusFilter()));

  constructor() {
    effect(() => {
      this.q();
      this.statusFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
  }

  protected tone(status: TransferStatus) {
    return TRANSFER_TONE[status] ?? 'neutral';
  }

  protected barred(transfer: TransferResponse): string | null {
    return transferBarred(transfer, this.me());
  }

  protected branchText(branch: BranchRef): string {
    return `${branch.code} ${branch.name}`;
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

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.navigate({ q: null, estado: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** UC-INV-009: the branches come from the stock answer, then the dialog. */
  protected async create(): Promise<void> {
    if (this.opening()) return;
    this.opening.set(true);
    let branches: BranchRef[];
    try {
      branches = (await firstValueFrom(this.api.getStock({ query: { size: 1 } }))).branches;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return;
    } finally {
      this.opening.set(false);
    }
    const saved = await firstValueFrom(
      this.dialog
        .open<TransferDialog, TransferDialogData, TransferResponse>(TransferDialog, {
          ...dialogSize('md'),
          data: { branches },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('inventory.transfers.done.created', { number: saved.number });
    await this.reload();
  }

  /**
   * UC-INV-010: a confirmation that names what moves, then the request. The refusal is said in a toast with its figures (the
   * confirmation's inline error has no parameters, and "not enough stock" needs them).
   */
  protected async approve(transfer: TransferResponse): Promise<void> {
    if (this.acting()) return;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.transfers.confirm.approve.title',
        message: 'inventory.transfers.confirm.approve.message',
        params: {
          number: transfer.number,
          quantity: formatQuantity(transfer.quantity),
          unit: transfer.product.unit,
          product: `${transfer.product.code} ${transfer.product.name}`,
          origin: this.branchText(transfer.origin),
          destination: this.branchText(transfer.destination)
        },
        confirmLabel: 'inventory.transfers.confirm.approve.confirm',
        icon: 'check'
      })
    );
    if (!confirmed) return;
    this.acting.set(transfer.id);
    try {
      await firstValueFrom(this.api.approveStockTransfer({ path: { id: transfer.id }, header: { 'If-Match': `"${transfer.version}"` } }));
      this.toast.success('inventory.transfers.done.approved', { number: transfer.number });
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'INV_INSUFFICIENT_STOCK') {
        this.toast.error('inventory.transfers.insufficient', {
          product: failure.params['product'] ?? transfer.product.code,
          branch: failure.params['branch'] ?? transfer.origin.code,
          available: formatQuantity(Number(failure.params['available'] ?? 0)),
          requested: formatQuantity(Number(failure.params['requested'] ?? transfer.quantity))
        });
      } else {
        this.toast.error(errorKey(failure.code), failure.params);
      }
    } finally {
      this.acting.set(null);
    }
    await this.reload();
  }

  /** UC-INV-011: a required reason, then the request inside the confirmation. */
  protected async reject(transfer: TransferResponse): Promise<void> {
    if (this.acting()) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.transfers.confirm.reject.title',
        message: 'inventory.transfers.confirm.reject.message',
        params: { number: transfer.number },
        tone: 'warn',
        confirmLabel: 'inventory.transfers.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'inventory.transfers.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(
            this.api.rejectStockTransfer({ path: { id: transfer.id }, header: { 'If-Match': `"${transfer.version}"` } }, { reason })
          )
      })
    );
    if (done) this.toast.success('inventory.transfers.done.rejected', { number: transfer.number });
    await this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const status = this.statusFilter();
    try {
      const answer = await firstValueFrom(
        this.api.listStockTransfers({
          query: {
            ...(this.q() ? { q: this.q()!.slice(0, 50) } : {}),
            ...(status ? { status: [status] } : {}),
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
          total: answer.page.total ?? answer.items.length
        });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
