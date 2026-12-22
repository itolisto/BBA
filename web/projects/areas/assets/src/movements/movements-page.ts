import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { FixedAssetMovementResponse, MovementLocation } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { DimApi } from '@bba/api/dim';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  type TabLink,
  TableComponent,
  TabsComponent,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { movementCancelState, movementDecideState, movementTone, movementVoidState, pageOf, uuidOrNull } from '../asset-rules';
import { MovementActions } from './movement-actions';

type View = 'tray' | 'history';
type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; items: FixedAssetMovementResponse[]; hasNext: boolean; total: number };

const SIZE = 50;
const BASE = '/activos-fijos/movimientos';
const ISO = /^\d{4}-\d{2}-\d{2}$/;
const KINDS = ['TRASLADO', 'BAJA', 'VENTA'] as const;
const STATUSES = ['PENDIENTE', 'APROBADO', 'RECHAZADO', 'ANULADO', 'APLICADO', 'CANCELADO'] as const;

/**
 * "Traslados y bajas" (UC-AST-012), V231's `trasladosAF63`: the tab "Por autorizar" (`status=PENDIENTE`, the default and where
 * "Por atender" leads) and the tab "Historial" (every status, filtered by "Tipo", "Estado", "Sucursal" with `dimension.read`, and the
 * request's dates; the filters and the page in the URL). Each row: "Código", "Activo" (linked to its page), "Tipo", "Origen",
 * "Destino" (a write-off's cause, day and reference instead), "Solicitado por", "Estado" (with a rejection's or a void's reason). For
 * a holder of `fixed_asset.move`: "Aprobar" and "Rechazar" on a waiting movement (UC-AST-013, UC-AST-014) and "Anular baja" on an
 * approved write-off (UC-AST-015) and "Cancelar autorización" on an approved sale authorisation nobody used (UC-AST-016, slice
 * 19c), each disabled with the reason to its requester (BR-APR-002, BR-APR-007). A sale's authorisation shows its lowest price, its
 * last day and, once used, the sale. The list is read again after each decision.
 */
@Component({
  selector: 'bba-movements-page',
  imports: [
    PageHeaderComponent,
    ReasonComponent,
    TabsComponent,
    ButtonComponent,
    CardComponent,
    FiltersBarComponent,
    SelectComponent,
    DateInputComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'assets.movement.title' | translate" [subtitle]="'assets.movement.subtitle' | translate" />
    <bba-tabs [label]="'assets.movement.title' | translate" [tabs]="tabs()">
      <bba-card>
        @if (view() === 'history') {
          <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
            <bba-select
              class="select"
              data-testid="kind-filter"
              [label]="'assets.movement.kind' | translate"
              [control]="kindControl"
              [options]="kindOptions"
              [emptyLabel]="'assets.movement.allKinds' | translate"
            />
            <bba-select
              class="select"
              data-testid="status-filter"
              [label]="'assets.common.status' | translate"
              [control]="statusControl"
              [options]="statusOptions"
              [emptyLabel]="'assets.movement.allStatuses' | translate"
            />
            @if (canReadDimensions) {
              <bba-select
                class="select"
                data-testid="branch-filter"
                [label]="'assets.common.branch' | translate"
                [control]="branchControl"
                [options]="branchOptions()"
                [emptyLabel]="'assets.movement.allBranches' | translate"
              />
            }
            <bba-date-input class="date" [label]="'assets.movement.from' | translate" [control]="fromControl" name="desde" />
            <bba-date-input class="date" [label]="'assets.movement.to' | translate" [control]="toControl" name="hasta" />
          </bba-filters-bar>
        }
        @switch (load().state) {
          @case ('loading') {
            <bba-spinner [label]="'assets.movement.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
          }
          @default {
            @if (ready(); as data) {
              @if (data.items.length === 0) {
                <bba-empty-state
                  data-testid="movements-empty"
                  [icon]="view() === 'tray' ? 'task_alt' : 'swap_horiz'"
                  [variant]="filtered() ? 'filtered' : 'default'"
                  [title]="emptyTitle() | translate"
                  [body]="filtered() ? null : ('assets.movement.emptyBody' | translate)"
                >
                  @if (!filtered()) {
                    <a class="link" routerLink="/activos-fijos/maestro" data-testid="to-register-link">{{
                      'assets.movement.emptyLink' | translate
                    }}</a>
                  }
                </bba-empty-state>
              } @else {
                <bba-table
                  data-testid="movement-table"
                  [label]="'assets.movement.title' | translate"
                  [paged]="true"
                  [page]="page()"
                  [hasNext]="data.hasNext"
                  (pageChange)="goToPage($event)"
                >
                  <thead>
                    <tr>
                      <th scope="col">{{ 'assets.movement.code' | translate }}</th>
                      <th scope="col">{{ 'assets.movement.asset' | translate }}</th>
                      <th scope="col">{{ 'assets.movement.kind' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'assets.movement.origin' | translate }}</th>
                      <th scope="col">{{ 'assets.movement.destination' | translate }}</th>
                      <th scope="col" class="hide-xs">{{ 'assets.movement.requestedBy' | translate }}</th>
                      <th scope="col">{{ 'assets.common.status' | translate }}</th>
                      @if (canMove) {
                        <th scope="col">
                          <span class="sr-only">{{ 'assets.movement.actions' | translate }}</span>
                        </th>
                      }
                    </tr>
                  </thead>
                  <tbody>
                    @for (m of data.items; track m.id) {
                      <tr data-testid="movement-row" [attr.data-code]="m.code" [attr.data-status]="m.status" [attr.data-kind]="m.kind">
                        <th scope="row" class="mono cell-nowrap">{{ m.code }}</th>
                        <td>
                          <a
                            class="link"
                            [routerLink]="['/activos-fijos/maestro', m.asset.id]"
                            [state]="origin.from()"
                            data-testid="movement-asset"
                            >{{ m.asset.code }}</a
                          >
                          <div class="sub">{{ m.asset.description }}</div>
                        </td>
                        <td>{{ 'assets.movement.kinds.' + m.kind | translate }}</td>
                        <td class="hide-xs">{{ place(m.from) }}</td>
                        <td data-testid="movement-destination">
                          @if (m.writeOff; as w) {
                            {{ 'assets.movement.cause.' + w.cause | translate }} · {{ date(w.occurredOn) }}
                            @if (w.evidenceReference) {
                              <div class="sub">{{ w.evidenceReference }}</div>
                            }
                            @if (w.bookValue !== null && w.bookValue !== undefined) {
                              <div class="sub">
                                {{ 'assets.movement.bookValue' | translate: { amount: money(w.bookValue) } }}
                                @if (w.entry; as entry) {
                                  ·
                                  @if (canReadJournal) {
                                    <a
                                      class="link"
                                      [routerLink]="['/contabilidad/partidas', entry.id]"
                                      [state]="origin.from()"
                                      data-testid="movement-entry"
                                      >{{ entry.number }}</a
                                    >
                                  } @else {
                                    <span data-testid="movement-entry">{{ entry.number }}</span>
                                  }
                                  @if (entry.reversalNumber) {
                                    ({{ 'assets.movement.reversal' | translate: { number: entry.reversalNumber } }})
                                  }
                                }
                              </div>
                            }
                          } @else if (m.sale; as sale) {
                            <span data-testid="movement-sale-price">{{
                              'assets.movement.salePrice' | translate: { amount: money(sale.price) }
                            }}</span>
                            @if (sale.authorizedUntil) {
                              <div class="sub" data-testid="movement-sale-until">
                                {{ 'assets.movement.saleUntil' | translate: { date: date(sale.authorizedUntil) } }}
                              </div>
                            }
                            @if (sale.saleNumber) {
                              <div class="sub" data-testid="movement-sale-number">
                                {{ 'assets.movement.saleNumberLabel' | translate }}
                                @if (canReadSales && sale.saleId) {
                                  <a class="link" [routerLink]="['/ventas', sale.saleId]" [state]="origin.from()">{{ sale.saleNumber }}</a>
                                } @else {
                                  {{ sale.saleNumber }}
                                }
                                @if (sale.entry; as entry) {
                                  ·
                                  @if (canReadJournal) {
                                    <a class="link" [routerLink]="['/contabilidad/partidas', entry.id]" [state]="origin.from()">{{
                                      entry.number
                                    }}</a>
                                  } @else {
                                    {{ entry.number }}
                                  }
                                }
                              </div>
                            }
                          } @else {
                            {{ place(m.to) }}
                            @if (m.to?.custodian; as custodian) {
                              <div class="sub">{{ 'assets.movement.custodian' | translate: { name: custodian } }}</div>
                            }
                          }
                        </td>
                        <td class="hide-xs">
                          {{ m.requestedByName ?? '—' }}
                          <div class="sub">{{ instant(m.requestedAt) }}</div>
                        </td>
                        <td>
                          <bba-status-tag
                            data-testid="movement-status"
                            [tone]="tone(m.status)"
                            [label]="'assets.movement.status.' + m.status | translate"
                          />
                          @if (m.decidedByName && m.status !== 'PENDIENTE') {
                            <div class="sub">{{ m.decidedByName }} · {{ instant(m.decidedAt ?? '') }}</div>
                          }
                          @if (m.rejectReason) {
                            <div class="sub" data-testid="movement-reject-reason">{{ m.rejectReason }}</div>
                          }
                          @if (m.voidReason) {
                            <div class="sub" data-testid="movement-void-reason">{{ m.voidReason }}</div>
                          }
                        </td>
                        @if (canMove) {
                          <td class="cell-actions">
                            @switch (decideState(m)) {
                              @case ('allowed') {
                                <div class="row-actions">
                                  <bba-button
                                    variant="filled"
                                    size="sm"
                                    icon="task_alt"
                                    data-testid="approve"
                                    [label]="'assets.movement.approve.confirm' | translate"
                                    (clicked)="approve(m)"
                                  />
                                  <bba-button
                                    variant="outlined"
                                    tone="warn"
                                    size="sm"
                                    icon="block"
                                    data-testid="reject"
                                    [label]="'assets.movement.reject.confirm' | translate"
                                    (clicked)="reject(m)"
                                  />
                                </div>
                              }
                              @case ('requester') {
                                <div class="row-actions">
                                  <bba-button
                                    variant="filled"
                                    size="sm"
                                    icon="task_alt"
                                    data-testid="approve"
                                    [label]="'assets.movement.approve.confirm' | translate"
                                    [disabled]="true"
                                  />
                                  <bba-button
                                    variant="outlined"
                                    tone="warn"
                                    size="sm"
                                    icon="block"
                                    data-testid="reject"
                                    [label]="'assets.movement.reject.confirm' | translate"
                                    [disabled]="true"
                                  />
                                </div>
                                <bba-reason data-testid="decide-barred" text="assets.movement.decideBarred" />
                              }
                            }
                            @switch (cancelState(m)) {
                              @case ('allowed') {
                                <bba-button
                                  variant="outlined"
                                  tone="warn"
                                  size="sm"
                                  icon="cancel"
                                  data-testid="cancel-sale"
                                  [label]="'assets.movement.cancel.confirm' | translate"
                                  (clicked)="cancelSale(m)"
                                />
                              }
                              @case ('requester') {
                                <bba-button
                                  variant="outlined"
                                  tone="warn"
                                  size="sm"
                                  icon="cancel"
                                  data-testid="cancel-sale"
                                  [label]="'assets.movement.cancel.confirm' | translate"
                                  [disabled]="true"
                                />
                                <bba-reason data-testid="cancel-barred" text="assets.movement.cancelBarred" />
                              }
                            }
                            @switch (voidState(m)) {
                              @case ('allowed') {
                                <bba-button
                                  variant="outlined"
                                  tone="warn"
                                  size="sm"
                                  icon="undo"
                                  data-testid="void-write-off"
                                  [label]="'assets.movement.void.confirm' | translate"
                                  (clicked)="voidWriteOff(m)"
                                />
                              }
                              @case ('requester') {
                                <bba-button
                                  variant="outlined"
                                  tone="warn"
                                  size="sm"
                                  icon="undo"
                                  data-testid="void-write-off"
                                  [label]="'assets.movement.void.confirm' | translate"
                                  [disabled]="true"
                                />
                                <bba-reason data-testid="void-barred" text="assets.movement.voidBarred" />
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
        }
      </bba-card>
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .select {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .sub {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    // The action column keeps room for two outlined buttons or a button and its reason, so it is not cut at 1280 (ASSETS-04).
    .cell-actions {
      min-inline-size: 14rem;
      text-align: right;
    }
    .row-actions {
      display: inline-flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
    }
  `
})
export class MovementsPage implements OnInit {
  readonly view = input<View>('tray');
  readonly tipo = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AstApi);
  private readonly dim = inject(DimApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly actions = inject(MovementActions);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly canReadSales = this.session.can('sale.read');
  protected readonly canMove = this.session.can('fixed_asset.move');
  protected readonly canReadJournal = this.session.can('journal.read');
  protected readonly canReadDimensions = this.session.can('dimension.read');

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly ready = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load : null;
  });
  protected readonly tabs = computed<TabLink[]>(() => {
    const total = this.view() === 'tray' ? this.ready()?.total : undefined;
    return [
      {
        id: 'tray',
        label:
          total === undefined
            ? (this.translate.instant('assets.movement.tray') as string)
            : (this.translate.instant('assets.movement.trayCount', { count: total }) as string),
        route: BASE,
        active: this.view() === 'tray'
      },
      {
        id: 'history',
        label: this.translate.instant('assets.movement.history') as string,
        route: `${BASE}/historial`,
        active: this.view() === 'history'
      }
    ];
  });
  protected readonly kindOptions: SelectOption[] = KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`assets.movement.kinds.${kind}`) as string
  }));
  protected readonly statusOptions: SelectOption[] = STATUSES.map((status) => ({
    value: status,
    label: this.translate.instant(`assets.movement.status.${status}`) as string
  }));
  protected readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly kindControl = new FormControl<string | null>(null);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly branchControl = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  protected readonly page = computed(() => pageOf(this.pagina()));
  private readonly kind = computed(() =>
    (KINDS as readonly string[]).includes(this.tipo() ?? '') ? (this.tipo() as (typeof KINDS)[number]) : null
  );
  private readonly status = computed(() =>
    (STATUSES as readonly string[]).includes(this.estado() ?? '') ? (this.estado() as (typeof STATUSES)[number]) : null
  );
  private readonly branch = computed(() => uuidOrNull(this.sucursal()));
  private readonly from = computed(() => (ISO.test(this.desde() ?? '') ? this.desde()! : null));
  private readonly to = computed(() => (ISO.test(this.hasta() ?? '') ? this.hasta()! : null));
  protected readonly filtered = computed(
    () =>
      this.view() === 'history' &&
      (this.kind() !== null || this.status() !== null || this.branch() !== null || this.from() !== null || this.to() !== null)
  );
  protected readonly emptyTitle = computed(() =>
    this.view() === 'tray'
      ? 'assets.movement.trayEmpty'
      : this.filtered()
        ? 'assets.movement.historyEmptyFiltered'
        : 'assets.movement.historyEmpty'
  );
  /** The tray is every waiting movement; the history every status with the filters in the URL (UC-AST-012 A1). */
  private readonly query = computed(() =>
    this.view() === 'tray'
      ? { page: this.page(), size: SIZE, status: ['PENDIENTE' as const] }
      : {
          page: this.page(),
          size: SIZE,
          ...(this.kind() ? { kind: [this.kind()!] } : {}),
          ...(this.status() ? { status: [this.status()!] } : {}),
          ...(this.branch() ? { branchId: this.branch()! } : {}),
          ...(this.from() ? { from: this.from()! } : {}),
          ...(this.to() ? { to: this.to()! } : {})
        }
  );

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.kindControl.setValue(this.kind(), { emitEvent: false });
      this.statusControl.setValue(this.status(), { emitEvent: false });
      this.branchControl.setValue(this.branch(), { emitEvent: false });
      this.fromControl.setValue(this.from() ?? '', { emitEvent: false });
      this.toControl.setValue(this.to() ?? '', { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.kindControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.statusControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.branchControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.fromControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('desde', value));
    this.toControl.valueChanges
      .pipe(debounceTime(150), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.dateChanged('hasta', value));
    if (this.canReadDimensions) void this.loadBranches();
  }

  protected place(location: MovementLocation | null | undefined): string {
    if (!location) return '—';
    const parts = [location.branch, location.costCenter].filter((v) => !!v).map((v) => `${v!.code} ${v!.name}`);
    return parts.length > 0 ? parts.join(' · ') : '—';
  }

  protected tone(status: string): 'success' | 'warning' | 'danger' | 'neutral' {
    return movementTone(status);
  }

  protected decideState(m: FixedAssetMovementResponse): 'hidden' | 'requester' | 'allowed' {
    return movementDecideState(m);
  }

  protected voidState(m: FixedAssetMovementResponse): 'hidden' | 'requester' | 'allowed' {
    return movementVoidState(m);
  }

  protected cancelState(m: FixedAssetMovementResponse): 'hidden' | 'requester' | 'allowed' {
    return movementCancelState(m);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '—';
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.navigate({ tipo: null, estado: null, sucursal: null, desde: null, hasta: null, pagina: null });
  }

  protected async approve(m: FixedAssetMovementResponse): Promise<void> {
    // After a success the confirmation has already read the list again.
    if (!(await this.actions.approve(m, () => this.reload()))) void this.reload();
  }

  protected async reject(m: FixedAssetMovementResponse): Promise<void> {
    // After a success the confirmation has already read the list again.
    if (!(await this.actions.reject(m, () => this.reload()))) void this.reload();
  }

  protected async voidWriteOff(m: FixedAssetMovementResponse): Promise<void> {
    // After a success the confirmation has already read the list again.
    if (!(await this.actions.voidWriteOff(m, () => this.reload()))) void this.reload();
  }

  protected async cancelSale(m: FixedAssetMovementResponse): Promise<void> {
    // After a success the confirmation has already read the list again.
    if (!(await this.actions.cancelSale(m, () => this.reload()))) void this.reload();
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || ISO.test(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every branch, active or not: a movement may name one inactivated since. A failure leaves the filter without options. */
  private async loadBranches(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.dim.listDimensionValues({ path: { kind: 'branches' }, query: { size: 200 } }));
      this.branchOptions.set(answer.items.map((value) => ({ value: value.id, label: `${value.code} ${value.name}` })));
    } catch {
      // The filter stays empty.
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listFixedAssetMovements({ query: this.query() }));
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
