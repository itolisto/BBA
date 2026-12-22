import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { CustomerNoteResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  CUSTOMER_NOTE_KINDS,
  CUSTOMER_NOTE_STATUSES,
  CUSTOMER_NOTE_TONE,
  DEFAULT_CUSTOMER_NOTE_SORT,
  customerNoteKindFilterOf,
  customerNoteListQuery,
  customerNoteSortOf,
  customerNoteStatusFilterOf
} from '../customer-note-rules';
import { noteSearchOf } from '../sale-note-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CustomerNoteResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Notas de cargo y abono" (UC-SAL-027, slice 15c): the customers' debit notes (cargos: they raise what the customer owes) and credit
 * notes (abonos: they lower it, applied to open documents), the note's date newest first, filtered by status (`?estado=PENDIENTE` is
 * the tray "Por aprobar", the control centre's and "Por atender"'s link), kind, customer, dates and a part of the number, sortable
 * by date, number and amount, all in the URL (`?estado=&tipo=&cliente=&desde=&hasta=&q=&orden=&pagina=`). The page asks `receipt.read`
 * (the receivables' reading permission); "Nueva nota" is for who holds `customer_note.create`. The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-customer-notes-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    ComboboxComponent,
    SelectComponent,
    DateInputComponent,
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
    <bba-page-header [title]="'sales.customerNotes.title' | translate" [subtitle]="'sales.customerNotes.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-note"
            [label]="'sales.customerNotes.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    @if (canSaleNotes) {
      <p class="cross text-secondary" data-testid="other-notes">
        {{ 'sales.customerNotes.otherPrompt' | translate }}
        <a class="link" data-testid="other-notes-link" routerLink="/ventas/notas-de-credito-y-debito" [state]="origin.from()">{{
          'sales.customerNotes.otherLink' | translate
        }}</a>
        <bba-info-tip text="sales.customerNotes.tip.other" [topic]="'sales.customerNotes.otherLink' | translate" />
      </p>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="note-search"
          [label]="'sales.customerNotes.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'sales.customerNotes.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'sales.customerNotes.anyStatus' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="kind-filter"
        [label]="'sales.customerNotes.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'sales.customerNotes.anyKind' | translate"
      />
      @if (canCustomers) {
        <bba-combobox
          class="wide"
          data-testid="customer-filter"
          [label]="'sales.customerNotes.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
        />
      }
      <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.customerNotes.loading' | translate" />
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
              icon="request_quote"
              [title]="'sales.customerNotes.emptyTitle' | translate"
              [body]="'sales.customerNotes.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="customer-notes"
            [label]="'sales.customerNotes.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [stickyFirstColumn]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'sales.customerNote.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="noteDate" [label]="'sales.customerNote.date' | translate"></th>
                <th scope="col" class="hide-sm">
                  {{ 'sales.customerNote.kind' | translate
                  }}<bba-info-tip text="sales.customerNotes.tip.kind" [topic]="'sales.customerNote.kind' | translate" />
                </th>
                <th scope="col">{{ 'sales.customerNote.customer' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'sales.customerNote.amount' | translate"></th>
                <th scope="col">{{ 'sales.customerNote.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.customerNote.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (note of $any(load()).items; track note.id) {
                <tr [attr.data-id]="note.id" [attr.data-number]="note.number" [attr.data-status]="note.status">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="note-link"
                      [routerLink]="['/ventas/notas-de-cargo-y-abono', note.id]"
                      [state]="origin.from()"
                      >{{ note.number }}</a
                    >
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(note.noteDate) }}</td>
                  <td class="hide-sm" data-testid="note-kind">{{ label('customerNoteKind.' + note.kind, note.kind) }}</td>
                  <td data-testid="note-customer">
                    {{ note.customer.legalName }}
                    <span class="caption text-secondary mono">{{ note.customer.code }}</span>
                  </td>
                  <td class="num cell-nowrap" data-testid="note-amount">{{ money(note.amount) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="note-status"
                      [tone]="tone(note.status)"
                      [label]="label('customerNoteStatus.' + note.status, note.status)"
                    />
                    @if (note.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'sales.barred.' + bar.role" />
                    }
                  </td>
                  <td class="cell-nowrap hide-sm">
                    @if (note.entry) {
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', note.entry.id]"
                          [state]="origin.from()"
                          >{{ note.entry.number }}</a
                        >
                      } @else {
                        <span class="mono">{{ note.entry.number }}</span>
                      }
                    } @else {
                      <span class="text-secondary">—</span>
                    }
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
      flex: 1 1 16rem;
    }
    .wide {
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 1 11rem;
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
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .cross {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin: 0;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class CustomerNotesPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('customer_note.create');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canSaleNotes = this.session.can('sale.read');
  protected readonly origin = inject(OriginNav);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: SelectOption[] = CUSTOMER_NOTE_STATUSES.map((value) => ({
    value,
    label: this.label(`customerNoteStatus.${value}`, value)
  }));
  protected readonly kindOptions: SelectOption[] = CUSTOMER_NOTE_KINDS.map((value) => ({
    value,
    label: this.label(`customerNoteKind.${value}`, value)
  }));
  private generation = 0;

  protected readonly statusFilter = computed(() => customerNoteStatusFilterOf(this.estado()));
  protected readonly kindFilter = computed(() => customerNoteKindFilterOf(this.tipo()));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => noteSearchOf(this.q()));
  protected readonly sort = computed(() => customerNoteSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () => !!(this.statusFilter() || this.kindFilter() || this.customerFilter() || this.fromFilter() || this.toFilter() || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.statusFilter();
      this.kindFilter();
      this.customerFilter();
      this.fromFilter();
      this.toFilter();
      this.qFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.customer.setValue(this.customerFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
  }

  protected tone(status: CustomerNoteResponse['status']) {
    return CUSTOMER_NOTE_TONE[status] ?? 'neutral';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected search(text: string): void {
    this.navigate({ q: noteSearchOf(text), pagina: null });
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_CUSTOMER_NOTE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.customer, this.status, this.kind]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, tipo: null, cliente: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected create(): void {
    void this.origin.open('/ventas/notas-de-cargo-y-abono/nueva');
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer, stopped ones too (their notes stay listed); a failure leaves the filter empty. */
  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
    } catch {
      this.customerChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = customerNoteListQuery(
        {
          estado: this.estado(),
          tipo: this.tipo(),
          cliente: this.cliente(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listCustomerNotes({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
