import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SupplierCreditNoteResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  ButtonToggleGroupComponent,
  DateInputComponent,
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
import { debounceTime, firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';
import {
  CREDIT_NOTE_SORTS,
  CREDIT_NOTE_STATUSES,
  CREDIT_NOTE_TONE,
  type CreditNoteStatus,
  DEFAULT_CREDIT_NOTE_SORT,
  creditNoteListQuery
} from './credit-note-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierCreditNoteResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Notas de crédito" (UC-PAY-051): the credit notes suppliers give on posted invoices, newest date first. Status chips, a search of
 * the NCC number, the invoice's or the DTE's, the dates and an invoice (`?factura=`), sortable by date, number and total, all in the
 * URL (`?estado=&factura=&desde=&hasta=&q=&orden=&pagina=`). A row opens the note; a note is recorded from a posted invoice's page.
 */
@Component({
  selector: 'bba-credit-notes-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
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
    <bba-page-header [title]="'purchasing.creditNotes.title' | translate" [subtitle]="'purchasing.creditNotes.subtitle' | translate" />

    <bba-button-toggle-group
      data-testid="credit-note-status-chips"
      [label]="'purchasing.creditNotes.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="credit-note-search"
          [label]="'purchasing.creditNotes.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.creditNotes.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.creditNotes.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.creditNotes.loading' | translate" />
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
              icon="receipt_long"
              [title]="'purchasing.creditNotes.emptyTitle' | translate"
              [body]="'purchasing.creditNotes.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="credit-notes"
            [label]="'purchasing.creditNotes.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="noteDate" [label]="'purchasing.creditNote.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.creditNote.number' | translate"></th>
                <th scope="col">{{ 'purchasing.creditNote.supplier' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.creditNote.invoice' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.creditNote.total' | translate"></th>
                <th scope="col">{{ 'purchasing.creditNote.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (note of $any(load()).items; track note.id) {
                <tr [attr.data-id]="note.id" [attr.data-number]="note.number">
                  <td class="cell-nowrap hide-xs">{{ date(note.noteDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="credit-note-link"
                      [routerLink]="['/compras/notas-de-credito', note.id]"
                      [state]="origin.from()"
                      >{{ note.number }}</a
                    >
                  </th>
                  <td>{{ note.supplier.legalName }}</td>
                  <td class="mono hide-xs">{{ note.invoice.number }}</td>
                  <td class="num cell-nowrap" data-testid="credit-note-total">{{ money(note.total) }}</td>
                  <td>
                    <bba-status-tag data-testid="credit-note-status" [tone]="tone(note.status)" [label]="statusLabel(note.status)" />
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
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
  `
})
export class CreditNotesPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly factura = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = CREDIT_NOTE_STATUSES.map((value) => ({
    value,
    label: this.label(`creditNoteStatus.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    factura: this.factura(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  /** No `estado` in the URL means every status. */
  protected readonly statusFilter = computed<CreditNoteStatus[]>(() => {
    const estado = this.estado();
    if (estado === undefined) return [];
    return statusesOf(CREDIT_NOTE_STATUSES, estado);
  });
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (CREDIT_NOTE_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_CREDIT_NOTE_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      !!(idFilterOf(this.factura()) || dateFilterOf(this.desde()) || dateFilterOf(this.hasta()) || this.qFilter())
  );

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
  }

  protected tone(status: CreditNoteStatus) {
    return CREDIT_NOTE_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`creditNoteStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** No chip on means every status. */
  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = CREDIT_NOTE_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: searchOf(text) });
  }

  private filterBy(params: Record<string, string | null>): void {
    const statuses = this.statusFilter();
    const estado = statuses.length > 0 ? statuses.join(',') : null;
    this.navigate({ ...params, estado, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_CREDIT_NOTE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, factura: null, desde: null, hasta: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = creditNoteListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listSupplierCreditNotes({ query }));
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
