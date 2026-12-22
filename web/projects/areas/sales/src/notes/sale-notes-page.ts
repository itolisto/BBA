import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SaleNoteResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { DimApi } from '@bba/api/dim';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ReasonComponent,
  BannerComponent,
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
  ToastService,
  formatDate,
  formatMoney
} from '@bba/ui';
import { canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_SALE_NOTE_SORT,
  SALE_NOTE_STATUSES,
  SALE_NOTE_TONE,
  SALE_NOTE_TYPES,
  noteSearchOf,
  saleNoteListQuery,
  saleNoteSortOf,
  saleNoteStatusFilterOf,
  saleNoteTypeFilterOf
} from '../sale-note-rules';
import { FEL_TONE, dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SaleNoteResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Notas de crédito y débito" (UC-SAL-034, slice 15d): the company's fiscal notes on sales, the note's date newest first, filtered by
 * type, status (`?estado=PENDIENTE` is the tray "Por autorizar", the control centre's and "Por atender"'s link), sale (`?venta=`),
 * customer, branch, dates and a part of the number, sortable by date, number and total, all in the URL
 * (`?tipo=&estado=&venta=&cliente=&sucursal=&desde=&hasta=&q=&orden=&pagina=`). No total: pages say only whether there is a next one.
 * A row opens the note (UC-SAL-035); "Nueva nota de crédito" for who holds `sale_note.create` (UC-SAL-036). Only credit notes exist
 * yet: the debit note's request is refused by the API until a later stage (UC-SAL-037). The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-sale-notes-page',
  host: { class: 'navy-workspace' },
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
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
    <bba-page-header [title]="'sales.saleNotes.title' | translate" [subtitle]="'sales.saleNotes.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button variant="filled" icon="add" data-testid="new-note" [label]="'sales.saleNotes.new' | translate" (clicked)="create()" />
          <bba-button
            variant="outlined"
            icon="receipt"
            data-testid="new-debit-note"
            [label]="'sales.saleNotes.newDebit' | translate"
            (clicked)="createDebit()"
          />
        }
      </div>
    </bba-page-header>

    @if (canCustomerNotes) {
      <p class="cross text-secondary" data-testid="other-notes">
        {{ 'sales.saleNotes.otherPrompt' | translate }}
        <a class="link" data-testid="other-notes-link" routerLink="/ventas/notas-de-cargo-y-abono" [state]="origin.from()">{{
          'sales.saleNotes.otherLink' | translate
        }}</a>
        <bba-info-tip text="sales.saleNotes.tip.other" [topic]="'sales.saleNotes.otherLink' | translate" />
      </p>
    }

    @if (saleFilter()) {
      <bba-banner tone="info" data-testid="sale-filter-note">
        {{ 'sales.saleNotes.ofSale' | translate }}
        <bba-button
          action
          variant="text"
          data-testid="clear-sale"
          [label]="'sales.saleNotes.allSales' | translate"
          (clicked)="clearSale()"
        />
      </bba-banner>
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="note-search"
          [label]="'sales.saleNotes.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'sales.saleNotes.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'sales.saleNotes.anyStatus' | translate"
      />
      <bba-select
        class="narrow"
        data-testid="type-filter"
        [label]="'sales.saleNotes.type' | translate"
        [control]="type"
        [options]="typeOptions"
        [emptyLabel]="'sales.saleNotes.anyType' | translate"
      />
      @if (canCustomers) {
        <bba-combobox
          class="wide"
          data-testid="customer-filter"
          [label]="'sales.saleNotes.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
        />
      }
      @if (canDimensions) {
        <bba-select
          class="wide"
          data-testid="branch-filter"
          [label]="'sales.saleNotes.branch' | translate"
          [control]="branch"
          [options]="branchChoices()"
          [emptyLabel]="'sales.saleNotes.anyBranch' | translate"
        />
      }
      <bba-date-input class="date" [label]="'sales.list.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.list.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.saleNotes.loading' | translate" />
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
              icon="swap_horiz"
              [title]="'sales.saleNotes.emptyTitle' | translate"
              [body]="'sales.saleNotes.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="sale-notes"
            [label]="'sales.saleNotes.title' | translate"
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
                <th bba-sort-header="number" [label]="'sales.saleNote.number' | translate"></th>
                <th class="hide-xs" bba-sort-header="noteDate" [label]="'sales.saleNote.date' | translate"></th>
                <th scope="col" class="hide-sm">
                  {{ 'sales.saleNote.type' | translate
                  }}<bba-info-tip text="sales.saleNotes.tip.type" [topic]="'sales.saleNote.type' | translate" />
                </th>
                <th scope="col">{{ 'sales.saleNote.sale' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.saleNote.reasonKind' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'sales.saleNote.total' | translate"></th>
                <th scope="col">{{ 'sales.saleNote.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.saleNote.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (note of $any(load()).items; track note.id) {
                <tr [attr.data-id]="note.id" [attr.data-number]="note.number" [attr.data-status]="note.status">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="note-link"
                      [routerLink]="['/ventas/notas-de-credito-y-debito', note.id]"
                      [state]="origin.from()"
                      >{{ note.number }}</a
                    >
                    <span class="caption text-secondary date-inline">{{ date(note.noteDate) }}</span>
                  </th>
                  <td class="cell-nowrap hide-xs">{{ date(note.noteDate) }}</td>
                  <td class="hide-sm" data-testid="note-type">{{ label('saleNoteType.' + note.type, note.type) }}</td>
                  <td data-testid="note-sale">
                    <a class="mono link" [routerLink]="['/ventas', note.saleId]" [state]="origin.from()">{{ note.saleNumber }}</a>
                    <span class="caption text-secondary">{{ note.receiverName }}</span>
                  </td>
                  <td class="hide-sm">{{ label('noteReason.' + note.reasonKind, note.reasonKind) }}</td>
                  <td class="num cell-nowrap" data-testid="note-total">{{ money(note.total) }}</td>
                  <td>
                    <bba-status-tag data-testid="note-status" [tone]="tone(note.status)" [label]="statusLabel(note.status)" />
                    @if (note.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'sales.barred.' + bar.role" />
                    }
                    @if (note.status === 'AUTORIZADA' && note.fel.status && note.fel.status !== 'CERTIFICADO') {
                      <bba-status-tag
                        data-testid="note-fel"
                        [tone]="felTone(note.fel.status)"
                        [label]="label('felStatus.' + note.fel.status, note.fel.status)"
                      />
                    }
                  </td>
                  <td class="cell-nowrap hide-sm">
                    @if (note.entryId && note.entryNumber) {
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', note.entryId]"
                          [state]="origin.from()"
                          >{{ note.entryNumber }}</a
                        >
                      } @else {
                        <span class="mono">{{ note.entryNumber }}</span>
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
    .date-inline {
      display: none;
      font-weight: var(--font-weight-regular);
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class SaleNotesPage implements OnInit {
  readonly tipo = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly venta = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly dimensions = inject(DimApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('sale_note.create');
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly canDimensions = canLookUpDimensions((code) => this.session.can(code));
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly canCustomerNotes = this.session.can('receipt.read');
  protected readonly origin = inject(OriginNav);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly branchChoices = signal<SelectOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly type = new FormControl<string | null>(null);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: SelectOption[] = SALE_NOTE_STATUSES.map((value) => ({
    value,
    label: this.label(`saleNoteStatus.${value}`, value)
  }));
  protected readonly typeOptions: SelectOption[] = SALE_NOTE_TYPES.map((value) => ({
    value,
    label: this.label(`saleNoteType.${value}`, value)
  }));
  private generation = 0;

  protected readonly typeFilter = computed(() => saleNoteTypeFilterOf(this.tipo()));
  protected readonly statusFilter = computed(() => saleNoteStatusFilterOf(this.estado()));
  protected readonly saleFilter = computed(() => idFilterOf(this.venta()));
  protected readonly customerFilter = computed(() => idFilterOf(this.cliente()));
  protected readonly branchFilter = computed(() => idFilterOf(this.sucursal()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly qFilter = computed(() => noteSearchOf(this.q()));
  protected readonly sort = computed(() => saleNoteSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      !!(
        this.typeFilter() ||
        this.statusFilter() ||
        this.saleFilter() ||
        this.customerFilter() ||
        this.branchFilter() ||
        this.fromFilter() ||
        this.toFilter() ||
        this.qFilter()
      )
  );

  constructor() {
    effect(() => {
      this.typeFilter();
      this.statusFilter();
      this.saleFilter();
      this.customerFilter();
      this.branchFilter();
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
    this.type.setValue(this.typeFilter(), { emitEvent: false });
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.type.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canCustomers) void this.loadCustomerChoices();
    if (this.canDimensions) void this.loadBranchChoices();
  }

  protected tone(status: SaleNoteResponse['status']) {
    return SALE_NOTE_TONE[status] ?? 'neutral';
  }

  protected felTone(status: keyof typeof FEL_TONE) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`saleNoteStatus.${status}`, status);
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
    this.navigate({ orden: sort === DEFAULT_SALE_NOTE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearSale(): void {
    this.navigate({ venta: null, pagina: null });
  }

  protected clearFilters(): void {
    for (const control of [this.customer, this.status, this.type, this.branch]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({
      tipo: null,
      estado: null,
      venta: null,
      cliente: null,
      sucursal: null,
      desde: null,
      hasta: null,
      q: null,
      pagina: null
    });
  }

  protected createDebit(): void {
    void this.origin.open('/ventas/notas-de-credito-y-debito/nueva-debito');
  }

  protected create(): void {
    void this.origin.open('/ventas/notas-de-credito-y-debito/nueva');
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

  /** The active branches (for `dimension.read`); a failure leaves the filter empty. */
  private async loadBranchChoices(): Promise<void> {
    try {
      const options = await loadDimensionOptions(this.dimensions);
      this.branchChoices.set(
        options.branches.map((branch) => ({ value: branch.value, label: `${branch.code ?? ''} ${branch.label}`.trim() }))
      );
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
      const query = saleNoteListQuery(
        {
          tipo: this.tipo(),
          estado: this.estado(),
          venta: this.venta(),
          cliente: this.cliente(),
          sucursal: this.sucursal(),
          desde: this.desde(),
          hasta: this.hasta(),
          q: this.q(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listSaleNotes({ query }));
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
