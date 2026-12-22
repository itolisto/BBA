import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { DteBatchResponse, DteIssue, DteRowResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CheckboxComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  FiltersBarComponent,
  KeyValueComponent,
  KpiTileComponent,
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
  formatMoney
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  DEFAULT_ROW_SORT,
  PAGE_SIZE,
  REASON_LENGTH,
  ROW_STATUSES,
  ROW_TONE,
  type RowListUrl,
  type RowStatus,
  TILES,
  idOf,
  ifMatch,
  issueParams,
  issueTextKey,
  pageOf,
  pageSelection,
  pickableIds,
  prunePicked,
  rowActions,
  rowQuery,
  rowSortOf,
  rowsFiltered,
  searchOf,
  statusFilterOf,
  tileOn,
  tileParams,
  togglePage
} from '../dte-rules';
import { LinesDialog, type LinesDialogData } from '../map/lines-dialog';
import { BulkDialog, type BulkDialogData, type BulkDialogResult } from './bulk-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; batch: DteBatchResponse };

/**
 * "Lote de DTE recibidos" (UC-INT-003, `/integraciones/dte-recibidos/{id}`): the batch's header (file, period, who imported it and
 * when, its counts), a tile per state of the analysis and "Listas para registro masivo" (counts of the whole batch, a tile filters),
 * the banner of DTEs recorded as invoices that SAT shows annulled, the search, and the table: the state, the issuer and NIT, the
 * type, the DTE, the date, the total, the IVA and the issues of the row in words, with its invoice and suggested orders; a row's
 * actions by its state: "Registrar" (UC-INT-004), "Descartar" (UC-INT-006) and "Crear proveedor" (the suppliers' list: partners has
 * no route that opens "Nuevo proveedor" prefilled); a recorded row names who recorded it and when. "Registrar listas" (UC-INT-005)
 * for the rows ready for bulk: a box on each such row and one in the header for the shown page's (the user's decision 2026-11-28);
 * the picked rows are kept across pages and filters until recorded or cleared, and with none picked the bulk takes every ready row.
 * Filters, sort and page in the URL (`?estado=&masivo=si&alerta=si&q=&orden=&pagina=`); the analysis runs on every read.
 */
@Component({
  selector: 'bba-dte-batch-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CheckboxComponent,
    KeyValueComponent,
    KpiTileComponent,
    FiltersBarComponent,
    SearchComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'integrations.batchPage.title' | translate" [subtitle]="batch()?.fileName ?? null" [back]="cameFrom">
      <div actions>
        @if (canRecord && bulkCount() > 0) {
          <bba-button
            variant="filled"
            icon="task_alt"
            data-testid="record-ready"
            [label]="
              selected().size > 0
                ? ('integrations.batchPage.recordPicked' | translate: { count: selected().size })
                : ('integrations.batchPage.recordReady' | translate: { count: bulkCount() })
            "
            [disabled]="recording.running()"
            (clicked)="recordReady()"
          />
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.batchPage.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (batch(); as b) {
          <bba-key-value data-testid="batch-facts" [items]="facts(b)" />

          @if (count('alert') > 0) {
            <bba-banner tone="danger" data-testid="batch-alert">
              {{ 'integrations.batchPage.alert' | translate: { count: count('alert') } }}
              <bba-button
                action
                variant="outlined"
                size="sm"
                data-testid="show-alert"
                [label]="'integrations.batchPage.showAlert' | translate"
                (clicked)="showAlert()"
              />
            </bba-banner>
          }

          <ul class="tiles" data-testid="batch-tiles" [attr.aria-label]="'integrations.batchPage.tiles' | translate">
            @for (tile of tiles; track tile.key) {
              <li>
                <bba-kpi-tile
                  [attr.data-tile]="tile.key"
                  [label]="'integrations.tile.' + tile.key | translate"
                  [value]="formatCount(count(tile.key))"
                  [pressed]="tilePressed(tile)"
                  (toggled)="pickTile(tile)"
                />
              </li>
            }
          </ul>

          <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
            @for (key of [searchKey()]; track key) {
              <bba-search
                class="search"
                data-testid="row-search"
                [label]="'integrations.batchPage.search' | translate"
                [value]="qFilter() ?? ''"
                (valueChange)="search($event)"
              />
            }
            <bba-select
              class="status"
              data-testid="status-filter"
              [label]="'integrations.batchPage.status' | translate"
              [control]="status"
              [options]="statusOptions"
              [emptyLabel]="'integrations.batchPage.allStatuses' | translate"
            />
          </bba-filters-bar>

          @if (b.rows; as rows) {
            @if (rows.items.length === 0 && page() === 1) {
              @if (filtered()) {
                <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
              } @else {
                <bba-empty-state
                  icon="inbox"
                  data-testid="rows-empty"
                  [title]="'integrations.batchPage.emptyTitle' | translate"
                  [body]="'integrations.batchPage.emptyBody' | translate: { skipped: b.skippedCount }"
                />
              }
            } @else {
              <div class="count-line">
                <p class="text-secondary count" data-testid="row-count">
                  {{
                    (filtered() ? 'integrations.batchPage.countFiltered' : 'integrations.batchPage.count')
                      | translate: { count: formatCount(rows.page.total ?? rows.items.length) }
                  }}
                </p>
                @if (selected().size > 0) {
                  <p class="count" data-testid="picked-count" aria-live="polite">
                    {{ 'integrations.batchPage.picked' | translate: { count: formatCount(selected().size) } }}
                  </p>
                  <bba-button
                    size="sm"
                    variant="text"
                    icon="close"
                    data-testid="clear-picked"
                    [label]="'integrations.batchPage.clearPicked' | translate"
                    (clicked)="clearPicked()"
                  />
                }
              </div>
              <bba-table
                data-testid="rows"
                [stickyFirstColumn]="true"
                [label]="'integrations.batchPage.rows' | translate"
                [sort]="sort()"
                [paged]="true"
                [page]="page()"
                [hasNext]="rows.page.hasNext"
                (sortChange)="sortBy($event)"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    @if (picking()) {
                      <th scope="col" class="pick">
                        @if (pageIds().length > 0) {
                          <bba-checkbox
                            data-testid="pick-page"
                            [labelHidden]="true"
                            [label]="'integrations.batchPage.pickPage' | translate: { count: pageIds().length }"
                            [checked]="pageState() === 'all'"
                            [indeterminate]="pageState() === 'some'"
                            (checkedChange)="togglePage()"
                          />
                        } @else {
                          <span class="sr-only">{{ 'integrations.batchPage.pick' | translate }}</span>
                        }
                      </th>
                    }
                    <th scope="col" class="hide-xs">{{ 'integrations.row.status' | translate }}</th>
                    <th bba-sort-header="issuer" [label]="'integrations.row.issuer' | translate"></th>
                    <th scope="col" class="wide-col">{{ 'integrations.row.type' | translate }}</th>
                    <th scope="col" class="wide-col">{{ 'integrations.row.dte' | translate }}</th>
                    <!-- Below xl the date sorts from the DTE's column, which shows it. -->
                    <th class="dte-narrow" bba-sort-header="issueDate" [label]="'integrations.row.dteDate' | translate"></th>
                    <th class="wide-col" bba-sort-header="issueDate" [label]="'integrations.row.date' | translate"></th>
                    <th class="num" bba-sort-header="total" [label]="'integrations.row.total' | translate"></th>
                    <th scope="col" class="num wide-col">{{ 'integrations.row.vat' | translate }}</th>
                    <th scope="col" class="issues-col">
                      {{ 'integrations.row.issues' | translate }}
                      <bba-info-tip text="integrations.row.tip.issues" [topic]="'integrations.row.issues' | translate" />
                    </th>
                    <th scope="col" class="actions-col">
                      <span class="sr-only">{{ 'integrations.row.actions' | translate }}</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rows.items; track row.id) {
                    <tr
                      data-testid="dte-row"
                      [attr.data-position]="row.position"
                      [attr.data-status]="row.status"
                      [class.selected]="selected().has(row.id)"
                    >
                      @if (picking()) {
                        <td class="pick">
                          @if (row.bulkReady) {
                            <bba-checkbox
                              data-testid="row-pick"
                              [labelHidden]="true"
                              [label]="'integrations.batchPage.pickRow' | translate: { dte: dte(row) }"
                              [checked]="selected().has(row.id)"
                              (checkedChange)="pickRow(row, $event)"
                            />
                          }
                        </td>
                      }
                      <td class="hide-xs">
                        <div class="tags">
                          <bba-status-tag data-testid="row-status" [tone]="tone(row.status)" [label]="statusLabel(row.status)" />
                          @if (row.bulkReady) {
                            <bba-status-tag tone="neutral" data-testid="row-bulk" [label]="'integrations.row.bulkReady' | translate" />
                          }
                          @if (row.alert) {
                            <bba-status-tag
                              tone="danger"
                              data-testid="row-alert"
                              [attr.data-alert]="row.alert"
                              [label]="alertLabel(row.alert)"
                            />
                          }
                        </div>
                      </td>
                      <th scope="row" class="issuer">
                        <!-- On a phone the state goes above the issuer, the table one column narrower. -->
                        <span class="tag-inline">
                          <bba-status-tag [tone]="tone(row.status)" [label]="statusLabel(row.status)" />
                          @if (row.alert) {
                            <bba-status-tag tone="danger" [label]="alertLabel(row.alert)" />
                          }
                        </span>
                        <span class="block">{{ row.issuer.name }}</span>
                        <span class="caption text-secondary mono" data-testid="row-nit">{{ row.issuer.nit }}</span>
                      </th>
                      <td class="mono wide-col">{{ row.dteType }}</td>
                      <td class="mono cell-nowrap" data-testid="row-dte">
                        {{ row.series }}-{{ row.number }}
                        <span class="caption text-secondary date-inline">{{ row.dteType }} · {{ date(row.issueDate) }}</span>
                        @if (row.lineCount > 0) {
                          <span class="caption text-secondary" data-testid="row-lines">{{
                            'integrations.import.lines' | translate: { count: countText(row.lineCount) }
                          }}</span>
                        }
                        @if (row.receiverNit) {
                          <span class="caption text-secondary" data-testid="row-receiver">{{
                            'integrations.batch.receiver' | translate: { nit: row.receiverNit }
                          }}</span>
                        }
                      </td>
                      <td class="cell-nowrap wide-col">{{ date(row.issueDate) }}</td>
                      <td class="num cell-nowrap" data-testid="row-total">{{ money(row.total) }}</td>
                      <td class="num cell-nowrap wide-col">{{ row.vat === null || row.vat === undefined ? '—' : money(row.vat) }}</td>
                      <td class="issues-col">
                        <ul class="issues" data-testid="row-issues">
                          @for (issue of row.issues; track $index) {
                            <li data-testid="row-issue" [attr.data-code]="issue.code">{{ issueText(issue) }}</li>
                          }
                          @if (row.invoice; as invoice) {
                            <li>
                              @if (canInvoices) {
                                <a
                                  class="link"
                                  data-testid="row-invoice"
                                  [routerLink]="['/compras/facturas', invoice.id]"
                                  [state]="origin.from()"
                                  >{{
                                    'integrations.row.invoice'
                                      | translate: { number: invoice.number, status: invoiceStatus(invoice.status) }
                                  }}</a
                                >
                              } @else {
                                <span data-testid="row-invoice">{{
                                  'integrations.row.invoice' | translate: { number: invoice.number, status: invoiceStatus(invoice.status) }
                                }}</span>
                              }
                            </li>
                          }
                          @if (row.recordedAt) {
                            <li class="text-secondary" data-testid="row-recorded-by">
                              {{
                                'integrations.row.recordedBy'
                                  | translate
                                    : {
                                        name: row.recordedBy?.name ?? ('integrations.batch.unknownUser' | translate),
                                        at: instant(row.recordedAt)
                                      }
                              }}
                            </li>
                          }
                          @for (order of row.orders; track order.id) {
                            <li>
                              <a
                                class="link"
                                data-testid="row-order"
                                [routerLink]="['/compras/ordenes', order.id]"
                                [state]="origin.from()"
                                >{{
                                  'integrations.row.order' | translate: { number: order.number, pending: money(order.pendingAmount) }
                                }}</a
                              >
                            </li>
                          }
                          @if (row.discardReason) {
                            <li class="text-secondary" data-testid="row-discard-reason">
                              {{
                                'integrations.row.discarded' | translate: { reason: row.discardReason, name: row.discardedBy?.name ?? '' }
                              }}
                            </li>
                          }
                        </ul>
                      </td>
                      <td class="actions-col">
                        <div class="row-actions">
                          @if (canLines && row.lineCount > 0) {
                            <bba-button
                              size="sm"
                              variant="text"
                              icon="list_alt"
                              data-testid="row-lines-open"
                              [disabled]="recording.running()"
                              [label]="'integrations.row.lines' | translate"
                              [ariaLabel]="'integrations.row.linesAria' | translate: { dte: dte(row) }"
                              (clicked)="openLines(row)"
                            />
                          }
                          @if (canRecord && actions(row).record) {
                            <bba-button
                              size="sm"
                              variant="outlined"
                              icon="task_alt"
                              data-testid="row-record"
                              [disabled]="recording.running()"
                              [label]="'integrations.row.record' | translate"
                              [ariaLabel]="'integrations.row.recordAria' | translate: { dte: dte(row) }"
                              (clicked)="record(row)"
                            />
                          }
                          @if (canCreate && actions(row).discard) {
                            <bba-button
                              size="sm"
                              variant="text"
                              tone="warn"
                              icon="playlist_remove"
                              data-testid="row-discard"
                              [disabled]="recording.running()"
                              [label]="'integrations.row.discard' | translate"
                              [ariaLabel]="'integrations.row.discardAria' | translate: { dte: dte(row) }"
                              (clicked)="discard(row)"
                            />
                          }
                          @if (canCreateSupplier && actions(row).createSupplier) {
                            <a
                              class="link supplier-link"
                              data-testid="row-create-supplier"
                              [routerLink]="['/socios/proveedores']"
                              [queryParams]="{ q: row.issuer.nit }"
                              [state]="origin.from()"
                              >{{ 'integrations.row.createSupplier' | translate }}</a
                            >
                          }
                        </div>
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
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
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      /* As many tiles a row as fit (nine beside the menu at 1600 px, seven at 1280, two on a phone), all of one height. */
      grid-template-columns: repeat(auto-fill, minmax(min(8rem, 100%), 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
      @include bp.down(xs) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
    .tiles bba-kpi-tile {
      height: 100%;
    }
    .search {
      flex: 1 1 16rem;
    }
    .status {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .count {
      margin: 0;
    }
    .count-line {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-1) var(--space-3);
    }
    .pick {
      width: var(--control-height);
      padding-right: 0;
    }
    tr.selected td,
    tr.selected th {
      background: var(--bg-selected);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    .block,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-regular);
    }
    /* Below xl the issuer and the issues wrap sooner: the pick column must leave the row's actions in view at 1280 px. */
    .issuer {
      min-width: 9rem;
      @include bp.down(sm) {
        min-width: 8rem;
      }
      @include bp.up(xl) {
        min-width: 11rem;
      }
    }
    .tag-inline {
      display: none;
      @include bp.down(xs) {
        display: block;
        margin-bottom: var(--space-1);
        font-weight: var(--font-weight-regular);
      }
    }
    .issues {
      margin: 0;
      padding: 0;
      list-style: none;
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      font-size: var(--font-size-caption);
    }
    .issues-col {
      min-width: 10rem;
      @include bp.up(xl) {
        min-width: 12rem;
      }
    }
    .row-actions {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-1);
    }
    .supplier-link {
      font-size: var(--font-size-caption);
      white-space: nowrap;
    }
    /* Below xl the type, the date and the IVA leave the table: the type and the date go under the DTE (the IVA is the invoice's). */
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .dte-narrow {
      @include bp.up(xl) {
        display: none;
      }
    }
    .date-inline {
      @include bp.up(xl) {
        display: none;
      }
    }
  `
})
export class BatchPage implements OnInit {
  readonly id = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly masivo = input<string | undefined>();
  readonly alerta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(IntApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>": the list of imported files on a direct link (UX-2). */
  protected readonly cameFrom = this.origin.back({
    url: '/integraciones/dte-recibidos',
    label: this.translate.instant('integrations.batches.title') as string
  });
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  /** Locked from "Registrar listas" until the batch shows what it recorded. */
  protected readonly recording = new ActionLock();
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('dte_import.create');
  protected readonly canRecord = this.canCreate && this.session.can('supplier_invoice.post');
  protected readonly canCreateSupplier = this.session.can('supplier.create');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  /** UC-INT-011: a row's lines and their items also need inventory's `product.read`. */
  protected readonly canLines = this.session.can('product.read');
  protected readonly tiles = TILES;
  protected readonly formatCount = formatCount;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly status = new FormControl<string | null>(null);
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: SelectOption[] = ROW_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  private readonly url = computed<RowListUrl>(() => ({
    estado: this.estado(),
    masivo: this.masivo(),
    alerta: this.alerta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() => rowSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(() => rowsFiltered(this.url()));
  protected readonly batch = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.batch : null;
  });
  protected readonly bulkCount = computed(() => this.batch()?.counts?.['bulkReady'] ?? 0);
  /** The rows picked for "Registrar listas", by id, kept across pages and filters (UC-INT-005 step 1). */
  protected readonly selected = signal<ReadonlySet<string>>(new Set());
  /** The pick column: for who may record, while the batch has rows ready for bulk or some are picked. */
  protected readonly picking = computed(() => this.canRecord && (this.bulkCount() > 0 || this.selected().size > 0));
  protected readonly pageIds = computed(() => pickableIds(this.batch()?.rows?.items ?? []));
  protected readonly pageState = computed(() => pageSelection(this.pageIds(), this.selected()));
  private batchId: string | undefined;

  constructor() {
    effect(() => {
      const id = this.id();
      this.url();
      untracked(() => {
        // Another batch: what was picked belongs to the previous one.
        if (id !== this.batchId) this.selected.set(new Set());
        this.batchId = id;
        void this.reload();
      });
    });
  }

  ngOnInit(): void {
    const single = statusFilterOf(this.estado());
    this.status.setValue(single.length === 1 ? single[0] : null, { emitEvent: false });
    this.status.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value, masivo: null, alerta: null, pagina: null }));
  }

  protected count(key: string): number {
    return this.batch()?.counts?.[key] ?? 0;
  }

  protected countText(value: number): string {
    return formatCount(value);
  }

  protected facts(batch: DteBatchResponse): { label: string; value: string }[] {
    const period =
      batch.dateFrom && batch.dateTo
        ? batch.dateFrom === batch.dateTo
          ? formatDate(batch.dateFrom)
          : `${formatDate(batch.dateFrom)} – ${formatDate(batch.dateTo)}`
        : '—';
    return [
      { label: this.t('batch.file'), value: batch.fileName },
      { label: this.t('batch.source'), value: this.label(`source.${batch.source}`, batch.source) },
      { label: this.t('batch.period'), value: period },
      { label: this.t('batch.importedBy'), value: batch.importedBy.name ?? this.t('batch.unknownUser') },
      { label: this.t('batch.importedAt'), value: formatInstant(batch.createdAt) },
      { label: this.t('batch.rows'), value: formatCount(batch.rowCount) },
      { label: this.t('batch.skipped'), value: formatCount(batch.skippedCount) },
      { label: this.t('batch.omitted'), value: formatCount(batch.omittedCount) },
      ...(batch.source === 'XML'
        ? [
            { label: this.t('batch.lines'), value: formatCount(batch.lineCount) },
            { label: this.t('batch.attached'), value: formatCount(batch.attachedCount) }
          ]
        : []),
      { label: this.t('batch.total'), value: `Q ${formatMoney(batch.total)}` }
    ];
  }

  protected tone(status: RowStatus) {
    return ROW_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`status.${status}`, status);
  }

  /** A row's alert by its kind (`ANULADA_SAT_REGISTRADA`, `DUPLICADA_DIFIERE`); an unknown one shows as it comes. */
  protected alertLabel(alert: string): string {
    return this.label(`alert.${alert}`, alert);
  }

  protected invoiceStatus(status: string): string {
    return this.label(`invoiceStatus.${status}`, status);
  }

  /**
   * An issue in words (`integrations.issue.<CODE>` with its params, or its generic text when the API left the params out for this
   * reader, `issueTextKey`); an unknown code shows as it comes.
   */
  protected issueText(issue: DteIssue): string {
    const key = issueTextKey(issue);
    const text = this.translate.instant(
      key,
      issueParams(issue, (group, code) => this.label(`${group}.${code}`, code))
    ) as string;
    return text === key ? issue.code : text;
  }

  protected actions(row: DteRowResponse) {
    return rowActions(row);
  }

  protected dte(row: Pick<DteRowResponse, 'series' | 'number'>): string {
    return `${row.series}-${row.number}`;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected pickRow(row: DteRowResponse, checked: boolean): void {
    this.selected.update((set) => {
      const next = new Set(set);
      if (checked) next.add(row.id);
      else next.delete(row.id);
      return next;
    });
  }

  /** The header's box: the shown page's ready rows all picked, or all taken out when they were. */
  protected togglePage(): void {
    this.selected.update((set) => togglePage(this.pageIds(), set));
  }

  protected clearPicked(): void {
    this.selected.set(new Set());
  }

  protected tilePressed(tile: (typeof TILES)[number]): boolean {
    return tileOn(tile, this.url());
  }

  protected pickTile(tile: (typeof TILES)[number]): void {
    const params = tileParams(tile, this.url());
    this.status.setValue(params['estado'] && !params['estado'].includes(',') ? params['estado'] : null, { emitEvent: false });
    this.navigate(params);
  }

  protected showAlert(): void {
    this.status.setValue(null, { emitEvent: false });
    this.navigate({ estado: null, masivo: null, alerta: 'si', pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: searchOf(text), pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_ROW_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.status.setValue(null, { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, masivo: null, alerta: null, q: null, pagina: null });
  }

  /** UC-INT-011: "Detalle del XML y equivalencias", where a goods line's equivalence is saved (UC-INT-012). */
  protected async openLines(row: DteRowResponse): Promise<void> {
    const batchId = this.id();
    if (!batchId) return;
    await firstValueFrom(
      this.dialog
        .open<LinesDialog, LinesDialogData, boolean>(LinesDialog, {
          ...dialogSize('xl'),
          data: { batchId, rowId: row.id, dte: this.dte(row) },
          autoFocus: 'first-heading'
        })
        .afterClosed()
    );
  }

  /** UC-INT-004: the invoice form prefilled from the row, on its own page. */
  protected record(row: DteRowResponse): void {
    void this.router.navigate(['/integraciones/dte-recibidos', this.id(), 'filas', row.id, 'registrar'], { state: this.origin.from() });
  }

  /** UC-INT-006: the reason is asked (one line, up to 500), then the row is discarded with its version; the batch is read again. */
  protected async discard(row: DteRowResponse): Promise<void> {
    const batchId = this.id();
    if (!batchId) return;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'integrations.discard.title',
        message: 'integrations.discard.message',
        warning: 'integrations.discard.warning',
        params: { dte: this.dte(row), issuer: row.issuer.name, total: formatMoney(row.total) },
        tone: 'warn',
        confirmLabel: 'integrations.discard.confirm',
        icon: 'playlist_remove',
        reason: { label: 'integrations.discard.reason', maxLength: REASON_LENGTH, singleLine: true },
        errorParams: (error) => this.refusalParams(error),
        refresh: () => this.reload(),
        action: (reason) =>
          this.api.discardDteRow(
            { path: { id: batchId, rowId: row.id }, header: { 'If-Match': ifMatch(row.version) } },
            { reason: reason.trim() }
          )
      })
    );
    // After a success the confirmation has already read the batch again.
    if (done) this.toast.success('integrations.discard.done', { dte: this.dte(row) });
    else await this.reload();
  }

  /** A refusal's params as its text reads them: the state in words. */
  private refusalParams(error: ApiError): Record<string, unknown> {
    const params: Record<string, unknown> = { ...error.params };
    if (typeof params['status'] === 'string') params['status'] = this.statusLabel(params['status'] as string);
    return params;
  }

  /** UC-INT-005: the dialog of the ready rows; the batch is read again whatever it did. */
  protected recordReady(): Promise<void> {
    return runFromTrigger(this.recording, async () => {
      const batch = this.batch();
      if (!batch) return;
      const result = await firstValueFrom(
        this.dialog
          .open<BulkDialog, BulkDialogData, BulkDialogResult>(BulkDialog, {
            ...dialogSize('lg'),
            data: { batchId: batch.id, version: batch.version, selected: [...this.selected()] },
            // The title first: the branch's list would open over the rows and the sums.
            autoFocus: 'first-heading'
          })
          .afterClosed()
      );
      if (result && result.recorded > 0) {
        this.toast.success(result.stopped ? 'integrations.bulk.donePartial' : 'integrations.bulk.done', { count: result.recorded });
        // What was picked is recorded, or was refused and said: the next "Registrar listas" starts from the ready rows again.
        this.selected.set(new Set());
      }
      await this.reload();
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const id = idOf(this.id());
    const generation = ++this.generation;
    if (!id) {
      this.load.set({ state: 'error', error: { status: 404, code: 'RESOURCE_NOT_FOUND', params: {}, fieldErrors: [], traceId: null } });
      return;
    }
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const batch = await firstValueFrom(this.api.getDteBatch({ path: { id }, query: rowQuery(this.url(), PAGE_SIZE) }));
      if (generation === this.generation) {
        this.load.set({ state: 'ready', batch });
        this.selected.update((set) => prunePicked(set, batch.rows?.items ?? [], batch.counts?.['bulkReady'] ?? 0));
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`integrations.${key}`, params) as string;
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `integrations.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
