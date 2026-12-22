import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { BankAccountResponse, BankMovementResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_MOVEMENT_SORT,
  MOVEMENT_KINDS,
  MOVEMENT_STATUSES,
  MOVEMENT_TONE,
  type MovementStatus,
  accountFilterOf,
  dateFilterOf,
  kindFilterOf,
  movementListQuery,
  movementPageOf,
  movementSortOf,
  sideOf,
  statusFilterOf
} from '../movement-rules';
import { MovementDialog, type MovementDialogData } from './movement-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: BankMovementResponse[]; hasNext: boolean };

const SIZE = 50;
const ACCOUNTS_PAGE = 200;

/**
 * "Movimientos bancarios" (UC-TRE-005): the movements of the company's bank accounts, newest first, filtered by bank account, kind,
 * state and dates, sortable by date and amount; all in the URL (`?cuenta=&tipo=&estado=&desde=&hasta=&orden=&pagina=`). The amount
 * goes under "Entrada" or "Salida" for the account shown (`sideOf`). No total: pages say only whether there is a next one.
 * "Registrar movimiento" for who holds `bank_movement.create` (UC-TRE-007); a row opens the movement (UC-TRE-006).
 */
@Component({
  selector: 'bba-movements-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    FiltersBarComponent,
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
    <bba-page-header [title]="'treasury.movements.title' | translate" [subtitle]="'treasury.movements.subtitle' | translate">
      <div actions>
        @if (canRecord) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="record-movement"
            [label]="'treasury.movements.record' | translate"
            [disabled]="acting.running()"
            (clicked)="record()"
          />
        }
      </div>
    </bba-page-header>

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="account"
        data-testid="account-filter"
        [label]="'treasury.movements.bankAccount' | translate"
        [control]="account"
        [options]="accountOptions()"
        [emptyLabel]="'treasury.movements.allAccounts' | translate"
      />
      <bba-select
        class="kind"
        [label]="'treasury.movements.kind' | translate"
        [control]="kind"
        [options]="kindOptions"
        [emptyLabel]="'treasury.movements.allKinds' | translate"
      />
      <bba-select
        class="status"
        [label]="'treasury.movements.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'treasury.movements.allStatuses' | translate"
      />
      <bba-date-input class="date" [label]="'treasury.movements.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'treasury.movements.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.movements.loading' | translate" />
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
              icon="payments"
              [title]="'treasury.movements.emptyTitle' | translate"
              [body]="(canRecord ? 'treasury.movements.emptyBody' : 'treasury.movements.emptyBodyReader') | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="movements"
            [stickyFirstColumn]="true"
            [label]="'treasury.movements.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="date" [label]="'treasury.movement.date' | translate"></th>
                <th scope="col">{{ 'treasury.movement.bankAccount' | translate }}</th>
                <th scope="col" class="kind-col">{{ 'treasury.movement.kind' | translate }}</th>
                <th scope="col">{{ 'treasury.movement.reference' | translate }}</th>
                <th scope="col" class="concept">{{ 'treasury.movement.concept' | translate }}</th>
                <!-- Both columns hold the amount (UC-TRE-005): either header sorts by it. -->
                <th class="num" bba-sort-header="amount" [label]="'treasury.movements.in' | translate"></th>
                <th class="num" bba-sort-header="amount" [label]="'treasury.movements.out' | translate"></th>
                <th scope="col">{{ 'treasury.movement.status' | translate }}</th>
                <th scope="col" class="entry">{{ 'treasury.movement.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (movement of $any(load()).items; track movement.id) {
                <tr [attr.data-id]="movement.id" [attr.data-reference]="movement.bankReference">
                  <th scope="row" class="cell-nowrap">{{ date(movement.date) }}</th>
                  <td>
                    <span class="account-name">{{ movement.bankAccount.name }}</span>
                    @if (movement.destinationBankAccount; as destination) {
                      <span class="caption text-secondary"
                        ><span aria-hidden="true">→ </span><span class="sr-only">{{ 'treasury.movement.to' | translate }} </span
                        >{{ destination.name }}</span
                      >
                    }
                  </td>
                  <td class="kind-col">{{ kindLabel(movement.kind) }}</td>
                  <td>
                    <a
                      class="mono link cell-nowrap"
                      data-testid="movement-link"
                      [routerLink]="['/tesoreria/movimientos', movement.id]"
                      [state]="origin.from()"
                      >{{ movement.bankReference }}</a
                    >
                    <!-- From sm to xl the concept goes under the reference, so the row fits beside the menu; on a phone it is on the movement's page. -->
                    <span class="caption text-secondary concept-inline">{{ movement.concept }}</span>
                  </td>
                  <td class="concept">{{ movement.concept }}</td>
                  <td class="num cell-nowrap" data-testid="amount-in">
                    {{ side(movement) === 'in' ? money(movement.amount) : '' }}
                  </td>
                  <td class="num cell-nowrap" data-testid="amount-out">
                    {{ side(movement) === 'out' ? money(movement.amount) : '' }}
                  </td>
                  <td>
                    <bba-status-tag data-testid="movement-status" [tone]="tone(movement.status)" [label]="statusLabel(movement.status)" />
                  </td>
                  <td class="entry mono cell-nowrap" data-testid="movement-entry">
                    @if (canJournal) {
                      <a class="link" [routerLink]="['/contabilidad/partidas', movement.entry.id]" [state]="origin.from()">{{
                        movement.entry.number
                      }}</a>
                    } @else {
                      {{ movement.entry.number }}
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
    .account {
      flex: 1 1 16rem;
    }
    .kind,
    .status {
      flex: 0 0 13rem;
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
    .account-name {
      display: block;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .concept {
      display: none;
      min-width: 10rem;
      @include bp.up(xl) {
        display: table-cell;
      }
    }
    .concept-inline {
      max-width: 14rem;
      @include bp.down(xs) {
        display: none;
      }
      @include bp.up(xl) {
        display: none;
      }
    }
    .kind-col,
    .entry {
      @include bp.down(xs) {
        display: none;
      }
    }
  `
})
export class MovementsPage implements OnInit {
  protected readonly acting = new ActionLock();
  readonly cuenta = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly canRecord = this.session.can('bank_movement.create');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly origin = inject(OriginNav);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly kindOptions: SelectOption[] = MOVEMENT_KINDS.map((value) => ({ value, label: this.kindLabel(value) }));
  protected readonly statusOptions: SelectOption[] = MOVEMENT_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly accountFilter = computed(() => accountFilterOf(this.cuenta()));
  protected readonly kindFilter = computed(() => kindFilterOf(this.tipo()));
  protected readonly statusFilter = computed(() => statusFilterOf(this.estado()));
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly sort = computed(() => movementSortOf(this.orden()));
  protected readonly page = computed(() => movementPageOf(this.pagina()));
  protected readonly filtered = computed(
    () => !!(this.accountFilter() || this.kindFilter() || this.statusFilter() || this.fromFilter() || this.toFilter())
  );

  constructor() {
    effect(() => {
      this.accountFilter();
      this.kindFilter();
      this.statusFilter();
      this.fromFilter();
      this.toFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    void this.loadAccounts();
  }

  protected side(movement: BankMovementResponse): 'in' | 'out' {
    return sideOf(movement, this.accountFilter());
  }

  protected tone(status: MovementStatus) {
    return MOVEMENT_TONE[status] ?? 'neutral';
  }

  protected kindLabel(kind: string): string {
    return this.label(`movementKind.${kind}`, kind);
  }

  protected statusLabel(status: string): string {
    return this.label(`movementStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** A date reaches the URL only when it is complete and real, or when the box is emptied. */
  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_MOVEMENT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.account.setValue(null, { emitEvent: false });
    this.kind.setValue(null, { emitEvent: false });
    this.status.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ cuenta: null, tipo: null, estado: null, desde: null, hasta: null, pagina: null });
  }

  /** UC-TRE-007: prefilled with the account the list is filtered by; the new movement opens on its page. */
  protected record(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<MovementDialog, MovementDialogData, BankMovementResponse>(MovementDialog, {
            ...dialogSize('md'),
            data: { bankAccountId: this.accountFilter() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.movementDialog.recorded', { number: saved.entry.number });
      await this.router.navigate(['/tesoreria/movimientos', saved.id]);
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every bank account, inactive ones too (their movements stay listed), for the filter; a failure leaves the filter empty. */
  private async loadAccounts(): Promise<void> {
    try {
      const accounts: BankAccountResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.api.listBankAccounts({ query: { page, size: ACCOUNTS_PAGE } }));
        accounts.push(...answer.items);
        if (!answer.page.hasNext) break;
      }
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: account.name })));
    } catch {
      this.accountOptions.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listBankMovements({
          query: movementListQuery(
            {
              cuenta: this.cuenta(),
              tipo: this.tipo(),
              estado: this.estado(),
              desde: this.desde(),
              hasta: this.hasta(),
              orden: this.orden(),
              pagina: this.pagina()
            },
            SIZE
          )
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `treasury.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
