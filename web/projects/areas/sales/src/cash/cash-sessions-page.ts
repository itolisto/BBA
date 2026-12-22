import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { CashSessionResponse, CashSettingsResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PosApi } from '@bba/api/pos';
import { ActionLock, type ApiError, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { canLookUpDimensions, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  CASH_SESSION_STATUSES,
  CASH_SESSION_TONE,
  DEFAULT_CASH_SESSION_SORT,
  DIFFERENCE_TONE,
  SHORTAGE_BEARERS,
  bearerFilterOf,
  cashSessionListQuery,
  cashSortOf,
  cashStatusFilterOf,
  differenceKind
} from '../cash-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../sale-rules';
import { myOpenSessions } from './cash-choices';
import { LimitDialog, type LimitDialogResult } from './limit-dialog';
import { OpenSessionDialog } from './open-session-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CashSessionResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Sesiones de caja" (UC-POS-001, `/ventas/caja/sesiones`, menu for `cash.read`): the company's sessions, newest opening first,
 * filtered by branch, cashier, status and opening date, sortable by opening and number, all in the URL
 * (`?sucursal=&cajero=&estado=&desde=&hasta=&orden=&pagina=`); no total, pages say whether there is a next one. A cashier with
 * `cash.operate` and no `cash.read` reaches it from "Caja" as "Mis sesiones de caja", without the cashier filter (A2): the API
 * answers their own sessions only. A row opens the session's page; "Abrir caja" for `cash.operate`.
 */
@Component({
  selector: 'bba-cash-sessions-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    FiltersBarComponent,
    InfoTipComponent,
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
    <bba-page-header
      [title]="(canReadAll ? 'sales.cash.sessions.title' : 'sales.cash.sessions.mine') | translate"
      [subtitle]="(canReadAll ? 'sales.cash.sessions.subtitle' : 'sales.cash.sessions.subtitleMine') | translate"
    >
      <div meta>
        @if (canReadAll && limit(); as current) {
          <span class="text-secondary" data-testid="difference-limit">{{
            'sales.cash.sessions.limit' | translate: { limit: money(current.differenceLimit) }
          }}</span>
          <bba-info-tip text="sales.cash.sessions.limitNote" [topic]="'sales.cash.sessions.limitAction' | translate" />
        }
      </div>
      <div actions>
        @if (canConfigure && limit()) {
          <bba-button
            variant="text"
            icon="edit"
            data-testid="change-limit"
            [label]="'sales.cash.sessions.limitAction' | translate"
            (clicked)="changeLimit()"
          />
        }
        @if (canOperate && ownOpen() !== null) {
          @if (ownOpen()) {
            <bba-button
              variant="filled"
              icon="point_of_sale"
              data-testid="go-desk"
              [label]="'sales.cash.sessions.goDesk' | translate"
              (clicked)="goDesk()"
            />
          } @else {
            <bba-button
              variant="filled"
              icon="point_of_sale"
              data-testid="open-session"
              [label]="'sales.cash.open.action' | translate"
              [disabled]="openLock.running()"
              (clicked)="open()"
            />
          }
        }
      </div>
    </bba-page-header>

    @if (canReadAll && reviewCount() > 0) {
      <bba-button-toggle-group
        data-testid="review-chip"
        [label]="'sales.cash.sessions.queue' | translate"
        [options]="reviewOptions()"
        [multiple]="false"
        [selected]="statusFilter() === 'EN_REVISION' ? ['EN_REVISION'] : []"
        (selectedChange)="status.setValue($event.length > 0 ? 'EN_REVISION' : null)"
      />
    }

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @if (canBranches) {
        <bba-combobox
          class="wide"
          data-testid="branch-filter"
          [label]="'sales.cash.branch' | translate"
          [control]="branch"
          [options]="branchChoices()"
        />
      }
      @if (canReadAll) {
        <bba-combobox
          class="wide"
          data-testid="cashier-filter"
          [label]="'sales.cash.cashier' | translate"
          [control]="cashier"
          [options]="cashierChoices()"
        />
      }
      <bba-select
        class="narrow"
        data-testid="status-filter"
        [label]="'sales.cash.statusLabel' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'sales.cash.sessions.anyStatus' | translate"
      />
      <bba-date-input class="date" [label]="'sales.cash.sessions.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'sales.cash.sessions.to' | translate" [control]="to" name="hasta" />
      <bba-select
        class="narrow"
        data-testid="bearer-filter"
        [label]="'sales.cash.sessions.bearer' | translate"
        [control]="bearer"
        [options]="bearerOptions"
        [emptyLabel]="'sales.cash.sessions.anyBearer' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.cash.sessions.loading' | translate" />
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
              icon="point_of_sale"
              data-testid="no-sessions"
              [title]="'sales.cash.sessions.emptyTitle' | translate"
              [body]="'sales.cash.sessions.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="cash-sessions"
            [stickyFirstColumn]="true"
            [label]="'sales.cash.sessions.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'sales.cash.number' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'sales.cash.branch' | translate }}</th>
                @if (canReadAll) {
                  <th scope="col" class="mid-col">{{ 'sales.cash.cashier' | translate }}</th>
                }
                <th class="hide-xs" bba-sort-header="openedAt" [label]="'sales.cash.openedAt' | translate"></th>
                <th scope="col">{{ 'sales.cash.statusLabel' | translate }}</th>
                <th scope="col" class="num wide-col">{{ 'sales.cash.float' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'sales.cash.expected' | translate }}</th>
                <th scope="col" class="num wide-col">{{ 'sales.cash.counted' | translate }}</th>
                <th scope="col">{{ 'sales.cash.difference' | translate }}</th>
                <th scope="col" class="wide-col">{{ 'sales.cash.closed' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (session of $any(load()).items; track session.id) {
                <tr [attr.data-id]="session.id" [attr.data-number]="session.number">
                  <th scope="row" class="cell-nowrap">
                    <a class="mono link" data-testid="session-link" [routerLink]="['/ventas/caja', session.id]" [state]="origin.from()">{{
                      session.number
                    }}</a>
                    <span class="caption text-secondary inline-sm"
                      >{{ session.branch.code }}{{ canReadAll ? ' · ' + (session.cashier.name ?? '—') : '' }}</span
                    >
                  </th>
                  <td class="hide-sm cell-nowrap" data-testid="session-branch">
                    {{ session.branch.code }}
                    @if (session.terminal; as terminal) {
                      · <span data-testid="session-terminal">{{ terminal.code }}</span>
                    }
                    <span class="sr-only">{{ session.branch.name }}</span>
                  </td>
                  @if (canReadAll) {
                    <td class="mid-col" data-testid="session-cashier">{{ session.cashier.name ?? '—' }}</td>
                  }
                  <td class="cell-nowrap hide-xs">{{ instant(session.openedAt) }}</td>
                  <td>
                    <bba-status-tag data-testid="session-status" [tone]="tone(session.status)" [label]="statusLabel(session.status)" />
                  </td>
                  <td class="num cell-nowrap wide-col" data-testid="session-float">{{ money(session.openingFloat) }}</td>
                  <td class="num cell-nowrap hide-sm" data-testid="session-expected">{{ money(session.expectedCash) }}</td>
                  <td class="num cell-nowrap wide-col" data-testid="session-counted">{{ money(session.countedCash) }}</td>
                  <td data-testid="session-difference">
                    @if (session.difference !== null && session.difference !== undefined) {
                      <bba-status-tag [tone]="differenceTone(session.difference)" [label]="differenceText(session.difference)" />
                    } @else {
                      <span class="text-secondary">—</span>
                    }
                  </td>
                  <td class="cell-nowrap wide-col">{{ session.closedAt ? instant(session.closedAt) : '—' }}</td>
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
      font-weight: var(--font-weight-regular);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .inline-sm {
      @include bp.up(md) {
        display: none;
      }
    }
    /* The cashier from lg, the float, the count and the close from xl. */
    .mid-col {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
      }
    }
    .wide-col {
      display: none;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
  `
})
export class CashSessionsPage implements OnInit {
  readonly sucursal = input<string | undefined>();
  readonly cajero = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly cargo = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PosApi);
  private readonly dim = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  /** A1/A2: who reads every session sees the cashier filter; a cashier alone reads "Mis sesiones de caja". */
  protected readonly canReadAll = this.session.can('cash.read');
  protected readonly canOperate = this.session.can('cash.operate');
  protected readonly canBranches = canLookUpDimensions((code) => this.session.can(code));
  /** UC-POS-009: who may change the company's cash-difference limit (`ADMIN`). */
  protected readonly canConfigure = this.session.can('cash.configure');
  /** UC-POS-008: the limit, for who reads or operates cash or may configure it. */
  protected readonly limit = signal<CashSettingsResponse | null>(null);
  protected readonly load = signal<Load>({ state: 'loading' });
  /** Whether the user holds an open session now (`null` until known): "Ir a mi caja" instead of "Abrir caja" while one is open. */
  protected readonly ownOpen = signal<boolean | null>(null);
  /** The sessions waiting for a review (UC-POS-001 with `status=EN_REVISION`, no total: up to one page); 0 hides the chip. */
  protected readonly reviewCount = signal(0);
  private readonly reviewMore = signal(false);
  protected readonly reviewOptions = computed(() => [
    {
      value: 'EN_REVISION',
      label: this.translate.instant('sales.cash.sessions.toReview', {
        count: `${this.reviewCount()}${this.reviewMore() ? '+' : ''}`
      }) as string
    }
  ]);
  protected readonly branchChoices = signal<ComboOption[]>([]);
  protected readonly cashierChoices = signal<ComboOption[]>([]);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly cashier = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly bearer = new FormControl<string | null>(null);
  protected readonly bearerOptions: SelectOption[] = SHORTAGE_BEARERS.map((value) => ({
    value,
    label: this.translate.instant(`sales.cash.shortageBearer.${value}`) as string
  }));
  protected readonly statusOptions: SelectOption[] = CASH_SESSION_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly branchFilter = computed(() => idFilterOf(this.sucursal()));
  protected readonly cashierFilter = computed(() => (this.canReadAll ? idFilterOf(this.cajero()) : null));
  protected readonly statusFilter = computed(() => cashStatusFilterOf(this.estado()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly bearerFilter = computed(() => bearerFilterOf(this.cargo()));
  protected readonly sort = computed(() => cashSortOf(this.orden()));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      !!(this.branchFilter() || this.cashierFilter() || this.statusFilter() || this.fromFilter() || this.toFilter() || this.bearerFilter())
  );

  constructor() {
    effect(() => {
      this.branchFilter();
      this.cashierFilter();
      this.statusFilter();
      this.fromFilter();
      this.toFilter();
      this.bearerFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  /** "Abrir caja", from the press until the session's page shows (GEN-10). */
  protected readonly openLock = new ActionLock();

  ngOnInit(): void {
    this.branch.setValue(this.branchFilter(), { emitEvent: false });
    this.cashier.setValue(this.cashierFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.bearer.setValue(this.bearerFilter(), { emitEvent: false });
    this.branch.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ sucursal: value, pagina: null }));
    this.cashier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cajero: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.bearer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cargo: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.canBranches) void this.loadBranchChoices();
    void this.loadLimit();
    if (this.canOperate) void this.loadOwnOpen();
    if (this.canReadAll) void this.loadReviewCount();
  }

  private async loadOwnOpen(): Promise<void> {
    try {
      this.ownOpen.set((await myOpenSessions(this.api)).length > 0);
    } catch {
      // Without the answer "Abrir caja" is offered; the dialog and the server decide.
      this.ownOpen.set(false);
    }
  }

  /**
   * The queue of this page's reviewer (GAP-SALES-05): how many closes wait, and "Por revisar" is chosen at once when some do and the
   * address names no filter (the choice is in the URL, so the reviewer can leave it).
   */
  private async loadReviewCount(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listCashSessions({ query: { status: ['EN_REVISION'], size: SIZE } }));
      this.reviewCount.set(answer.items.length);
      this.reviewMore.set(answer.page.hasNext);
      if (answer.items.length > 0 && !this.filtered() && this.pagina() === undefined && this.orden() === undefined) {
        this.status.setValue('EN_REVISION');
      }
    } catch {
      // No chip without the answer; the status filter still finds them.
    }
  }

  protected tone(status: CashSessionResponse['status']) {
    return CASH_SESSION_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    const key = `sales.cash.status.${status}`;
    const text = this.translate.instant(key) as string;
    return text === key ? status : text;
  }

  protected differenceTone(difference: number) {
    return DIFFERENCE_TONE[differenceKind(difference)];
  }

  protected differenceText(difference: number): string {
    return this.translate.instant(`sales.cash.differenceKind.${differenceKind(difference)}`, {
      amount: formatMoney(Math.abs(difference))
    }) as string;
  }

  protected money(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_CASH_SESSION_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.branch, this.cashier, this.status, this.bearer]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ sucursal: null, cajero: null, estado: null, desde: null, hasta: null, cargo: null, pagina: null });
  }

  protected goDesk(): void {
    void this.router.navigate(['/ventas/caja']);
  }

  protected async open(): Promise<void> {
    await runFromTrigger(this.openLock, async () => {
      const opened = await firstValueFrom(
        this.dialog.open<OpenSessionDialog, null, CashSessionResponse>(OpenSessionDialog, { ...dialogSize('sm'), data: null }).afterClosed()
      );
      if (!opened) return;
      this.toast.success('sales.cash.open.done', { number: opened.number, float: formatMoney(opened.openingFloat) });
      await this.router.navigate(['/ventas/caja', opened.id]);
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every active branch (a session names one); a failure leaves the filter empty. */
  private async loadBranchChoices(): Promise<void> {
    try {
      this.branchChoices.set([...(await loadDimensionOptions(this.dim)).branches]);
    } catch (error) {
      // A refused or failed lookup is said, never read as \"no branches\" (BR-AUTH-017).
      this.branchChoices.set([]);
      this.toast.error(errorKey(toApiError(error).code));
    }
  }

  /** UC-POS-008; a failure hides the limit (the closes still apply it on the server). */
  private async loadLimit(): Promise<void> {
    try {
      this.limit.set(await firstValueFrom(this.api.getCashSettings()));
    } catch {
      this.limit.set(null);
    }
  }

  /** UC-POS-009: the limit's dialog; it saves with the version it read, and a conflict reloads it there. */
  protected async changeLimit(): Promise<void> {
    const current = this.limit();
    if (!current) return;
    const result = await firstValueFrom(
      this.dialog
        .open<LimitDialog, CashSettingsResponse, LimitDialogResult>(LimitDialog, { ...dialogSize('sm'), data: current })
        .afterClosed()
    );
    if (!result) return;
    this.limit.set(result.saved);
    this.toast.success('sales.cash.sessions.limitSaved', { limit: formatMoney(result.saved.differenceLimit) });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = cashSessionListQuery(
        {
          sucursal: this.sucursal(),
          cajero: this.canReadAll ? this.cajero() : undefined,
          estado: this.estado(),
          desde: this.desde(),
          hasta: this.hasta(),
          cargo: this.cargo(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.listCashSessions({ query }));
      if (generation !== this.generation) return;
      this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
      // P15 (7d fix round): the cashiers of the company's sessions, for who reads them all; no `user.read` needed.
      if (answer.cashiers) {
        this.cashierChoices.set(answer.cashiers.map((person) => ({ value: person.id, label: person.name ?? '—' })));
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
