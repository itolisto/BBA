import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { StoreCreditPlanItem, StoreCreditPlansResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  KpiTileComponent,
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
import { firstValueFrom } from 'rxjs';
import {
  DEFAULT_PLAN_SORT,
  PLAN_STATES,
  PLAN_TONE,
  type PlanState,
  isPlanMonth,
  monthOfDate,
  monthText,
  planMonths,
  planSortIn,
  planStatesOf,
  scheduleByGroup
} from './store-credit-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: StoreCreditPlansResponse };

const SIZE = 50;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * "Planes por factura" (UC-SAL-049, BR-SAL-046): every `CREDITO` sale of an associate on the store-credit path with its split into
 * Abarrotes, Souvenirs and the rest, its turn, its instalments, its first month and the matrix version stamped on it, and, one click
 * away, its schedule (Abarrotes whole in the first month, the Souvenirs in monthly instalments). The month, the state, the associate,
 * the sort and the page are in the URL (`?mes=&estado=&cliente=&orden=&pagina=`). The tiles total the whole month, not the page.
 * The associate is chosen by clicking its name (a picker would need `customer.read`, which a payroll reader may lack).
 */
@Component({
  selector: 'bba-store-credit-plans-tab',
  imports: [
    RouterLink,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    InfoTipComponent,
    KpiTileComponent,
    SelectComponent,
    SortHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card>
      <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
        <bba-select
          class="select"
          data-testid="plans-month"
          [label]="'sales.storeCredit.plans.month' | translate"
          [control]="monthControl"
          [options]="monthOptions()"
        />
        <bba-select
          class="select wide"
          data-testid="plans-state"
          [label]="'sales.storeCredit.plans.state' | translate"
          [control]="stateControl"
          [options]="stateOptions"
          [emptyLabel]="'sales.storeCredit.plans.allStates' | translate"
        />
      </bba-filters-bar>
      @if (customer()) {
        <p class="chosen" data-testid="plans-customer">
          <span>{{ 'sales.storeCredit.plans.customer' | translate: { name: customerName() } }}</span>
          <bba-button
            variant="text"
            size="sm"
            icon="close"
            data-testid="plans-customer-clear"
            [label]="'sales.storeCredit.plans.clearCustomer' | translate"
            (clicked)="clearCustomer()"
          />
        </p>
      }
    </bba-card>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.storeCredit.plans.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as data) {
          <div class="tiles" data-testid="plans-summary">
            <bba-kpi-tile
              data-testid="tile-plans"
              [label]="'sales.storeCredit.plans.tiles.plans' | translate"
              [value]="'' + data.summary.plans"
            />
            <bba-kpi-tile
              data-testid="tile-groceries"
              [label]="'sales.storeCredit.plans.tiles.groceriesDue' | translate"
              [value]="'Q ' + money(data.summary.groceriesDue)"
            />
            <bba-kpi-tile
              data-testid="tile-souvenirs"
              [label]="'sales.storeCredit.plans.tiles.souvenirsDue' | translate"
              [value]="'Q ' + money(data.summary.souvenirsDue)"
            />
            <bba-kpi-tile
              data-testid="tile-pending"
              [label]="'sales.storeCredit.plans.tiles.pending' | translate"
              [value]="'' + data.summary.pending"
              [caption]="data.summary.pending > 0 ? ('sales.storeCredit.plans.tiles.pendingHint' | translate) : null"
            />
          </div>
          @if (data.items.length === 0) {
            <bba-empty-state
              data-testid="plans-empty"
              icon="payments"
              [variant]="filtered() ? 'filtered' : 'default'"
              [title]="
                (filtered() ? 'sales.storeCredit.plans.emptyFiltered' : 'sales.storeCredit.plans.empty')
                  | translate: { month: monthLabel() }
              "
              [body]="filtered() ? null : ('sales.storeCredit.plans.emptyBody' | translate)"
            />
          } @else {
            <bba-table
              data-testid="plans-table"
              [label]="'sales.storeCredit.tabs.planes' | translate"
              [stickyFirstColumn]="true"
              [sort]="sort()"
              [paged]="page() > 1 || data.page.hasNext"
              [page]="page()"
              [hasNext]="data.page.hasNext"
              (sortChange)="sortBy($event)"
              (pageChange)="goToPage($event)"
            >
              <thead>
                <tr>
                  <th class="customer-col" bba-sort-header="customer" [label]="'sales.storeCredit.plans.cols.customer' | translate"></th>
                  <th scope="col">{{ 'sales.storeCredit.plans.cols.sale' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.storeCredit.plans.cols.groceries' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.storeCredit.plans.cols.souvenirs' | translate }}</th>
                  <th scope="col">{{ 'sales.storeCredit.plans.cols.state' | translate }}</th>
                  <th scope="col">
                    <span class="sr-only">{{ 'sales.storeCredit.plans.cols.schedule' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (plan of data.items; track plan.sale.id) {
                  <tr data-testid="plan-row" [attr.data-sale]="plan.sale.number" [attr.data-state]="plan.state">
                    <th scope="row">
                      <a
                        class="link"
                        data-testid="plan-customer"
                        [routerLink]="[]"
                        [queryParams]="{ cliente: plan.customer.id, pagina: null }"
                        queryParamsHandling="merge"
                        >{{ plan.customer.legalName }}</a
                      >
                      <span class="caption text-secondary mono">{{ plan.customer.employeeCode ?? '—' }}</span>
                    </th>
                    <td class="mono cell-nowrap">
                      @if (canOpenSale) {
                        <a class="link" [routerLink]="['/ventas', plan.sale.id]" [state]="origin.from()">{{ plan.sale.number }}</a>
                      } @else {
                        {{ plan.sale.number }}
                      }
                    </td>
                    <td class="num cell-nowrap" data-testid="plan-groceries">{{ money(plan.groceries) }}</td>
                    <td class="num cell-nowrap" data-testid="plan-souvenirs">{{ money(plan.souvenirs) }}</td>
                    <td>
                      <bba-status-tag [tone]="tone[plan.state]" [label]="'sales.storeCredit.planState.' + plan.state | translate" />
                    </td>
                    <td class="actions">
                      <bba-button
                        variant="text"
                        size="sm"
                        icon="expand_more"
                        data-testid="toggle-schedule"
                        [label]="
                          (isOpen(plan) ? 'sales.storeCredit.plans.hideSchedule' : 'sales.storeCredit.plans.showSchedule') | translate
                        "
                        (clicked)="toggle(plan)"
                      />
                    </td>
                  </tr>
                  @if (isOpen(plan)) {
                    <tr class="schedule-row" data-testid="plan-schedule" [attr.data-sale]="plan.sale.number">
                      <td colspan="6">
                        <dl class="facts" data-testid="plan-facts">
                          <div>
                            <dt class="text-caption">{{ 'sales.storeCredit.plans.cols.date' | translate }}</dt>
                            <dd>{{ date(plan.sale.saleDate) }}</dd>
                          </div>
                          <div>
                            <dt class="text-caption">{{ 'sales.storeCredit.plans.cols.other' | translate }}</dt>
                            <dd class="num-inline">{{ money(plan.other) }}</dd>
                          </div>
                          <div>
                            <dt class="text-caption">
                              {{ 'sales.storeCredit.plans.cols.turn' | translate
                              }}<bba-info-tip
                                text="sales.storeCredit.plans.tip.turn"
                                [topic]="'sales.storeCredit.plans.cols.turn' | translate"
                              />
                            </dt>
                            <dd>
                              @if (plan.turn; as turn) {
                                {{ 'sales.storeCredit.plans.turnOf' | translate: { turn: turn } }}
                              } @else {
                                —
                              }
                            </dd>
                          </div>
                          <div>
                            <dt class="text-caption">{{ 'sales.storeCredit.plans.cols.instalments' | translate }}</dt>
                            <dd>{{ plan.instalments ?? '—' }}</dd>
                          </div>
                          <div>
                            <dt class="text-caption">{{ 'sales.storeCredit.plans.cols.firstMonth' | translate }}</dt>
                            <dd>{{ monthShown(plan.firstMonth) }}</dd>
                          </div>
                          <div>
                            <dt class="text-caption">{{ 'sales.storeCredit.plans.cols.matrix' | translate }}</dt>
                            <dd>
                              @if (plan.matrix; as matrix) {
                                {{ 'sales.storeCredit.plans.matrixNumber' | translate: { number: matrix.number } }}
                              } @else {
                                —
                              }
                            </dd>
                          </div>
                        </dl>
                        <p class="schedule-head">
                          {{
                            'sales.storeCredit.plans.dueInMonth'
                              | translate: { month: monthShown(data.month), amount: money(plan.dueInMonth) }
                          }}
                        </p>
                        @if (plan.state === 'SOUVENIRS_PENDIENTES') {
                          <p class="text-secondary schedule-none" data-testid="schedule-pending">
                            {{ 'sales.storeCredit.plans.pendingSouvenirs' | translate }}
                          </p>
                        }
                        @if (plan.schedule.length === 0) {
                          <p class="text-secondary schedule-none" data-testid="schedule-none">
                            {{ 'sales.storeCredit.plans.noSchedule' | translate }}
                          </p>
                        } @else {
                          <table class="data-table schedule">
                            <caption class="sr-only">
                              {{
                                'sales.storeCredit.plans.scheduleOf' | translate: { sale: plan.sale.number }
                              }}
                            </caption>
                            <thead>
                              <tr>
                                <th scope="col">{{ 'sales.storeCredit.plans.sched.group' | translate }}</th>
                                <th scope="col">{{ 'sales.storeCredit.plans.sched.no' | translate }}</th>
                                <th scope="col">{{ 'sales.storeCredit.plans.sched.month' | translate }}</th>
                                <th scope="col" class="num">{{ 'sales.storeCredit.plans.sched.amount' | translate }}</th>
                              </tr>
                            </thead>
                            <tbody>
                              @for (group of groups(plan); track group.group) {
                                @for (line of group.lines; track line.no) {
                                  <tr data-testid="schedule-line" [attr.data-group]="line.group" [attr.data-month]="line.month">
                                    <th scope="row">{{ groupLabel(line.group) }}</th>
                                    <td>{{ 'sales.storeCredit.plans.sched.noOf' | translate: { no: line.no, of: line.of } }}</td>
                                    <td class="cell-nowrap">
                                      {{ monthShown(line.month) }}
                                      @if (line.month === data.month) {
                                        <bba-status-tag tone="info" [label]="'sales.storeCredit.plans.sched.inMonth' | translate" />
                                      }
                                    </td>
                                    <td class="num">{{ money(line.amount) }}</td>
                                  </tr>
                                }
                              }
                            </tbody>
                          </table>
                        }
                      </td>
                    </tr>
                  }
                }
              </tbody>
            </bba-table>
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
    .select {
      flex: 0 0 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .wide {
      flex-basis: 18rem;
    }
    .chosen {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin: var(--space-2) 0 0;
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(13rem, 1fr));
      gap: var(--space-4);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .caption {
      display: block;
    }
    .customer-col,
    th[scope='row'] {
      min-width: 14rem;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(9rem, 1fr));
      gap: var(--space-2) var(--space-4);
      margin: 0 0 var(--space-3);
    }
    .facts dd {
      margin: 0;
    }
    .actions {
      text-align: end;
    }
    .schedule-row > td {
      background: var(--bg-sunken);
    }
    .schedule-head {
      margin: 0 0 var(--space-2);
      font-weight: var(--font-weight-semibold);
    }
    .schedule-none {
      margin: 0;
    }
    .schedule {
      max-width: 40rem;
    }
  `
})
export class PlansTab implements OnInit {
  readonly mes = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  protected readonly tone = PLAN_TONE;
  /** The reader of the plans may lack `sale.read`: then the invoice's number is text, not a link to a page the guard would refuse. */
  protected readonly canOpenSale = this.session.can('sale.read');

  /** The Guatemala day (not the browser's zone): the default month is the one the server also takes. */
  private readonly today = new Date().toLocaleDateString('en-CA', { timeZone: 'America/Guatemala' });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  private readonly opened = signal<ReadonlySet<string>>(new Set());
  private generation = 0;

  protected readonly month = computed(() => (isPlanMonth(this.mes()) ? this.mes()! : monthOfDate(this.today)));
  protected readonly monthOptions = computed<SelectOption[]>(() =>
    planMonths(this.today, this.month()).map((value) => ({ value, label: monthText(value) }))
  );
  protected readonly monthControl = new FormControl<string | null>(monthOfDate(this.today));
  protected readonly stateOptions: SelectOption[] = PLAN_STATES.map((state) => ({
    value: state,
    label: this.label(`sales.storeCredit.planState.${state}`, state)
  }));
  protected readonly stateControl = new FormControl<string | null>(null);
  protected readonly states = computed(() => planStatesOf(this.estado()));
  protected readonly customer = computed(() => (UUID.test(this.cliente() ?? '') ? this.cliente()! : null));
  protected readonly sort = computed(() => planSortIn(this.orden()));
  protected readonly page = computed(() => {
    const page = Number(this.pagina());
    return Number.isInteger(page) && page > 1 ? page : 1;
  });
  /** A filter narrows the list when a state or an associate is chosen; the month always applies and is not a filter. */
  protected readonly filtered = computed(() => this.states().length > 0 || this.customer() !== null);
  protected readonly monthLabel = computed(() => monthText(this.month()));
  protected readonly customerName = computed(() => {
    const id = this.customer();
    const found = this.answer()?.items.find((plan) => plan.customer.id === id);
    return found ? found.customer.legalName : '…';
  });

  private readonly query = computed(() => ({
    month: this.month(),
    page: this.page(),
    size: SIZE,
    sort: this.sort(),
    ...(this.states().length > 0 ? { state: this.states() } : {}),
    ...(this.customer() ? { customerId: this.customer()! } : {})
  }));

  constructor() {
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.monthControl.setValue(this.month(), { emitEvent: false });
      this.stateControl.setValue(this.states().length === 1 ? this.states()[0] : null, { emitEvent: false });
    });
  }

  ngOnInit(): void {
    this.monthControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ mes: value && value !== monthOfDate(this.today) ? value : null, pagina: null }));
    this.stateControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ estado: value, pagina: null }));
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected monthShown(month: string): string {
    return monthText(month);
  }

  protected groups(plan: StoreCreditPlanItem) {
    return scheduleByGroup(plan.schedule);
  }

  protected groupLabel(group: string): string {
    return this.label(`sales.storeCredit.group.${group}`, group);
  }

  /** A translated label, or the raw code when it has none (an unknown enum value shows its code). */
  private label(key: string, code: string): string {
    const text = this.translate.instant(key) as string;
    return text === key ? code : text;
  }

  protected isOpen(plan: StoreCreditPlanItem): boolean {
    return this.opened().has(plan.sale.id);
  }

  protected toggle(plan: StoreCreditPlanItem): void {
    const next = new Set(this.opened());
    if (!next.delete(plan.sale.id)) next.add(plan.sale.id);
    this.opened.set(next);
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_PLAN_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearCustomer(): void {
    this.navigate({ cliente: null, pagina: null });
  }

  protected clearFilters(): void {
    this.navigate({ estado: null, cliente: null, pagina: null });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const query = this.query();
    try {
      const answer = await firstValueFrom(this.api.listStoreCreditPlans({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
