import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { DteItemMapResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { loadSuppliers, runFromTrigger } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ifMatch } from '../dte-rules';
import { MapDialog, type MapDialogData } from './map-dialog';
import { DEFAULT_MAP_SORT, mapListQuery } from './map-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: DteItemMapResponse[]; hasNext: boolean };

/**
 * "Equivalencias de proveedor" (UC-INT-013, `/integraciones/equivalencias`): the company's equivalences, the newest change first,
 * with the supplier's NIT, the description and unit keys, the item ("No disponible" when it is inactive, not a good or not for
 * purchase), the factor and who changed it when; searched by NIT or description, the sort and the page in the URL
 * (`?nit=&q=&orden=&pagina=`). "Editar" (UC-INT-012) and "Eliminar" (UC-INT-014) for a holder of `dte_import.create`.
 */
@Component({
  selector: 'bba-dte-equivalences-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    ComboboxComponent,
    FiltersBarComponent,
    InfoTipComponent,
    SearchComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'integrations.equivalences.title' | translate" [subtitle]="'integrations.equivalences.subtitle' | translate">
      <div actions>
        @if (canImport) {
          <bba-button
            variant="outlined"
            icon="upload"
            data-testid="import-sat"
            [label]="'integrations.batches.import' | translate"
            (clicked)="openImport()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        @if (canSuppliers) {
          <bba-combobox
            class="search"
            data-testid="map-supplier"
            [label]="'integrations.equivalences.supplier' | translate"
            [control]="supplier"
            [options]="supplierChoices()"
            [hint]="'integrations.equivalences.supplierHint' | translate"
          />
        } @else {
          <bba-search
            class="search"
            data-testid="map-search-nit"
            [label]="'integrations.equivalences.searchNit' | translate"
            [value]="nit() ?? ''"
            (valueChange)="filter('nit', $event)"
          />
        }
        <bba-search
          class="search"
          data-testid="map-search"
          [label]="'integrations.equivalences.search' | translate"
          [value]="q() ?? ''"
          (valueChange)="filter('q', $event)"
        />
      }
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.equivalences.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && query().page === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="link"
              data-testid="map-empty"
              [title]="'integrations.equivalences.emptyTitle' | translate"
              [body]="'integrations.equivalences.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="item-map"
            [stickyFirstColumn]="true"
            [label]="'integrations.equivalences.title' | translate"
            [sort]="query().sort"
            [paged]="true"
            [page]="query().page"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="issuerNit" [label]="'integrations.equivalences.nit' | translate"></th>
                <th scope="col">{{ 'integrations.equivalences.description' | translate }}</th>
                <th scope="col">{{ 'integrations.equivalences.unit' | translate }}</th>
                <th scope="col">{{ 'integrations.equivalences.item' | translate }}</th>
                <th scope="col" class="num">
                  {{ 'integrations.equivalences.factor' | translate }}
                  <bba-info-tip text="integrations.map.factorHint" [topic]="'integrations.equivalences.factor' | translate" />
                </th>
                <th bba-sort-header="updatedAt" [label]="'integrations.equivalences.updated' | translate"></th>
                @if (canEdit) {
                  <th scope="col">
                    <span class="sr-only">{{ 'integrations.lines.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (map of $any(load()).items; track map.id) {
                <tr data-testid="map-row" [attr.data-id]="map.id">
                  <td class="mono cell-nowrap">{{ map.issuerNit }}</td>
                  <th scope="row" class="description">{{ map.descriptionKey }}</th>
                  <td>{{ map.unitKey || '—' }}</td>
                  <td data-testid="map-item">
                    <span class="mono">{{ map.product.code }}</span> {{ map.product.name }}
                    @if (map.product.unavailable) {
                      <bba-status-tag tone="warning" [label]="'integrations.equivalences.unavailable' | translate" />
                    }
                  </td>
                  <td class="num" data-testid="map-factor">{{ map.factor }}</td>
                  <td class="cell-nowrap">
                    {{ instant(map.updatedAt) }}
                    <span class="caption text-secondary block">{{
                      map.updatedBy.name ?? ('integrations.batch.unknownUser' | translate)
                    }}</span>
                  </td>
                  @if (canEdit) {
                    <td class="cell-nowrap">
                      <bba-button
                        size="sm"
                        variant="text"
                        icon="edit"
                        data-testid="map-edit"
                        [label]="'integrations.equivalences.edit' | translate"
                        [disabled]="editing.running()"
                        (clicked)="edit(map)"
                      />
                      <bba-button
                        size="sm"
                        variant="text"
                        tone="warn"
                        icon="link_off"
                        data-testid="map-remove"
                        [label]="'integrations.equivalences.remove' | translate"
                        [disabled]="editing.running()"
                        (clicked)="remove(map)"
                      />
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
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .search {
      flex: 1 1 14rem;
    }
    .description {
      font-weight: var(--font-weight-regular);
      overflow-wrap: anywhere;
    }
    .block {
      display: block;
    }
  `
})
export class EquivalencesPage implements OnInit {
  readonly nit = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  /** The rows' actions wait while an equivalence is edited and the list read again. */
  protected readonly editing = new ActionLock();
  private readonly session = inject(SessionStore);
  private readonly suppliers = inject(SupApi);
  private readonly destroy = inject(DestroyRef);
  private readonly origin = inject(OriginNav);

  protected readonly canEdit = this.session.can('dte_import.create');
  protected readonly canImport = this.canEdit;
  protected readonly canSuppliers = this.session.can('supplier.read');
  /** The suppliers by NIT, the way the list is filtered (UC-INT-013); a NIT with no supplier is typed in the search when the person cannot read suppliers. */
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly searchKey = signal(0);
  protected readonly query = computed(() => mapListQuery({ nit: this.nit(), q: this.q(), orden: this.orden(), pagina: this.pagina() }));
  protected readonly filtered = computed(() => !!(this.query().nit || this.query().q));
  private generation = 0;

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    if (!this.canSuppliers) return;
    this.supplier.setValue(this.nit()?.trim() || null, { emitEvent: false });
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.filter('nit', value ?? ''));
    void this.loadSupplierChoices();
  }

  private async loadSupplierChoices(): Promise<void> {
    try {
      const all = await loadSuppliers(this.suppliers);
      this.supplierChoices.set(
        all.filter((s) => !!s.nit).map((s) => ({ value: s.nit as string, code: s.nit as string, label: s.legalName }))
      );
    } catch {
      this.supplierChoices.set([]);
    }
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected openImport(): void {
    void this.router.navigate(['/integraciones/dte-recibidos/importar'], { state: this.origin.from() });
  }

  protected filter(name: 'nit' | 'q', text: string): void {
    this.navigate({ [name]: text.trim() || null, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_MAP_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.searchKey.update((key) => key + 1);
    this.supplier.setValue(null, { emitEvent: false });
    this.navigate({ nit: null, q: null, pagina: null });
  }

  /** UC-INT-012 from the list: the stored key's texts are their own keys, so the save finds the same row. */
  protected edit(map: DteItemMapResponse): Promise<void> {
    return runFromTrigger(this.editing, async () => {
      const data: MapDialogData = {
        issuerNit: map.issuerNit,
        description: map.descriptionKey,
        unit: map.unitKey,
        current: { version: map.version, productId: map.product.id, factor: map.factor }
      };
      const result = await firstValueFrom(
        this.dialog
          .open<MapDialog, MapDialogData, DteItemMapResponse | 'conflict' | undefined>(MapDialog, { ...dialogSize('md'), data })
          .afterClosed()
      );
      if (result === 'conflict') this.toast.error('integrations.map.conflict');
      else if (result) this.toast.success('integrations.map.saved');
      if (result) await this.reload();
    });
  }

  /** UC-INT-014: asked first; the list is read again whatever happened. */
  protected async remove(map: DteItemMapResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'integrations.equivalences.removeTitle',
        message: 'integrations.equivalences.removeMessage',
        params: { description: map.descriptionKey, nit: map.issuerNit },
        tone: 'warn',
        confirmLabel: 'integrations.equivalences.remove',
        icon: 'link_off',
        refresh: () => this.reload(),
        action: () => this.api.removeDteItemMap({ path: { id: map.id }, header: { 'If-Match': ifMatch(map.version) } })
      })
    );
    // After a success the confirmation has already read the list again.
    if (done) this.toast.success('integrations.equivalences.removed');
    else await this.reload();
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listDteItemMap({ query: this.query() }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      const refused = toApiError(error);
      if (generation !== this.generation) return;
      // A NIT typed that is no NIT finds nothing (UC-INT-013 E2): shown as the filtered empty list, not as an error.
      if (refused.code === 'QUERY_PARAM_INVALID') this.load.set({ state: 'ready', items: [], hasNext: false });
      else this.load.set({ state: 'error', error: refused });
    }
  }
}
