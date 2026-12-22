import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { TrayRow } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { TreApi } from '@bba/api/tre';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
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
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  TRAY_KINDS,
  TRAY_KIND_CODE,
  TRAY_STATUSES,
  TRAY_TONE,
  type TrayStatus,
  listFilterOf,
  trayLink,
  trayQuery
} from '../cash-flow-plan-rules';
import { dateFilterOf, idFilterOf, pageOf } from '../reconciliation-rules';
import { areaLabel, loadAllBankAccounts } from '../reconciliation/shared';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: TrayRow[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Bandeja de Tesorería" (UC-REP-025, slice 14g): every payment and collection of a range, the current month by default, newest first,
 * each kind only for who reads its document (BR-TRE-025), by kind, bank account and state, all in the URL
 * (`?desde=&hasta=&tipo=&cuenta=&estado=&orden=&pagina=`): date, kind, number (a link to its document's page), party, bank account,
 * direction, amount and state. Read only: each document is recorded on its own page.
 */
@Component({
  selector: 'bba-tray-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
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
    <bba-page-header [title]="'treasury.tray.title' | translate" [subtitle]="'treasury.tray.subtitle' | translate" />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      <bba-select
        class="wide"
        [label]="'treasury.tray.kind' | translate"
        [control]="kind"
        [options]="kindOptions()"
        [emptyLabel]="'treasury.tray.allKinds' | translate"
      />
      <bba-select
        class="wide"
        [label]="'treasury.tray.bankAccount' | translate"
        [control]="account"
        [options]="accountOptions()"
        [emptyLabel]="'treasury.statements.allAccounts' | translate"
      />
      <bba-select
        class="narrow"
        [label]="'treasury.tray.status' | translate"
        [control]="status"
        [options]="statusOptions"
        [emptyLabel]="'treasury.movements.allStatuses' | translate"
      />
      <bba-date-input class="date" [label]="'treasury.movements.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'treasury.movements.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.tray.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state icon="inbox" [title]="'treasury.tray.emptyTitle' | translate" [body]="'treasury.tray.emptyBody' | translate" />
          }
        } @else {
          <bba-table
            data-testid="tray"
            [label]="'treasury.tray.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="date" [label]="'treasury.tray.date' | translate"></th>
                <th scope="col">{{ 'treasury.tray.document' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'treasury.tray.party' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'treasury.tray.bankAccount' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'treasury.tray.direction' | translate }}</th>
                <th scope="col" class="num">{{ 'treasury.tray.amount' | translate }}</th>
                <th scope="col">{{ 'treasury.tray.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of $any(load()).items; track row.kind + row.id) {
                <tr [attr.data-kind]="row.kind" [attr.data-id]="row.id">
                  <th scope="row" class="cell-nowrap">{{ date(row.date) }}</th>
                  <td>
                    <span class="caption">{{ kindLabel(row.kind) }}</span>
                    @if (link(row); as target) {
                      <a class="mono link cell-nowrap" data-testid="tray-link" [routerLink]="target" [state]="origin.from()">{{
                        row.number
                      }}</a>
                    } @else {
                      <span class="mono cell-nowrap">{{ row.number }}</span>
                    }
                  </td>
                  <td class="hide-xs">{{ row.party ?? '—' }}</td>
                  <td class="hide-sm">{{ row.bankAccount?.name ?? ('treasury.tray.cash' | translate) }}</td>
                  <td class="hide-xs">{{ directionLabel(row.direction) }}</td>
                  <td class="num cell-nowrap" data-testid="tray-amount" [class.out]="row.direction === 'SALIDA'">
                    {{ row.direction === 'SALIDA' ? '−' : '' }}{{ money(row.amount) }}
                  </td>
                  <td>
                    <bba-status-tag data-testid="tray-status" [tone]="tone(row.status)" [label]="statusLabel(row.status)" />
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
    .wide {
      flex: 1 1 14rem;
    }
    .narrow {
      flex: 0 0 11rem;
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
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class TrayPage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly tipo = input<string | undefined>();
  readonly cuenta = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly tre = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly accountOptions = signal<SelectOption[]>([]);
  protected readonly kind = new FormControl<string | null>(null);
  protected readonly account = new FormControl<string | null>(null);
  protected readonly status = new FormControl<string | null>(null);
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly kindOptions = computed<SelectOption[]>(() =>
    TRAY_KINDS.filter((kind) => this.session.can(TRAY_KIND_CODE[kind])).map((value) => ({ value, label: this.kindLabel(value) }))
  );
  protected readonly statusOptions: SelectOption[] = TRAY_STATUSES.map((value) => ({ value, label: this.statusLabel(value) }));
  private generation = 0;

  protected readonly kindFilter = computed(() => listFilterOf(this.tipo(), TRAY_KINDS)[0] ?? null);
  protected readonly accountFilter = computed(() => idFilterOf(this.cuenta()));
  protected readonly statusFilter = computed(() => listFilterOf(this.estado(), TRAY_STATUSES)[0] ?? null);
  protected readonly fromFilter = computed(() => dateFilterOf(this.desde()));
  protected readonly toFilter = computed(() => dateFilterOf(this.hasta()));
  protected readonly sort = computed(() => (this.orden() === 'date' ? 'date' : '-date'));
  protected readonly page = computed(() => pageOf(this.pagina()));
  protected readonly filtered = computed(
    () => !!(this.kindFilter() || this.accountFilter() || this.statusFilter() || this.fromFilter() || this.toFilter())
  );

  constructor() {
    effect(() => {
      this.kindFilter();
      this.accountFilter();
      this.statusFilter();
      this.fromFilter();
      this.toFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.kind.setValue(this.kindFilter(), { emitEvent: false });
    this.account.setValue(this.accountFilter(), { emitEvent: false });
    this.status.setValue(this.statusFilter(), { emitEvent: false });
    this.from.setValue(this.fromFilter() ?? '', { emitEvent: false });
    this.to.setValue(this.toFilter() ?? '', { emitEvent: false });
    this.kind.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ tipo: value, pagina: null }));
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cuenta: value, pagina: null }));
    this.status.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ estado: value, pagina: null }));
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
    if (this.session.can('bank.read')) void this.loadAccounts();
  }

  protected link(row: TrayRow): string[] | null {
    return trayLink(row.kind, row.linkId);
  }

  protected tone(status: string) {
    return TRAY_TONE[status as TrayStatus] ?? 'neutral';
  }

  protected kindLabel(kind: string): string {
    return areaLabel(this.translate, `trayKind.${kind}`, kind);
  }

  protected statusLabel(status: string): string {
    return areaLabel(this.translate, `trayStatus.${status}`, status);
  }

  protected directionLabel(direction: string): string {
    return areaLabel(this.translate, `trayDirection.${direction}`, direction);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.navigate({ [name]: value === '' ? null : value, pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === '-date' ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    for (const control of [this.kind, this.account, this.status]) control.setValue(null, { emitEvent: false });
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.navigate({ tipo: null, cuenta: null, estado: null, desde: null, hasta: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private async loadAccounts(): Promise<void> {
    try {
      const accounts = await loadAllBankAccounts(this.tre);
      this.accountOptions.set(accounts.map((account) => ({ value: account.id, label: account.name })));
    } catch {
      this.accountOptions.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = trayQuery(
        {
          desde: this.desde(),
          hasta: this.hasta(),
          tipo: this.tipo(),
          cuenta: this.cuenta(),
          estado: this.estado(),
          orden: this.orden(),
          pagina: this.pagina()
        },
        SIZE
      );
      const answer = await firstValueFrom(this.api.getTreasuryTray({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
