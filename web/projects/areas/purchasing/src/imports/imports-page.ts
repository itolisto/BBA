import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { ImportFileSummary } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import { PurApi } from '@bba/api/pur';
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
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ToggleOption,
  formatDate,
  formatMoney
} from '@bba/ui';
import { supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_IMPORT_SORT,
  IMPORT_STATUSES,
  IMPORT_TONE,
  importListQuery,
  importSearchOf,
  importSortOf,
  importStatusFilterOf
} from '../import-rules';
import { dateFilterOf, idFilterOf, orderPageOf } from '../order-rules';
import { loadBranchChoices, loadForeignSuppliers } from './import-choices';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ImportFileSummary[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Importaciones" (UC-PUR-020; slice 16c), in the rail's "Compras" group: the import files, newest file date first, filtered by status
 * chips, supplier from abroad, branch, file dates and a search of the IMP number, the shipment reference or the supplier's name,
 * sortable by date, number and status. "Nuevo expediente" for who holds `import_file.create` (UC-PUR-022), "Registrar documento" for
 * who posts invoices (the import document of a supplier from abroad). Everything in the URL; pages say only whether there is a next
 * one. The rate shows as the API sends it, null until the file's DUCA.
 */
@Component({
  selector: 'bba-imports-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    SearchComponent,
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
    <bba-page-header [title]="'purchasing.imports.title' | translate" [subtitle]="'purchasing.imports.subtitle' | translate">
      <div actions class="header-actions">
        @if (canDocument) {
          <bba-button
            variant="outlined"
            icon="receipt_long"
            data-testid="new-import-document"
            [label]="'purchasing.imports.newDocument' | translate"
            (clicked)="newDocument()"
          />
        }
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-import-file"
            [label]="'purchasing.imports.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <div class="region">
      <bba-button-toggle-group
        data-testid="import-status-chips"
        [label]="'purchasing.imports.statusFilter' | translate"
        [options]="statusOptions"
        [selected]="statusFilter()"
        (selectedChange)="pickStatuses($event)"
      />
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        @for (key of [searchKey()]; track key) {
          <bba-search
            class="search"
            data-testid="import-search"
            [label]="'purchasing.imports.search' | translate"
            [value]="qFilter() ?? ''"
            (valueChange)="search($event)"
          />
        }
        @if (canSuppliers) {
          <bba-combobox
            class="supplier"
            data-testid="import-supplier-filter"
            [label]="'purchasing.imports.supplier' | translate"
            [control]="supplier"
            [options]="supplierChoices()"
          />
        }
        @if (branchChoices().length > 0) {
          <bba-combobox
            class="branch"
            data-testid="import-branch-filter"
            [label]="'purchasing.imports.branch' | translate"
            [control]="branch"
            [options]="branchChoices()"
          />
        }
        <bba-date-input class="date" [label]="'purchasing.imports.from' | translate" [control]="from" name="desde" />
        <bba-date-input class="date" [label]="'purchasing.imports.to' | translate" [control]="to" name="hasta" />
      </bba-filters-bar>

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'purchasing.imports.loading' | translate" />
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
                icon="local_shipping"
                [title]="'purchasing.imports.emptyTitle' | translate"
                [body]="(canCreate ? 'purchasing.imports.emptyBody' : 'purchasing.imports.emptyBodyReader') | translate"
              />
            }
          } @else {
            <bba-table
              data-testid="import-files"
              [label]="'purchasing.imports.title' | translate"
              [sort]="sort()"
              [paged]="true"
              [page]="page()"
              [hasNext]="$any(load()).hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th class="hide-xs" bba-sort-header="fileDate" [label]="'purchasing.imports.fileDate' | translate"></th>
                  <th bba-sort-header="number" [label]="'purchasing.imports.number' | translate"></th>
                  <th scope="col">{{ 'purchasing.imports.supplier' | translate }}</th>
                  <th scope="col" class="wide-col">{{ 'purchasing.imports.branch' | translate }}</th>
                  <th scope="col" class="wide-col">{{ 'purchasing.imports.shipmentRef' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.imports.rate' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.imports.totalUsd' | translate }}</th>
                  <th scope="col" class="num wide-col">{{ 'purchasing.imports.documents' | translate }}</th>
                  <th bba-sort-header="status" [label]="'purchasing.imports.status' | translate"></th>
                </tr>
              </thead>
              <tbody>
                @for (file of $any(load()).items; track file.id) {
                  <tr [attr.data-id]="file.id" [attr.data-number]="file.number">
                    <td class="cell-nowrap hide-xs">{{ date(file.fileDate) }}</td>
                    <th scope="row" class="cell-nowrap">
                      <a
                        class="mono link"
                        data-testid="import-link"
                        [routerLink]="['/compras/importaciones', file.id]"
                        [state]="origin.from()"
                        >{{ file.number }}</a
                      >
                      <span class="caption text-secondary date-inline">{{ date(file.fileDate) }}</span>
                    </th>
                    <td>
                      <span class="block">{{ file.supplierName }}</span>
                      <span class="caption text-secondary mono">{{ file.supplierCode }}</span>
                    </td>
                    <td class="wide-col">{{ file.branchCode }}</td>
                    <td class="wide-col mono">{{ file.shipmentRef }}</td>
                    <td class="num cell-nowrap hide-xs mono" data-testid="import-rate">{{ file.rate ?? '—' }}</td>
                    <td class="num cell-nowrap" data-testid="import-total">US$ {{ money(file.totalUsd) }}</td>
                    <td class="num wide-col">{{ file.documentCount }}</td>
                    <td>
                      <bba-status-tag data-testid="import-status" [tone]="tone(file)" [label]="statusLabel(file.status)" />
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </div>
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
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .search {
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier,
    .branch {
      flex: 1 1 14rem;
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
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
    .date-inline {
      display: none;
      font-weight: var(--font-weight-regular);
      @include bp.down(xs) {
        display: block;
      }
    }
  `
})
export class ImportsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PurApi);
  private readonly suppliers = inject(SupApi);
  private readonly inventory = inject(InvApi);
  private readonly dimensions = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('import_file.create');
  protected readonly canDocument = this.session.can('supplier_invoice.post');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly branchChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = IMPORT_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    proveedor: this.proveedor(),
    sucursal: this.sucursal(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly statusFilter = computed(() => importStatusFilterOf(this.estado()));
  protected readonly qFilter = computed(() => importSearchOf(this.q()));
  protected readonly sort = computed(() => importSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      !!(
        idFilterOf(this.proveedor()) ||
        idFilterOf(this.sucursal()) ||
        dateFilterOf(this.desde()) ||
        dateFilterOf(this.hasta()) ||
        this.qFilter()
      )
  );

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.supplier.setValue(idFilterOf(this.proveedor()), { emitEvent: false });
    this.branch.setValue(idFilterOf(this.sucursal()), { emitEvent: false });
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ proveedor: value }));
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filterBy({ sucursal: value }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    void this.loadChoices();
  }

  protected tone(file: ImportFileSummary) {
    return IMPORT_TONE[file.status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`imports.states.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = IMPORT_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: importSearchOf(text) });
  }

  private filterBy(params: Record<string, string | null>): void {
    this.navigate({ ...params, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_IMPORT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.branch.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, proveedor: null, sucursal: null, desde: null, hasta: null, q: null, pagina: null });
  }

  protected create(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/importaciones/nuevo']));
  }

  protected newDocument(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/importaciones/documento']));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** The filters' choices: the suppliers from abroad and the branches, each only for who may read them; a failure leaves the filter out. */
  private async loadChoices(): Promise<void> {
    try {
      if (this.canSuppliers) this.supplierChoices.set(supplierOptions(await loadForeignSuppliers(this.suppliers, false)));
    } catch {
      this.supplierChoices.set([]);
    }
    try {
      this.branchChoices.set(await loadBranchChoices(this.session, this.inventory, this.dimensions));
    } catch {
      this.branchChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listImportFiles({ query: importListQuery(this.url(), SIZE) }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
