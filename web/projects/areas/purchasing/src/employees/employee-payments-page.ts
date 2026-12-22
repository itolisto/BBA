import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { EmployeePaymentResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ReasonComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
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
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';
import {
  DEFAULT_EMPLOYEE_PAYMENT_SORT,
  EMPLOYEE_PAYMENT_SORTS,
  EMPLOYEE_PAYMENT_STATUSES,
  EMPLOYEE_PAYMENT_TONE,
  type EmployeePaymentStatus,
  employeePaymentListQuery
} from './expense-rules';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: EmployeePaymentResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Pagos a empleados" (UC-PAY-069): the payments that pay employee advances and restore petty-cash funds, newest date first. Status
 * chips (who approves lands on "Pendiente de aprobación"), a search of the PAG number, the reference or the employee, the dates,
 * sortable by date, number and amount, all in the URL (`?estado=&empleado=&desde=&hasta=&q=&orden=&pagina=`; `estado=todos` for
 * every status). A row opens the payment's page, where another person approves it (UC-PAY-062).
 */
@Component({
  selector: 'bba-employee-payments-page',
  imports: [
    ReasonComponent,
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
      [title]="'purchasing.employeePayments.title' | translate"
      [subtitle]="'purchasing.employeePayments.subtitle' | translate"
    >
      @if (canSalaryAdvance) {
        <div actions>
          <bba-button
            variant="outlined"
            icon="payments"
            data-testid="salary-advance"
            [label]="'purchasing.employeePayments.salaryAdvance' | translate"
            (clicked)="newSalaryAdvance()"
          />
        </div>
      }
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="employee-payment-status-chips"
      [label]="'purchasing.employeePayments.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="employee-payment-search"
          [label]="'purchasing.employeePayments.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      <bba-date-input class="date" [label]="'purchasing.employeePayments.from' | translate" [control]="from" name="desde" />
      <bba-date-input class="date" [label]="'purchasing.employeePayments.to' | translate" [control]="to" name="hasta" />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.employeePayments.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          @if (onlyDefaultChip()) {
            <bba-empty-state data-testid="empty-pending" icon="task_alt" [title]="'purchasing.employeePayments.nonePending' | translate">
              <bba-button variant="text" data-testid="show-all" [label]="'purchasing.showAll' | translate" (clicked)="showAll()" />
            </bba-empty-state>
          } @else if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="paid"
              [title]="'purchasing.employeePayments.emptyTitle' | translate"
              [body]="'purchasing.employeePayments.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="employee-payments"
            [label]="'purchasing.employeePayments.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th class="hide-xs" bba-sort-header="paymentDate" [label]="'purchasing.employeePayment.date' | translate"></th>
                <th bba-sort-header="number" [label]="'purchasing.employeePayment.number' | translate"></th>
                <th scope="col">{{ 'purchasing.employeePayment.employee' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.employeePayments.concept' | translate }}</th>
                <th class="num" bba-sort-header="bankAmount" [label]="'purchasing.employeePayment.bankAmount' | translate"></th>
                <th scope="col">{{ 'purchasing.employeePayment.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (payment of $any(load()).items; track payment.id) {
                <tr [attr.data-id]="payment.id" [attr.data-number]="payment.number">
                  <td class="cell-nowrap hide-xs">{{ date(payment.paymentDate) }}</td>
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="mono link"
                      data-testid="employee-payment-link"
                      [routerLink]="['/compras/pagos-empleados', payment.id]"
                      [state]="origin.from()"
                      >{{ payment.number }}</a
                    >
                  </th>
                  <td>{{ payment.employee.name }}</td>
                  <td class="hide-xs">{{ concept(payment) }}</td>
                  <td class="num cell-nowrap" data-testid="employee-payment-amount">{{ money(payment.bankAmount) }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="employee-payment-status"
                      [tone]="tone(payment.status)"
                      [label]="statusLabel(payment.status)"
                    />
                    @if (payment.barred; as bar) {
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
    .date {
      flex: 0 0 10rem;
      @include bp.down(xs) {
        flex: 1 1 8rem;
      }
    }
  `
})
export class EmployeePaymentsPage implements OnInit {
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

  /** Who approves lands on the payments waiting for it. */
  private readonly approver = this.session.can('payment.approve');
  /** UC-PAY-071: "Anticipo de sueldo" starts a salary advance and its payment (BR-PAY-053). */
  protected readonly canSalaryAdvance = this.session.can('payment.prepare');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly from = new FormControl('', { nonNullable: true });
  protected readonly to = new FormControl('', { nonNullable: true });
  protected readonly searchKey = signal(0);
  protected readonly statusOptions: ToggleOption[] = EMPLOYEE_PAYMENT_STATUSES.map((value) => ({
    value,
    label: this.label(`paymentStatus.${value}`, value)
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
  protected readonly statusFilter = computed<EmployeePaymentStatus[]>(() => {
    const estado = this.estado();
    if (estado === undefined) return this.approver ? ['PENDIENTE_APROBACION'] : [];
    return statusesOf(EMPLOYEE_PAYMENT_STATUSES, estado);
  });
  protected readonly qFilter = computed(() => searchOf(this.q()));
  protected readonly sort = computed(() =>
    (EMPLOYEE_PAYMENT_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_EMPLOYEE_PAYMENT_SORT
  );
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  /** Every filter but the status chip. */
  protected readonly otherFilters = computed(
    () => !!(idFilterOf(this.empleado()) || dateFilterOf(this.desde()) || dateFilterOf(this.hasta()) || this.qFilter())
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

  protected tone(status: EmployeePaymentStatus) {
    return EMPLOYEE_PAYMENT_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`paymentStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  /** What the payment pays: its advances' numbers and the funds it restores. */
  protected concept(payment: EmployeePaymentResponse): string {
    return [...payment.advances.map((advance) => advance.number), ...payment.funds.map((fund) => fund.name)].join(', ');
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = EMPLOYEE_PAYMENT_STATUSES.filter((status) => statuses.includes(status));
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
    this.navigate({ orden: sort === DEFAULT_EMPLOYEE_PAYMENT_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected newSalaryAdvance(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos-empleados/anticipo-sueldo']));
  }

  /** "Ver todos": clears the default chip, every status. */
  protected showAll(): void {
    this.navigate({ estado: 'todos', pagina: null });
  }

  protected clearFilters(): void {
    this.from.setValue('', { emitEvent: false });
    this.to.setValue('', { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: this.approver ? 'todos' : null, empleado: null, desde: null, hasta: null, q: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = employeePaymentListQuery({ ...this.url(), estado: this.statusFilter().join(',') }, SIZE);
      const answer = await firstValueFrom(this.api.listEmployeePayments({ query }));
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
