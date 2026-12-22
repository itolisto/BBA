import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { ExpenseReportResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  formatDate,
  formatMoney,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ToggleOption
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';
import {
  DEFAULT_EXPENSE_REPORT_SORT,
  EXPENSE_REPORT_SORTS,
  EXPENSE_REPORT_STATUSES,
  EXPENSE_REPORT_TONE,
  type ExpenseReportStatus,
  expenseReportListQuery
} from './expense-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ExpenseReportResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Liquidaciones de gastos" (UC-PAY-041): the expense reports that settle employee advances, newest date first. Status chips (a user
 * who approves lands on "Pendiente de aprobación"), a search of the GAS number, the dates and an advance (`?anticipo=`), sortable by
 * date, number and total, all in the URL (`?estado=&anticipo=&desde=&hasta=&q=&orden=&pagina=`; `estado=todos` for every status).
 * A row opens the report; "Nueva liquidación" for who holds `expense_report.create`.
 */
@Component({
  selector: 'bba-expense-reports-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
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
    <bba-page-header
      [title]="'purchasing.expenseReports.title' | translate"
      [subtitle]="'purchasing.expenseReports.subtitle' | translate"
    />

    <bba-button-toggle-group
      data-testid="expense-report-status-chips"
      [label]="'purchasing.expenseReports.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="expense-report-search"
          [label]="'purchasing.expenseReports.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.expenseReports.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.expenseReports.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.expenseReports.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (onlyDefaultChip()) {
            <bba-empty-state data-testid="empty-pending" icon="task_alt" [title]="'purchasing.expenseReports.nonePending' | translate">
              <bba-button variant="text" data-testid="show-all" [label]="'purchasing.showAll' | translate" (clicked)="showAll()" />
            </bba-empty-state>
          } @else if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="receipt_long"
              [title]="'purchasing.expenseReports.emptyTitle' | translate"
              [body]="'purchasing.expenseReports.emptyBody' | translate"
            >
              <a
                class="link"
                data-testid="to-employee-advances"
                [routerLink]="['/compras/anticipos-empleados']"
                [queryParams]="{ estado: 'PAGADO' }"
                [state]="origin.from()"
                >{{ 'purchasing.expenseReports.toAdvances' | translate }}</a
              >
            </bba-empty-state>
          }
        } @else {
          <bba-table
            data-testid="expense-reports"
            [label]="'purchasing.expenseReports.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="reportDate" [label]="'purchasing.expenseReport.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.expenseReport.number' | translate"></th>
                <th scope="col">{{ 'purchasing.expenseReport.employee' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.expenseReport.advance' | translate }}</th>
                <th class="num" bba-sort-header="total" [label]="'purchasing.expenseReport.total' | translate"></th>
                <th scope="col">{{ 'purchasing.expenseReport.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (report of $any(load()).items; track report.id) {
                <tr [attr.data-id]="report.id" [attr.data-number]="report.number">
                  <td class="cell-nowrap hide-xs">{{ date(report.reportDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="expense-report-link"
                      [routerLink]="['/compras/liquidaciones', report.id]"
                      [state]="origin.from()"
                      >{{ report.number }}</a
                    >
                  </th>
                  <td>{{ report.advance?.employee?.name ?? report.fund?.name }}</td>
                  <td class="mono hide-xs">{{ report.advance?.number ?? ('purchasing.expenseReports.pettyCash' | translate) }}</td>
                  <td class="num cell-nowrap" data-testid="expense-report-total">{{ money(report.total) }}</td>
                  <td>
                    <bba-status-tag data-testid="expense-report-status" [tone]="tone(report.status)" [label]="statusLabel(report.status)" />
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
export class ExpenseReportsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly anticipo = input<string | undefined>();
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
  private readonly session = inject(SessionStore);

  /** UC-PAY-041's reader who approves lands on the reports waiting for it. */
  private readonly approver = this.session.can('expense_report.approve');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = EXPENSE_REPORT_STATUSES.map((value) => ({
    value,
    label: this.label(`expenseReportStatus.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    anticipo: this.anticipo(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  /** No `estado` in the URL: an approver sees the pending reports, anyone else every status; `todos` is every status on purpose. */
  protected readonly statusFilter = computed<ExpenseReportStatus[]>(() => {
    const estado = this.estado();
    if (estado === undefined) return this.approver ? ['PENDIENTE_APROBACION'] : [];
    return statusesOf(EXPENSE_REPORT_STATUSES, estado);
  });
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (EXPENSE_REPORT_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_EXPENSE_REPORT_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  /** Every filter but the status chip. */
  protected readonly otherFilters = computed(
    () => !!(idFilterOf(this.anticipo()) || dateFilterOf(this.desde()) || dateFilterOf(this.hasta()) || this.qFilter())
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
    this.from.setValue(dateFilterOf(this.desde()) ?? '', { emitEvent: false });
    this.to.setValue(dateFilterOf(this.hasta()) ?? '', { emitEvent: false });
    this.from.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('desde', value));
    this.to.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => this.dateChanged('hasta', value));
  }

  protected tone(status: ExpenseReportStatus) {
    return EXPENSE_REPORT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`expenseReportStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** No chip on means every status; an approver's "every status" is written down, or the page would land on the pending ones again. */
  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = EXPENSE_REPORT_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : this.approver ? 'todos' : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: searchOf(text) });
  }

  private filterBy(params: Record<string, string | null>): void {
    const statuses = this.statusFilter();
    const estado = statuses.length > 0 ? statuses.join(',') : this.approver ? 'todos' : null;
    this.navigate({ ...params, estado, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_EXPENSE_REPORT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** "Ver todos": clears the default chip, every status. */
  protected showAll(): void {
    this.navigate({ estado: 'todos', pagina: null });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: this.approver ? 'todos' : null, anticipo: null, desde: null, hasta: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = expenseReportListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listExpenseReports({ query }));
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
