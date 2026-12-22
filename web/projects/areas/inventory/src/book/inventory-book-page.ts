import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { InventoryBookResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, errorKey, toApiError } from '@bba/core';
import {
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatDate,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { cutDate } from '../inventory-rules';
import { allPages } from '../shared/all-pages';
import { type CsvDownload, DocumentHeaderComponent } from '../shared/document-header';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; book: InventoryBookResponse; hasNext: boolean; total: number; whole: boolean };

const SIZE = 50;
const BOOK_PATH = '/api/v1/inventory-book';

/**
 * "Libro de Inventarios" (UC-INV-007): what each branch held of each product at a cut date, valued at average cost, with the
 * total value. The cut date (today by default, never after it), the branch and the product search are in the URL
 * (`?fecha=2026-11-21&sucursal=<id>&q=agua&pagina=2`). The branch choices come with the book's own answer (the branches that
 * have held stock), so whoever may read the book can filter it. "Imprimir" loads every page first; "Descargar CSV" is the same request as a file.
 */
@Component({
  selector: 'bba-inventory-book-page',
  imports: [
    DocumentHeaderComponent,
    CardComponent,
    InfoTipComponent,
    StatusTagComponent,
    FiltersBarComponent,
    DateInputComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-inventory-document-header
      [title]="'inventory.book.title' | translate"
      [subtitle]="'inventory.book.subtitle' | translate"
      [cut]="cut()"
      [csv]="csv()"
      [printable]="load().state === 'ready'"
      [prepare]="prepare"
    />

    <bba-filters-bar class="no-print" [active]="filtered()" (clear)="clearFilters()">
      <bba-date-input
        class="date"
        data-testid="cut-date"
        [label]="'inventory.book.date' | translate"
        [control]="dateControl"
        [max]="today"
        name="fecha"
      />
      <bba-select
        class="select"
        data-testid="branch-filter"
        [label]="'inventory.common.branch' | translate"
        [control]="branch"
        [options]="branchOptions()"
        [emptyLabel]="'inventory.common.allBranches' | translate"
      />
      <bba-search class="search" [label]="'inventory.book.search' | translate" [value]="q() ?? ''" (valueChange)="search($event)" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.book.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (ready(); as data) {
          @if (data.book.items.length === 0) {
            <bba-empty-state
              data-testid="book-empty"
              icon="inventory"
              [title]="'inventory.book.emptyTitle' | translate"
              [body]="'inventory.book.emptyBody' | translate"
            />
          } @else {
            <p class="text-secondary count no-print" data-testid="book-count">
              {{ (data.total === 1 ? 'inventory.book.countOne' : 'inventory.book.count') | translate: { count: formatCount(data.total) } }}
            </p>
            <dl class="summary no-print" data-testid="value-summary">
              <dt>{{ 'inventory.book.totalValue' | translate }}</dt>
              <dd>{{ money(data.book.totalValue) }}</dd>
            </dl>
            <bba-table
              data-testid="inventory-book"
              [stickyFirstColumn]="true"
              [label]="('inventory.book.title' | translate) + ', ' + cut()"
              [paged]="!data.whole"
              [page]="page()"
              [hasNext]="data.hasNext"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.common.code' | translate }}</th>
                  <th scope="col">{{ 'inventory.common.product' | translate }}</th>
                  <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.quantity' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.averageCost' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.common.value' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of data.book.items; track row.productId + row.branch.id) {
                  <tr [attr.data-code]="row.productCode" [attr.data-branch]="row.branch.code">
                    <td class="mono cell-nowrap">{{ row.productCode }}</td>
                    <th scope="row">{{ row.productName }}</th>
                    <td class="cell-nowrap">
                      <span class="mono">{{ row.branch.code }}</span> {{ row.branch.name }}
                    </td>
                    <td class="num cell-nowrap">
                      {{ quantity(row.quantity) }} <span class="unit">{{ row.unit }}</span>
                    </td>
                    <td class="num cell-nowrap">{{ money(row.averageCost) }}</td>
                    <td class="num cell-nowrap">{{ money(row.value) }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="footer" data-testid="total-value">
                  <th scope="row" colspan="5">{{ 'inventory.book.totalValue' | translate }}</th>
                  <td class="num cell-nowrap">{{ money(data.book.totalValue) }}</td>
                </tr>
              </tfoot>
            </bba-table>
          }
          <!-- UC-INV-007 A3 (UX-30, BR-INV-042): the book against the ledger, shown and never blocking. -->
          @if (data.book.ledger; as ledger) {
            <bba-card [heading]="'inventory.book.ledger.title' | translate" data-testid="book-ledger">
              <p class="verdict">
                @switch (ledger.balanced) {
                  @case (true) {
                    <bba-status-tag data-testid="ledger-status" tone="success" [label]="'inventory.book.ledger.balanced' | translate" />
                  }
                  @case (false) {
                    <bba-status-tag data-testid="ledger-status" tone="warning" [label]="'inventory.book.ledger.differs' | translate" />
                  }
                  @default {
                    <bba-status-tag data-testid="ledger-status" tone="neutral" [label]="'inventory.book.ledger.unconfirmed' | translate" />
                  }
                }
                <bba-info-tip text="inventory.book.ledger.tip" [topic]="'inventory.book.ledger.title' | translate" />
              </p>
              @if (ledger.excluded.products > 0) {
                <p class="text-secondary" data-testid="ledger-excluded">
                  {{
                    (ledger.excluded.products === 1 ? 'inventory.book.ledger.excludedOne' : 'inventory.book.ledger.excluded')
                      | translate: { count: formatCount(ledger.excluded.products), value: money(ledger.excluded.value) }
                  }}
                </p>
              }
              @if (ledger.accounts.length > 0) {
                <bba-table data-testid="ledger-accounts" [label]="'inventory.book.ledger.title' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'inventory.book.ledger.account' | translate }}</th>
                      <th scope="col" class="num">{{ 'inventory.book.ledger.book' | translate }}</th>
                      <th scope="col" class="num">{{ 'inventory.book.ledger.ledger' | translate }}</th>
                      <th scope="col" class="num">{{ 'inventory.book.ledger.difference' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of ledger.accounts; track row.account.id) {
                      <tr data-testid="ledger-account" [attr.data-difference]="row.difference">
                        <th scope="row">
                          <span class="mono">{{ row.account.code }}</span> {{ row.account.name }}
                        </th>
                        <td class="num cell-nowrap">{{ money(row.bookValue) }}</td>
                        <td class="num cell-nowrap">{{ money(row.ledgerBalance) }}</td>
                        <td class="num cell-nowrap" [class.differs]="row.difference !== 0">{{ money(row.difference) }}</td>
                      </tr>
                    }
                  </tbody>
                  <tfoot>
                    <tr class="footer" data-testid="ledger-total">
                      <th scope="row">{{ 'inventory.book.ledger.total' | translate }}</th>
                      <td class="num cell-nowrap">{{ money(ledger.total.bookValue) }}</td>
                      <td class="num cell-nowrap">{{ money(ledger.total.ledgerBalance) }}</td>
                      <td class="num cell-nowrap" [class.differs]="ledger.total.difference !== 0">{{ money(ledger.total.difference) }}</td>
                    </tr>
                  </tfoot>
                </bba-table>
              }
            </bba-card>
          } @else if (hasFilter()) {
            <p class="text-secondary no-print" data-testid="ledger-needs-whole">{{ 'inventory.book.ledger.needsWhole' | translate }}</p>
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
    .date {
      flex: 0 0 11rem;
    }
    .select {
      flex: 0 0 16rem;
    }
    .search {
      flex: 1 1 14rem;
    }
    .date,
    .select {
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .count {
      margin: 0;
    }
    // The total above the table too: with many columns the footer is scrolled out of sight on screen (paper shows the footer).
    .summary {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: var(--space-2);
      margin: 0;
    }
    .summary dt {
      color: var(--text-secondary);
    }
    .summary dd {
      margin: 0;
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .verdict {
      display: flex;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .differs {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .unit {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .footer th,
    .footer td {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      background: var(--bg-sunken);
      border-top: 2px solid var(--text-primary);
    }
    .footer th {
      text-align: right;
    }
  `
})
export class InventoryBookPage implements OnInit {
  readonly fecha = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly today = todayInGuatemala();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly branchOptions = signal<SelectOption[]>([]);
  private readonly branchNames = signal<Record<string, string>>({});
  protected readonly dateControl = new FormControl('', { nonNullable: true });
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly formatCount = formatCount;
  protected readonly prepare = (): Promise<boolean> => this.loadAll();
  private generation = 0;

  protected readonly date = computed(() => cutDate(this.fecha(), this.today));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  private readonly branchFilter = computed(() => (/^[0-9a-f-]{36}$/i.test(this.sucursal() ?? '') ? this.sucursal()! : null));
  protected readonly hasFilter = computed(() => !!(this.q() || this.branchFilter()));
  protected readonly filtered = computed(() => !!(this.q() || this.branchFilter() || this.date() !== this.today));
  private readonly query = computed(() => ({
    date: this.date(),
    ...(this.branchFilter() ? { branchId: this.branchFilter()! } : {}),
    ...(this.q() ? { q: this.q()!.slice(0, 50) } : {})
  }));
  protected readonly csv = computed<CsvDownload>(() => ({
    path: BOOK_PATH,
    query: this.query(),
    fileName: `libro-de-inventarios-${this.date()}.csv`
  }));
  /** The printed heading: the cut date, the branch and the search in words. */
  protected readonly cut = computed(() => {
    const branch = this.branchFilter() ? this.branchNames()[this.branchFilter()!] : null;
    return [
      this.translate.instant('inventory.book.cutAt', { date: formatDate(this.date()) }) as string,
      branch ?? (this.translate.instant('inventory.common.allBranches') as string),
      ...(this.q() ? [this.translate.instant('inventory.stock.printSearch', { q: this.q() }) as string] : [])
    ].join(' · ');
  });

  constructor() {
    effect(() => this.dateControl.setValue(this.date(), { emitEvent: false }));
    effect(() => {
      this.query();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    // A date reaches the URL only when it is complete, real and not after today.
    this.dateControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (cutDate(value, this.today) === value) this.navigate({ fecha: value === this.today ? null : value, pagina: null });
    });
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected search(text: string): void {
    this.navigate({ q: text === '' ? null : text.slice(0, 50), pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.branch.setValue(null, { emitEvent: false });
    this.navigate({ fecha: null, sucursal: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private fetch(page: number, size: number): Promise<InventoryBookResponse> {
    return firstValueFrom(this.api.getInventoryBook({ query: { ...this.query(), page, size } }));
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const book = await this.fetch(this.page(), SIZE);
      if (generation === this.generation) this.setBranches(book);
      if (generation === this.generation)
        this.load.set({ state: 'ready', book, hasNext: book.page.hasNext, total: book.page.total ?? book.items.length, whole: false });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The branch filter's choices come with the book (UC-INV-007): whoever may read it can filter it. */
  private setBranches(book: InventoryBookResponse): void {
    this.branchOptions.set(book.branches.map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` })));
    this.branchNames.set(Object.fromEntries(book.branches.map((branch) => [branch.id, `${branch.code} ${branch.name}`])));
  }

  /** Before printing: every row of the cut on screen, or a refusal when there are too many to print from here. */
  private async loadAll(): Promise<boolean> {
    const current = this.ready();
    if (!current) return false;
    if (current.whole || (this.page() === 1 && !current.hasNext)) return true;
    const generation = ++this.generation;
    try {
      const book = await allPages((page, size) => this.fetch(page, size));
      if (generation !== this.generation) return false;
      if (!book) {
        this.toast.error('inventory.common.tooLargeToPrint');
        return false;
      }
      this.load.set({ state: 'ready', book, hasNext: false, total: book.page.total ?? book.items.length, whole: true });
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    }
  }
}
