import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { AssociationLoanListItem, DisbursementOrder } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ReasonComponent,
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
  type TabLink,
  TabsComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LOAN_PRODUCTS } from '../loans/loan-rules';
import { MemberPicker } from '../savings/member-picker';
import { DEFAULT_ORDER_SORT, ORDER_SORTS, PAYEE_TONE, payeeState, viewOf } from './disbursement-rules';
import { RecordDialog, type RecordDialogData, type RecordResult } from './record-dialog';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: T[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Desembolso de préstamos" (UC-ASO-052, the second entry of the Treasury group in V338): the orders of the loans `AUTORIZADO`, the
 * newest first, with the payee's bank details (the number whole only for a holder of `association_member.bank_read`) and whether a
 * transfer is open to the order now; "Registrar desembolso" opens the form, review and receipt (UC-ASO-053) for a holder of
 * `association_disbursement.create`, and "Orden" prints the order (UC-ASO-056). The second view lists the loans already disbursed
 * (`VIGENTE`), each opening its order, where a disbursement still without payments is voided (UC-ASO-054). The view, filters, sort
 * and page are in the URL (`?vista=&socio=&producto=&orden=&pagina=`).
 */
@Component({
  selector: 'bba-disbursements-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ReasonComponent,
    TabsComponent,
    FiltersBarComponent,
    SelectComponent,
    MemberPicker,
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
      [title]="'association.disbursements.title' | translate"
      [subtitle]="'association.disbursements.subtitle' | translate"
    />

    <bba-tabs [label]="'association.disbursements.views' | translate" [tabs]="tabs()">
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <div class="member" data-testid="member-filter">
          <bba-member-picker [label]="'association.requests.list.member' | translate" [control]="member" [preselected]="socio() ?? null" />
        </div>
        <bba-select
          class="filter"
          data-testid="product-filter"
          [label]="'association.requests.list.product' | translate"
          [control]="product"
          [options]="productOptions"
          [emptyLabel]="'association.requests.list.allProducts' | translate"
        />
      </bba-filters-bar>

      @if (view() === 'ordenes' && !session.can('association_disbursement.create')) {
        <bba-reason data-testid="treasury-note" text="association.disbursements.treasuryNote" />
      }

      @switch (loadState()) {
        @case ('loading') {
          <bba-spinner [label]="'association.disbursements.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="error()!" (retry)="reload()" />
        }
        @default {
          @if (view() === 'ordenes') {
            @if (orders().length === 0) {
              @if (filtered()) {
                <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
              } @else {
                <bba-empty-state
                  icon="payments"
                  data-testid="orders-empty"
                  [title]="'association.disbursements.emptyTitle' | translate"
                  [body]="'association.disbursements.emptyBody' | translate"
                />
              }
            } @else {
              <bba-table
                data-testid="orders"
                [stickyFirstColumn]="true"
                [label]="'association.disbursements.title' | translate"
                [sort]="sort()"
                [paged]="true"
                [page]="page()"
                [hasNext]="hasNext()"
                (sortChange)="sortBy($event)"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th bba-sort-header="orderNumber" [label]="'association.disbursements.fields.order' | translate"></th>
                    <th bba-sort-header="memberName" [label]="'association.requests.fields.member' | translate"></th>
                    <th scope="col" class="hide-sm">{{ 'association.requests.fields.product' | translate }}</th>
                    <th bba-sort-header="amount" class="num" [label]="'association.requests.fields.amount' | translate"></th>
                    <th
                      bba-sort-header="disbursedOn"
                      class="hide-sm"
                      [label]="'association.disbursements.fields.disbursedOn' | translate"
                    ></th>
                    <th scope="col">{{ 'association.disbursements.fields.payee' | translate }}</th>
                    <th scope="col">{{ 'association.disbursements.fields.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (order of orders(); track order.loanId) {
                    <tr [attr.data-order]="order.orderNumber" [attr.data-loan]="order.loanNumber">
                      <th scope="row" class="cell-nowrap" data-testid="order-number">
                        {{ order.orderNumber }}
                        <a
                          class="link mono loan-link"
                          data-testid="order-loan"
                          [routerLink]="['/asociacion/solicitudes', order.loanId]"
                          [state]="origin.from()"
                          >{{ order.loanNumber }}</a
                        >
                      </th>
                      <td data-testid="order-member">
                        {{ order.memberName }} <span class="text-secondary mono">{{ order.memberNumber }}</span>
                        @if (!order.memberActive) {
                          <bba-status-tag tone="warning" [label]="'association.disbursements.inactive' | translate" />
                        }
                      </td>
                      <td class="hide-sm">{{ 'association.simulator.product.' + order.product | translate }}</td>
                      <td class="num cell-nowrap" data-testid="order-amount">Q {{ money(order.amount) }}</td>
                      <td class="hide-sm cell-nowrap">{{ day(order.disbursedOn) }}</td>
                      <td>
                        <bba-status-tag
                          data-testid="order-payee-state"
                          [tone]="payeeTone(order)"
                          [label]="'association.disbursements.payee.' + payeeOf(order) | translate"
                        />
                        @if (order.payee; as payee) {
                          <div class="text-secondary mono" data-testid="order-payee">{{ payee.bankName }} · {{ payee.accountNumber }}</div>
                        }
                      </td>
                      <td>
                        <div class="actions">
                          @if (session.can('association_disbursement.create')) {
                            <bba-button
                              variant="filled"
                              icon="payments"
                              data-testid="record"
                              [disabled]="reloading.running()"
                              [label]="'association.disbursements.record.open' | translate"
                              (clicked)="record(order)"
                            />
                          }
                          <a
                            class="link"
                            data-testid="order-print"
                            [routerLink]="['/asociacion/desembolsos', order.loanId, 'orden']"
                            [state]="origin.from()"
                            >{{ 'association.disbursements.order' | translate }}</a
                          >
                        </div>
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          } @else {
            @if (disbursed().length === 0) {
              @if (filtered()) {
                <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
              } @else {
                <bba-empty-state
                  icon="payments"
                  data-testid="disbursed-empty"
                  [title]="'association.disbursements.disbursedEmptyTitle' | translate"
                  [body]="'association.disbursements.disbursedEmptyBody' | translate"
                />
              }
            } @else {
              <bba-table
                data-testid="disbursed"
                [stickyFirstColumn]="true"
                [label]="'association.disbursements.disbursedTitle' | translate"
                [paged]="true"
                [page]="page()"
                [hasNext]="hasNext()"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.requests.fields.folio' | translate }}</th>
                    <th scope="col">{{ 'association.requests.fields.member' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.requests.fields.product' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.requests.fields.amount' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.disbursements.fields.disbursedOn' | translate }}</th>
                    <th scope="col">{{ 'association.disbursements.fields.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (loan of disbursed(); track loan.id) {
                    <tr [attr.data-folio]="loan.folio">
                      <th scope="row" class="cell-nowrap">
                        <a
                          class="link"
                          data-testid="disbursed-folio"
                          [routerLink]="['/asociacion/solicitudes', loan.id]"
                          [state]="origin.from()"
                          >{{ loan.folio }}</a
                        >
                      </th>
                      <td>
                        {{ loan.memberName }} <span class="text-secondary mono">{{ loan.memberNumber }}</span>
                      </td>
                      <td class="hide-sm">{{ 'association.simulator.product.' + loan.product | translate }}</td>
                      <td class="num cell-nowrap">Q {{ money(loan.amount) }}</td>
                      <td class="hide-sm cell-nowrap">{{ day(loan.disbursedOn) }}</td>
                      <td>
                        <a
                          class="link"
                          data-testid="disbursed-order"
                          [routerLink]="['/asociacion/desembolsos', loan.id, 'orden']"
                          [state]="origin.from()"
                          >{{ 'association.disbursements.order' | translate }}</a
                        >
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .member {
      flex: 1 1 16rem;
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .loan-link {
      display: block;
      font-weight: var(--font-weight-regular);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class DisbursementsPage implements OnInit {
  readonly vista = input<string | undefined>();
  readonly socio = input<string | undefined>();
  readonly producto = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);

  protected readonly orders = signal<DisbursementOrder[]>([]);
  protected readonly disbursed = signal<AssociationLoanListItem[]>([]);
  protected readonly hasNext = signal(false);
  protected readonly loadState = signal<'loading' | 'error' | 'ready'>('loading');
  /** The view the rows on screen belong to. */
  private loaded: string | null = null;
  protected readonly error = signal<ApiError | null>(null);
  protected readonly member = new FormControl<string | null>(null);
  protected readonly product = new FormControl<string | null>(null);
  protected readonly productOptions: SelectOption[] = LOAN_PRODUCTS.map((value) => ({
    value,
    label: this.translate.instant(`association.simulator.product.${value}`) as string
  }));
  private generation = 0;
  private readonly recording = new ActionLock();
  /** The list is being read again after a record: its rows still hold the paid order, so no other one is recorded. */
  protected readonly reloading = new ActionLock();

  protected readonly view = computed(() => viewOf(this.vista()));
  protected readonly sort = computed(() =>
    (ORDER_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_ORDER_SORT
  );
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly productFilter = computed(() =>
    (LOAN_PRODUCTS as readonly string[]).includes(this.producto() ?? '') ? this.producto()! : null
  );
  protected readonly filtered = computed(() => !!(this.socio() || this.productFilter()));
  protected readonly tabs = computed<TabLink[]>(() => {
    const view = this.view();
    const tabs: TabLink[] = [
      {
        id: 'ordenes',
        label: this.translate.instant('association.disbursements.tabs.ordenes') as string,
        route: '/asociacion/desembolsos',
        queryParams: { vista: null, pagina: null, orden: null },
        active: view === 'ordenes'
      }
    ];
    // The recorded ones are read through the loans' book (UC-ASO-042), so they need its permission.
    if (this.session.can('association_loan.read'))
      tabs.push({
        id: 'desembolsados',
        label: this.translate.instant('association.disbursements.tabs.desembolsados') as string,
        route: '/asociacion/desembolsos',
        queryParams: { vista: 'desembolsados', pagina: null, orden: null },
        active: view === 'desembolsados'
      });
    return tabs;
  });

  constructor() {
    effect(() => {
      this.view();
      this.socio();
      this.productFilter();
      this.sort();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.member.setValue(this.socio() ?? null, { emitEvent: false });
    this.product.setValue(this.productFilter(), { emitEvent: false });
    this.member.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ socio: value, pagina: null }));
    this.product.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ producto: value, pagina: null }));
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected payeeOf(order: DisbursementOrder): string {
    return payeeState(order.payee);
  }

  protected payeeTone(order: DisbursementOrder) {
    return PAYEE_TONE[payeeState(order.payee)];
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_ORDER_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.member.setValue(null, { emitEvent: false });
    this.product.setValue(null, { emitEvent: false });
    this.navigate({ socio: null, producto: null, pagina: null });
  }

  /** UC-ASO-053: the form, the review and the receipt; the order leaves the list once recorded. */
  protected async record(order: DisbursementOrder): Promise<void> {
    await this.recording.run(async () => {
      const result = await firstValueFrom(
        this.dialog
          .open<RecordDialog, RecordDialogData, RecordResult | undefined>(RecordDialog, {
            ...dialogSize('md'),
            data: { order },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!result) return;
      this.toast.success('association.disbursements.record.toast', { number: result.disbursement.number });
      await this.reloading.run(async () => {
        if (result.print) await this.router.navigate(['/asociacion/desembolsos', result.disbursement.loanId, 'orden']);
        else await this.reload();
      });
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    // Another tab shows its own rows: say "loading" instead of the other tab's empty state while they come.
    if (this.loadState() !== 'ready' || this.loaded !== this.view()) this.loadState.set('loading');
    const view = this.view();
    try {
      if (this.view() === 'ordenes') {
        const answer = await firstValueFrom(
          this.api.listAssociationDisbursementOrders({
            query: {
              ...(this.socio() ? { memberId: this.socio() } : {}),
              ...(this.productFilter() ? { product: [this.productFilter()] as never } : {}),
              sort: this.sort(),
              page: this.page(),
              size: SIZE
            }
          })
        );
        if (generation !== this.generation) return;
        this.orders.set(answer.items);
        this.hasNext.set(answer.page.hasNext);
      } else {
        const answer = await firstValueFrom(
          this.api.listAssociationLoans({
            query: {
              ...(this.socio() ? { memberId: this.socio() } : {}),
              // The contract's enum lists the first stage's statuses only; the API takes every status of BR-ASO-015 (UC-ASO-042).
              status: ['VIGENTE'] as never,
              ...(this.productFilter() ? { product: [this.productFilter()] as never } : {}),
              sort: '-folio',
              page: this.page(),
              size: SIZE
            }
          })
        );
        if (generation !== this.generation) return;
        this.disbursed.set(answer.items);
        this.hasNext.set(answer.page.hasNext);
      }
      this.error.set(null);
      this.loaded = view;
      this.loadState.set('ready');
    } catch (error) {
      if (generation !== this.generation) return;
      this.error.set(toApiError(error));
      this.loadState.set('error');
    }
  }
}
