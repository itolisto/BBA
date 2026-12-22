import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { SupplierRegularisationResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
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
  TableComponent,
  ToastService,
  type ToggleOption,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';
import { RegularisationDialog } from './regularisation-dialog';
import {
  DEFAULT_REGULARISATION_SORT,
  REGULARISATION_KINDS,
  REGULARISATION_SORTS,
  REGULARISATION_STATUSES,
  REGULARISATION_TONE,
  type RegularisationStatus,
  regularisationKindOf,
  regularisationListQuery
} from './regularisation-rules';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: SupplierRegularisationResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Regularizaciones" (UC-PAY-057): the notes that put right a balance no invoice carries, newest date first. Status chips (a user who
 * approves lands on "Pendiente de aprobación"), a search of the REG number or the reason, the kind, the supplier and the dates,
 * sortable by date, number and amount, all in the URL (`?estado=&tipo=&proveedor=&desde=&hasta=&q=&orden=&pagina=`; `estado=todos`
 * for every status on purpose). A row opens the note; "Nueva regularización" for who holds `supplier_regularisation.request`.
 */
@Component({
  selector: 'bba-regularisations-page',
  imports: [
    ReasonComponent,
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    ComboboxComponent,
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
    <bba-page-header
      [title]="'purchasing.regularisations.title' | translate"
      [subtitle]="'purchasing.regularisations.subtitle' | translate"
    >
      <div actions>
        @if (canRequest) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-regularisation"
            [label]="'purchasing.regularisations.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="regularisation-status-chips"
      [label]="'purchasing.regularisations.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="regularisation-search"
          [label]="'purchasing.regularisations.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-select
        class="kind"
        data-testid="regularisation-kind-filter"
        [label]="'purchasing.regularisation.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'purchasing.regularisations.anyKind' | translate"
      />
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="regularisation-supplier-filter"
          [label]="'purchasing.regularisation.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.regularisations.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.regularisations.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.regularisations.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (onlyDefaultChip()) {
            <bba-empty-state data-testid="empty-pending" icon="task_alt" [title]="'purchasing.regularisations.nonePending' | translate">
              <bba-button variant="text" data-testid="show-all" [label]="'purchasing.showAll' | translate" (clicked)="showAll()" />
            </bba-empty-state>
          } @else if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="balance"
              [title]="'purchasing.regularisations.emptyTitle' | translate"
              [body]="(canRequest ? 'purchasing.regularisations.emptyBody' : 'purchasing.regularisations.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="regularisations"
            [label]="'purchasing.regularisations.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="noteDate" [label]="'purchasing.regularisation.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.regularisation.number' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'purchasing.regularisation.kind' | translate }}</th>
                <th scope="col">{{ 'purchasing.regularisation.supplier' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'purchasing.regularisation.reason' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'purchasing.regularisation.amount' | translate"></th>
                <th scope="col" class="num hide-xs">{{ 'purchasing.regularisation.open' | translate }}</th>
                <th scope="col">{{ 'purchasing.regularisation.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (note of $any(load()).items; track note.id) {
                <tr [attr.data-id]="note.id" [attr.data-number]="note.number">
                  <td class="cell-nowrap hide-xs">{{ date(note.noteDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="regularisation-link"
                      [routerLink]="['/compras/regularizaciones', note.id]"
                      [state]="origin.from()"
                      >{{ note.number }}</a
                    >
                    <span class="caption text-secondary narrow-only">{{ date(note.noteDate) }} · {{ kindLabel(note.kind) }}</span>
                  </th>
                  <td class="hide-xs" data-testid="regularisation-kind-cell">{{ kindLabel(note.kind) }}</td>
                  <td>{{ note.supplier.legalName }}</td>
                  <td class="wide-col">{{ note.reason }}</td>
                  <td class="num cell-nowrap" data-testid="regularisation-amount">{{ money(note.amount) }}</td>
                  <td class="num cell-nowrap hide-xs" data-testid="regularisation-open">
                    @if (note.status === 'CONTABILIZADA') {
                      {{ money(note.open) }}
                    } @else {
                      <span class="text-secondary">—</span>
                    }
                  </td>
                  <td>
                    <bba-status-tag data-testid="regularisation-status" [tone]="tone(note.status)" [label]="statusLabel(note.status)" />
                    @if (note.barred; as bar) {
                      <bba-reason class="barred" data-testid="barred" [text]="'purchasing.barred.' + bar.role" />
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
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .kind {
      flex: 0 1 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier {
      flex: 1 1 16rem;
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
    .wide-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
    .narrow-only {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class RegularisationsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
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

  protected readonly canRequest = this.session.can('supplier_regularisation.request');
  protected readonly canSuppliers = this.session.can('supplier.read');
  /** UC-PAY-057's reader who approves lands on the notes waiting for it. */
  private readonly approver = this.session.can('supplier_regularisation.approve');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = REGULARISATION_STATUSES.map((value) => ({
    value,
    label: this.label(`regularisationStatus.${value}`, value)
  }));
  protected readonly kindOptions: SelectOption[] = REGULARISATION_KINDS.map((value) => ({
    value,
    label: this.label(`regularisationKind.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    tipo: this.tipo(),
    proveedor: this.proveedor(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  /** No `estado` in the URL: an approver sees the pending notes, anyone else every status; `todos` is every status on purpose. */
  protected readonly statusFilter = computed<RegularisationStatus[]>(() => {
    const estado = this.estado();
    if (estado === undefined) return this.approver ? ['PENDIENTE_APROBACION'] : [];
    return statusesOf(REGULARISATION_STATUSES, estado);
  });
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (REGULARISATION_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_REGULARISATION_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  /** Every filter but the status chip. */
  protected readonly otherFilters = computed(
    () =>
      !!(
        regularisationKindOf(this.tipo()) ||
        idFilterOf(this.proveedor()) ||
        dateFilterOf(this.desde()) ||
        dateFilterOf(this.hasta()) ||
        this.qFilter()
      )
  );
  protected readonly filtered = computed(() => this.statusFilter().length > 0 || this.otherFilters());
  /** Only the approver's default chip is on, so an empty list means nothing waits: not a search that found nothing (PURCHASING-06). */
  protected readonly onlyDefaultChip = computed(() => this.approver && this.estado() === undefined && !this.otherFilters());

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.kind.setValue(regularisationKindOf(this.tipo()), { emitEvent: false });
    this.supplier.setValue(idFilterOf(this.proveedor()), { emitEvent: false });
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ tipo: value }));
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ proveedor: value }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canSuppliers) void this.loadSupplierChoices();
  }

  protected tone(status: RegularisationStatus) {
    return REGULARISATION_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`regularisationStatus.${status}`, status);
  }

  protected kindLabel(kind: string): string {
    return this.label(`regularisationKind.${kind}`, kind);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** No chip on means every status; an approver's "every status" is written down, or the page would land on the pending ones again. */
  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = REGULARISATION_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : this.approver ? 'todos' : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: searchOf(text) });
  }

  /** A filter changed: the statuses on screen stay as they are (written down, so the approver's landing does not come back). */
  private filterBy(params: Record<string, string | null>): void {
    const statuses = this.statusFilter();
    const estado = statuses.length > 0 ? statuses.join(',') : this.approver ? 'todos' : null;
    this.navigate({ ...params, estado, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_REGULARISATION_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** "Ver todos": clears the default chip, every status. */
  protected showAll(): void {
    this.navigate({ estado: 'todos', pagina: null });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.kind.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: this.approver ? 'todos' : null, tipo: null, proveedor: null, desde: null, hasta: null, q: null, pagina: null });
  }

  /** UC-PAY-054: the dialog records the note and the page opens it. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<RegularisationDialog, unknown, SupplierRegularisationResponse>(RegularisationDialog, {
          ...dialogSize('md'),
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('purchasing.regularisationDialog.done', { number: saved.number });
    void this.origin.open(this.router.createUrlTree(['/compras/regularizaciones', saved.id]));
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
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = regularisationListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listSupplierRegularisations({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
