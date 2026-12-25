import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import type { CustomerResponse, Params, SaleResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ErrorStateComponent,
  ReasonComponent,
  SearchComponent,
  SpinnerComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom, startWith, switchMap } from 'rxjs';
import {
  type NoteBlock,
  NOTE_WINDOW_DAYS,
  type SaleNoteType,
  addDays,
  cashNoteOffered,
  creditNoteOffered,
  debitNoteOffered,
  noteBlockOf,
  windowClosed
} from '../sale-note-rules';

/** `q` of `GET /sales` takes at most 50 characters (UC-SAL-001 E2). */
const SEARCH_LENGTH = 50;
const MATCHES = 50;
const PAGE_SIZE = 200;

/** What `GET /sales` is filtered by. */
type SaleFilters = NonNullable<NonNullable<Params<'listSales'>>['query']>;

/** An invoice of the list: why it takes no note, or that its 60 days have passed. */
interface Row {
  readonly sale: SaleResponse;
  readonly block: NoteBlock | null;
  readonly late: boolean;
}

type Found =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; rows: readonly Row[]; searched: boolean; more: boolean };

/**
 * The invoice a note is requested on (UC-SAL-036, UC-SAL-037, V344 N-107): one search field (number, FEL series and number,
 * authorisation, NIT or name) and the customer, optional. With a search text every invoice that matches is listed, newest first, the
 * ones that take no note with their reason; with a customer alone, the invoices that take one (credit ones with something left to
 * credit, paid or not, and cash ones of the note's window). "Elegir" puts the invoice in [saleId].
 */
@Component({
  selector: 'bba-note-sale-finder',
  imports: [SearchComponent, ComboboxComponent, ButtonComponent, ReasonComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (chosen()) {
      <bba-button
        variant="text"
        icon="swap_horiz"
        data-testid="change-sale"
        [label]="'sales.noteFinder.change' | translate"
        (clicked)="saleId().setValue(null)"
      />
    } @else {
      <div class="form-row">
        <bba-search class="search" data-testid="note-search" [label]="'sales.noteFinder.search' | translate" [(value)]="text" />
        @if (canCustomers()) {
          <bba-combobox
            class="customer"
            [attr.data-testid]="type() === 'NCV' ? 'note-customer' : 'debit-customer'"
            [label]="'sales.noteForm.customer' | translate"
            [control]="customerId"
            [options]="customerOptions()"
          />
        }
      </div>
      @switch (found().state) {
        @case ('loading') {
          <bba-spinner [label]="'sales.noteFinder.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [compact]="true" [error]="$any(found()).error" (retry)="find()" />
        }
        @case ('ready') {
          @if (rows().length === 0) {
            <p class="text-secondary empty" data-testid="no-sales">{{ emptyText() | translate }}</p>
          } @else {
            <div class="table-wrap">
              <table class="data-table" [attr.data-testid]="type() === 'NCV' ? 'note-sale' : 'debit-sale'">
                <caption class="sr-only">
                  {{
                    'sales.noteFinder.results' | translate
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col">{{ 'sales.noteForm.sale' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'sales.sale.total' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'sales.sale.balance' | translate }}</th>
                    <th scope="col">
                      <span class="sr-only">{{ 'sales.noteFinder.pick' | translate }}</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rows(); track row.sale.id) {
                    <tr [attr.data-number]="row.sale.number">
                      <th scope="row" class="sale">
                        <span class="mono number">{{ row.sale.number }}</span>
                        <span class="caption text-secondary">{{ date(row.sale.saleDate) }} · {{ row.sale.receiver.name }}</span>
                        @if (row.sale.fel.series) {
                          <span class="caption text-secondary mono">{{ row.sale.fel.series }}-{{ row.sale.fel.number }}</span>
                        }
                        @if (row.block) {
                          <bba-reason data-testid="sale-block" [text]="'sales.noteFinder.block.' + row.block" />
                        } @else if (row.late) {
                          <bba-reason data-testid="sale-late" tone="warning" text="sales.noteFinder.late" />
                        }
                      </th>
                      <td class="num cell-nowrap hide-xs">{{ money(row.sale.total) }}</td>
                      <td class="num cell-nowrap hide-xs">
                        {{ row.sale.condition === 'CONTADO' ? ('sales.noteFinder.cash' | translate) : money(row.sale.balance) }}
                      </td>
                      <td class="action">
                        @if (!row.block) {
                          <bba-button
                            size="sm"
                            data-testid="pick-sale"
                            [label]="'sales.noteFinder.pick' | translate"
                            [ariaLabel]="'sales.noteFinder.pickOf' | translate: { number: row.sale.number }"
                            (clicked)="saleId().setValue(row.sale.id)"
                          />
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (hasMore()) {
              <p class="text-secondary empty" data-testid="more-sales">{{ 'sales.noteFinder.more' | translate }}</p>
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
      gap: var(--space-3);
      align-items: stretch;
    }
    :host > bba-button {
      align-self: flex-start;
    }
    .form-row {
      flex-wrap: wrap;
    }
    .search,
    .customer {
      flex: 1 1 20rem;
    }
    // A phone stacks the row in a column, where a flex basis would become a height.
    .form-row > * {
      @include bp.down(xs) {
        flex: 0 0 auto;
      }
    }
    .empty {
      margin: 0;
    }
    .sale {
      font-weight: var(--font-weight-regular);
    }
    .number {
      font-weight: var(--font-weight-semibold);
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    td {
      vertical-align: middle;
    }
    .action {
      text-align: right;
    }
    .hide-xs {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class SaleFinder {
  /** The note being requested: a credit note or a debit note. */
  readonly type = input.required<SaleNoteType>();
  /** The chosen invoice's id; the form reads it. */
  readonly saleId = input.required<FormControl<string | null>>();
  readonly customers = input<readonly CustomerResponse[]>([]);
  readonly canCustomers = input(false);

  private readonly api = inject(SalApi);
  private readonly today = todayInGuatemala();
  private generation = 0;

  protected readonly text = signal('');
  protected readonly customerId = new FormControl<string | null>(null);
  private readonly customer = toSignal(this.customerId.valueChanges, { initialValue: null });
  protected readonly chosen = toSignal(
    toObservable(this.saleId).pipe(switchMap((control) => control.valueChanges.pipe(startWith(control.value)))),
    { initialValue: null }
  );
  protected readonly found = signal<Found>({ state: 'idle' });
  protected readonly rows = computed(() => {
    const found = this.found();
    return found.state === 'ready' ? found.rows : [];
  });
  protected readonly hasMore = computed(() => {
    const found = this.found();
    return found.state === 'ready' && found.more;
  });
  protected readonly emptyText = computed(() => {
    const found = this.found();
    if (found.state === 'ready' && found.searched) return 'sales.noteFinder.noMatch';
    return this.type() === 'NCV' ? 'sales.noteForm.noSales' : 'sales.noteForm.noDebitSales';
  });
  /** The consumer final takes no note (V344:R-74), so it is not offered; its invoices are found by the search, with the reason. */
  protected readonly customerOptions = computed<ComboOption[]>(() =>
    this.customers()
      .filter((customer) => !customer.finalConsumer)
      .map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName }))
  );

  protected readonly money = formatMoney;
  protected readonly date = formatDate;

  constructor() {
    effect(() => {
      this.text();
      this.customer();
      untracked(() => void this.find());
    });
  }

  protected async find(): Promise<void> {
    const generation = ++this.generation;
    const q = this.text().trim().slice(0, SEARCH_LENGTH);
    const customerId = this.customer();
    if (!q && !customerId) {
      this.found.set({ state: 'idle' });
      return;
    }
    this.found.set({ state: 'loading' });
    try {
      let sales: SaleResponse[];
      let more = false;
      if (q) {
        const answer = await firstValueFrom(
          this.api.listSales({ query: { q, ...(customerId ? { customerId } : {}), sort: '-saleDate', page: 1, size: MATCHES } })
        );
        sales = [...answer.items];
        more = answer.page.hasNext;
      } else {
        sales = await this.ofCustomer(customerId!);
      }
      if (generation !== this.generation) return;
      this.found.set({ state: 'ready', rows: sales.map((sale) => this.row(sale)), searched: !!q, more });
    } catch (error) {
      if (generation === this.generation) this.found.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * The customer's invoices that take the note (UC-SAL-036 A1 to A3, UC-SAL-037 E3), newest first: for a credit note, the credit ones
   * a further note can still take from (BR-SAL-050, paid ones included) and the cash ones of the note's window.
   */
  private async ofCustomer(customerId: string): Promise<SaleResponse[]> {
    const certified = { customerId, status: ['EMITIDA'], felStatus: ['CERTIFICADO'], sort: '-saleDate' } satisfies SaleFilters;
    if (this.type() === 'NDV') return (await this.every(certified)).filter((sale) => debitNoteOffered(sale, true));
    const [credit, cash] = await Promise.all([
      this.every({ ...certified, condition: 'CREDITO', creditable: true }),
      this.every({ ...certified, condition: 'CONTADO', from: addDays(this.today, -NOTE_WINDOW_DAYS) })
    ]);
    return [...credit, ...cash]
      .filter((sale) => creditNoteOffered(sale, true) || cashNoteOffered(sale, true))
      .sort((a, b) => b.saleDate.localeCompare(a.saleDate) || b.number.localeCompare(a.number));
  }

  /** Every page of the sales [filters] name. */
  private async every(filters: SaleFilters): Promise<SaleResponse[]> {
    const items: SaleResponse[] = [];
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(this.api.listSales({ query: { ...filters, page, size: PAGE_SIZE } }));
      items.push(...answer.items);
      if (!answer.page.hasNext) return items;
    }
  }

  private row(sale: SaleResponse): Row {
    return { sale, block: noteBlockOf(sale, this.type()), late: windowClosed(sale.saleDate, this.today) };
  }
}
