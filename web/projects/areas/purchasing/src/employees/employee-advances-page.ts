import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { EmployeeAdvanceResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  DateInputComponent,
  dialogSize,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  formatDate,
  formatMoney,
  InfoTipComponent,
  PageHeaderComponent,
  SearchComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  type ToggleOption
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';
import { EmployeeAdvanceDialog } from './employee-advance-dialog';
import {
  DEFAULT_EMPLOYEE_ADVANCE_SORT,
  EMPLOYEE_ADVANCE_SORTS,
  EMPLOYEE_ADVANCE_STATUSES,
  EMPLOYEE_ADVANCE_TONE,
  type EmployeeAdvanceStatus,
  employeeAdvanceListQuery
} from './expense-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: EmployeeAdvanceResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Anticipos a empleados" (UC-PAY-068): the advances to employees, newest date first. Status chips (who can pay lands on "Pendiente
 * de pago"), a search of the ANT number, the purpose or the employee, the dates, sortable by date, number and amount, all in the URL
 * (`?estado=&empleado=&desde=&hasta=&q=&orden=&pagina=`; `estado=todos` for every status). A row opens the advance's page, from which
 * it is paid (UC-PAY-060) and settled (UC-PAY-043); "Nuevo anticipo a empleado" (UC-PAY-047) for who holds `advance.create`.
 */
@Component({
  selector: 'bba-employee-advances-page',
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
    TranslatePipe,
    InfoTipComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'purchasing.employeeAdvances.title' | translate"
      [subtitle]="'purchasing.employeeAdvances.subtitle' | translate"
    >
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-employee-advance"
            [label]="'purchasing.employeeAdvances.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="employee-advance-status-chips"
      [label]="'purchasing.employeeAdvances.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="employee-advance-search"
          [label]="'purchasing.employeeAdvances.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.employeeAdvances.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.employeeAdvances.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.employeeAdvances.loading' | translate" />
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
              icon="savings"
              [title]="'purchasing.employeeAdvances.emptyTitle' | translate"
              [body]="'purchasing.employeeAdvances.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="employee-advances"
            [label]="'purchasing.employeeAdvances.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="advanceDate" [label]="'purchasing.employeeAdvance.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.employeeAdvance.number' | translate"></th>
                <th scope="col">{{ 'purchasing.employeeAdvance.employee' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.employeeAdvance.purpose' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'purchasing.employeeAdvance.amount' | translate"></th>
                <th class="num hide-xs" scope="col">
                  {{ 'purchasing.employeeAdvance.balance' | translate
                  }}<bba-info-tip text="purchasing.employeeAdvance.balanceTip" [topic]="'purchasing.employeeAdvance.balance' | translate" />
                </th>
                <th scope="col">{{ 'purchasing.employeeAdvance.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (advance of $any(load()).items; track advance.id) {
                <tr [attr.data-id]="advance.id" [attr.data-number]="advance.number">
                  <td class="cell-nowrap hide-xs">{{ date(advance.advanceDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="employee-advance-link"
                      [routerLink]="['/compras/anticipos-empleados', advance.id]"
                      [state]="origin.from()"
                      >{{ advance.number }}</a
                    >
                  </th>
                  <td>{{ advance.employee.name }}</td>
                  <td class="hide-xs">
                    {{ advance.purpose }}
                    @if (advance.kind === 'SUELDO') {
                      <bba-status-tag
                        data-testid="employee-advance-kind"
                        tone="accent"
                        [label]="'purchasing.employeeAdvances.salaryKind' | translate"
                      />
                    }
                  </td>
                  <td class="num cell-nowrap" data-testid="employee-advance-amount">{{ money(advance.amount) }}</td>
                  <td class="num cell-nowrap hide-xs">
                    {{ advance.status === 'PENDIENTE_PAGO' ? ('purchasing.employeeAdvance.toPay' | translate) : money(advance.balance) }}
                  </td>
                  <td>
                    <bba-status-tag
                      data-testid="employee-advance-status"
                      [tone]="tone(advance.status)"
                      [label]="statusLabel(advance.status)"
                    />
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
export class EmployeeAdvancesPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly empleado = input<string | undefined>();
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
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);

  protected readonly canCreate = this.session.can('advance.create');
  /** Who prepares payments lands on the advances waiting for one. */
  private readonly payer = this.session.can('payment.prepare');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = EMPLOYEE_ADVANCE_STATUSES.map((value) => ({
    value,
    label: this.label(`advanceStatus.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    empleado: this.empleado(),
    desde: this.desde(),
    hasta: this.hasta(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  /** No `estado` in the URL: a payer sees the advances waiting for payment, anyone else every status; `todos` is every status on purpose. */
  protected readonly statusFilter = computed<EmployeeAdvanceStatus[]>(() => {
    const estado = this.estado();
    if (estado === undefined) return this.payer ? ['PENDIENTE_PAGO'] : [];
    return statusesOf(EMPLOYEE_ADVANCE_STATUSES, estado);
  });
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (EMPLOYEE_ADVANCE_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_EMPLOYEE_ADVANCE_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      !!(idFilterOf(this.empleado()) || dateFilterOf(this.desde()) || dateFilterOf(this.hasta()) || this.qFilter())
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

  protected tone(status: EmployeeAdvanceStatus) {
    return EMPLOYEE_ADVANCE_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`advanceStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** UC-PAY-047: the dialog records the advance and its page opens. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<EmployeeAdvanceDialog, unknown, EmployeeAdvanceResponse>(EmployeeAdvanceDialog, {
          ...dialogSize('md'),
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('purchasing.employeeAdvanceDialog.done', { number: saved.number });
    void this.origin.open(this.router.createUrlTree(['/compras/anticipos-empleados', saved.id]));
  }

  /** No chip on means every status; a payer's "every status" is written down, or the page would land on the waiting ones again. */
  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = EMPLOYEE_ADVANCE_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : this.payer ? 'todos' : null, pagina: null });
  }

  protected search(text: string): void {
    this.filterBy({ q: searchOf(text) });
  }

  private filterBy(params: Record<string, string | null>): void {
    const statuses = this.statusFilter();
    const estado = statuses.length > 0 ? statuses.join(',') : this.payer ? 'todos' : null;
    this.navigate({ ...params, estado, pagina: null });
  }

  private dateChanged(name: 'desde' | 'hasta', value: string): void {
    if (value === '' || dateFilterOf(value)) this.filterBy({ [name]: value === '' ? null : value });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_EMPLOYEE_ADVANCE_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: this.payer ? 'todos' : null, empleado: null, desde: null, hasta: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = employeeAdvanceListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listEmployeeAdvances({ query }));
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
