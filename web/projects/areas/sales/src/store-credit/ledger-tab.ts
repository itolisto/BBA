import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { StoreCreditLedgerPlan, StoreCreditLedgerResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  type ComboOption,
  ComboboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { isPlanMonth, monthOfDate, monthText, planMonths, scheduleByGroup } from './store-credit-rules';

type Load =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: StoreCreditLedgerResponse };

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const XLSX = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
/** The largest page the offset lists answer. */
const PAGE_SIZE = 200;

/**
 * "Cédula analítica" (UC-SAL-058, UC-SAL-059, BR-SAL-049; V270 build, slice A2; V270's `PlanillaBBA` ledger): one associate's whole
 * account for a month: each credit purchase with its Abarrotes and its Souvenirs apart (scheduled, paid, left), the payments the
 * batches applied, the totals, and the workbook. The associate and the month are in the URL (`?cliente=&mes=`). The picker lists the
 * associates through `customer.read`; whoever lacks it (the finance manager) reaches the ledger from the batch's associates, and the
 * picker then offers the associates with a plan in the month.
 */
@Component({
  selector: 'bba-store-credit-ledger-tab',
  imports: [
    RouterLink,
    ButtonComponent,
    CardComponent,
    ComboboxComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    InfoTipComponent,
    KpiTileComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card>
      <p class="lead text-secondary">
        {{ 'sales.storeCredit.ledger.lead' | translate
        }}<bba-info-tip text="sales.storeCredit.ledger.tip" [topic]="'sales.storeCredit.tabs.cedula' | translate" />
      </p>
      <div class="filters">
        <bba-combobox
          class="wide"
          data-testid="ledger-customer"
          [label]="'sales.storeCredit.ledger.associate' | translate"
          [control]="customerControl"
          [options]="options()"
          [hint]="optionsHint()"
        />
        <bba-select
          class="select"
          data-testid="ledger-month"
          [label]="'sales.storeCredit.ledger.month' | translate"
          [control]="monthControl"
          [options]="monthOptions()"
        />
      </div>
    </bba-card>

    @switch (load().state) {
      @case ('idle') {
        <bba-empty-state
          data-testid="ledger-pick"
          icon="search"
          [title]="'sales.storeCredit.ledger.pick' | translate"
          [body]="'sales.storeCredit.ledger.pickBody' | translate"
        />
      }
      @case ('loading') {
        <bba-spinner [label]="'sales.storeCredit.ledger.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as data) {
          <div class="head">
            <div>
              <h2 class="name" data-testid="ledger-name">{{ data.legalName }}</h2>
              <span class="text-secondary mono" data-testid="ledger-codes">
                {{ 'sales.storeCredit.ledger.codes' | translate: { sap: data.employeeCode ?? '—', code: data.customerCode } }}
              </span>
            </div>
            <bba-button
              variant="outlined"
              icon="download"
              data-testid="ledger-download"
              [label]="'sales.storeCredit.ledger.download' | translate"
              [loading]="downloading()"
              (clicked)="download(data)"
            />
          </div>

          <div class="tiles" data-testid="ledger-totals">
            <bba-kpi-tile
              data-testid="tile-groceries-scheduled"
              [label]="'sales.storeCredit.ledger.tiles.groceriesScheduled' | translate"
              [value]="'Q ' + money(data.totals.groceriesScheduled)"
            />
            <bba-kpi-tile
              data-testid="tile-groceries-paid"
              [label]="'sales.storeCredit.ledger.tiles.groceriesPaid' | translate"
              [value]="'Q ' + money(data.totals.groceriesPaid)"
            />
            <bba-kpi-tile
              data-testid="tile-groceries-due"
              [label]="'sales.storeCredit.ledger.tiles.groceriesDue' | translate: { month: monthLabel() }"
              [value]="'Q ' + money(data.totals.groceriesDue)"
            />
            <bba-kpi-tile
              data-testid="tile-souvenirs-scheduled"
              [label]="'sales.storeCredit.ledger.tiles.souvenirsScheduled' | translate"
              [value]="'Q ' + money(data.totals.souvenirsScheduled)"
            />
            <bba-kpi-tile
              data-testid="tile-souvenirs-paid"
              [label]="'sales.storeCredit.ledger.tiles.souvenirsPaid' | translate"
              [value]="'Q ' + money(data.totals.souvenirsPaid)"
            />
            <bba-kpi-tile
              data-testid="tile-souvenirs-due"
              [label]="'sales.storeCredit.ledger.tiles.souvenirsDue' | translate: { month: monthLabel() }"
              [value]="'Q ' + money(data.totals.souvenirsDue)"
            />
          </div>

          @if (data.plans.length === 0) {
            <bba-empty-state
              data-testid="ledger-empty"
              icon="receipt_long"
              [title]="'sales.storeCredit.ledger.empty' | translate: { month: monthLabel() }"
              [body]="'sales.storeCredit.ledger.emptyBody' | translate"
            />
          }
          @for (plan of data.plans; track plan.saleId) {
            <bba-card data-testid="ledger-plan" [attr.data-sale]="plan.saleNumber">
              <div class="head">
                <div class="tags">
                  <h3 class="plan-title mono">
                    @if (canOpenSale) {
                      <a class="link" [routerLink]="['/ventas', plan.saleId]" [state]="origin.from()">{{ plan.saleNumber }}</a>
                    } @else {
                      {{ plan.saleNumber }}
                    }
                  </h3>
                  <span class="text-secondary">{{ date(plan.saleDate) }}</span>
                  @if (plan.purchase) {
                    <bba-status-tag data-testid="plan-purchase" tone="info" [label]="purchaseLabel(plan)" />
                  }
                  @for (reason of plan.held; track reason) {
                    <bba-status-tag tone="warning" [label]="reasonLabel(reason)" />
                  }
                </div>
                <span class="text-secondary" data-testid="plan-split">
                  {{
                    'sales.storeCredit.ledger.split'
                      | translate: { groceries: money(plan.groceries), souvenirs: money(plan.souvenirs), other: money(plan.other) }
                  }}
                </span>
              </div>
              @if (plan.lines.length === 0) {
                <p class="text-secondary" data-testid="plan-no-lines">{{ 'sales.storeCredit.ledger.noLines' | translate }}</p>
              } @else {
                @for (group of groups(plan); track group.group) {
                  <bba-table
                    [attr.data-testid]="'ledger-lines-' + group.group"
                    [label]="'sales.storeCredit.ledger.linesOf' | translate: { sale: plan.saleNumber, group: groupLabel(group.group) }"
                  >
                    <thead>
                      <tr>
                        <th scope="col">{{ groupLabel(group.group) }}</th>
                        <th scope="col">{{ 'sales.storeCredit.plans.sched.month' | translate }}</th>
                        <th scope="col" class="num">{{ 'sales.storeCredit.ledger.cols.scheduled' | translate }}</th>
                        <th scope="col" class="num">{{ 'sales.storeCredit.ledger.cols.paid' | translate }}</th>
                        <th scope="col" class="num">{{ 'sales.storeCredit.ledger.cols.left' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (line of group.lines; track line.instalment) {
                        <tr data-testid="ledger-line" [attr.data-group]="line.group" [attr.data-month]="line.month">
                          <th scope="row">
                            {{ 'sales.storeCredit.plans.sched.noOf' | translate: { no: line.instalment, of: line.ofInstalments } }}
                          </th>
                          <td class="cell-nowrap">{{ monthShown(line.month) }}</td>
                          <td class="num">{{ money(line.scheduled) }}</td>
                          <td class="num" data-testid="line-paid">{{ money(line.paid) }}</td>
                          <td class="num" data-testid="line-left">{{ money(line.left) }}</td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }
              }
            </bba-card>
          }

          <bba-card [heading]="'sales.storeCredit.ledger.payments' | translate">
            @if (data.payments.length === 0) {
              <p class="text-secondary" data-testid="ledger-no-payments">{{ 'sales.storeCredit.ledger.noPayments' | translate }}</p>
            } @else {
              <bba-table data-testid="ledger-payments" [label]="'sales.storeCredit.ledger.payments' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.receipt' | translate }}</th>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.date' | translate }}</th>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.batch' | translate }}</th>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.sale' | translate }}</th>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.group' | translate }}</th>
                    <th scope="col" class="num">{{ 'sales.storeCredit.ledger.payCols.amount' | translate }}</th>
                    <th scope="col">{{ 'sales.storeCredit.ledger.payCols.status' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (payment of data.payments; track $index) {
                    <tr data-testid="payment-row" [attr.data-receipt]="payment.receiptNumber" [attr.data-group]="payment.group">
                      <th scope="row" class="mono cell-nowrap">{{ payment.receiptNumber }}</th>
                      <td class="cell-nowrap">{{ date(payment.receiptDate) }}</td>
                      <td class="cell-nowrap">{{ monthShown(payment.batchMonth) }}</td>
                      <td class="mono cell-nowrap">{{ payment.saleNumber }}</td>
                      <td>{{ groupLabel(payment.group) }}</td>
                      <td class="num">{{ money(payment.amount) }}</td>
                      <td>
                        <bba-status-tag
                          [tone]="payment.receiptStatus === 'CONTABILIZADO' ? 'success' : 'neutral'"
                          [label]="receiptStatusLabel(payment.receiptStatus)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .filters {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-3);
      align-items: flex-start;
    }
    .wide {
      flex: 1 1 22rem;
    }
    .select {
      flex: 0 0 12rem;
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      margin-bottom: var(--space-3);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .name,
    .plan-title {
      margin: 0;
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(13rem, 1fr));
      gap: var(--space-4);
    }
    .lead {
      margin: 0 0 var(--space-3);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
  `
})
export class LedgerTab implements OnInit {
  readonly mes = input<string | undefined>();
  readonly cliente = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly cli = inject(CliApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);

  protected readonly canOpenSale = this.session.can('sale.read');
  private readonly canReadCustomers = this.session.can('customer.read');
  /** The Guatemala day (not the browser's zone): the default month is the one the server also takes. */
  private readonly today = todayInGuatemala();

  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly downloading = signal(false);
  protected readonly options = signal<ComboOption[]>([]);
  protected readonly optionsHint = signal<string | null>(null);
  private generation = 0;

  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  protected readonly month = computed(() => (isPlanMonth(this.mes()) ? this.mes()! : monthOfDate(this.today)));
  protected readonly monthLabel = computed(() => monthText(this.month()));
  protected readonly monthOptions = computed<SelectOption[]>(() =>
    planMonths(this.today, this.month()).map((value) => ({ value, label: monthText(value) }))
  );
  protected readonly monthControl = new FormControl<string | null>(monthOfDate(this.today));
  protected readonly customerControl = new FormControl<string | null>(null);
  protected readonly customer = computed(() => (UUID.test(this.cliente() ?? '') ? this.cliente()! : null));

  constructor() {
    effect(() => {
      this.customer();
      this.month();
      untracked(() => void this.reload());
    });
    effect(() => {
      this.monthControl.setValue(this.month(), { emitEvent: false });
      this.customerControl.setValue(this.customer(), { emitEvent: false });
    });
    effect(() => {
      // The associates the month's plans name are the picker's choices when the user may not read the customers.
      if (!this.canReadCustomers) void this.loadPlanOptions(this.month());
    });
  }

  ngOnInit(): void {
    this.monthControl.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ mes: value && value !== monthOfDate(this.today) ? value : null }));
    this.customerControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ cliente: value }));
    if (this.canReadCustomers) void this.loadCustomerOptions();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected monthShown(month: string): string {
    return monthText(month);
  }

  protected groups(plan: StoreCreditLedgerPlan) {
    return scheduleByGroup(plan.lines);
  }

  protected groupLabel(group: string): string {
    return this.label(`sales.storeCredit.group.${group}`, group);
  }

  protected reasonLabel(reason: string): string {
    return this.label(`sales.storeCredit.holdReason.${reason}`, reason);
  }

  protected receiptStatusLabel(status: string): string {
    return this.label(`sales.receiptStatus.${status}`, status);
  }

  /** BR-SAL-049: "Primera", "Segunda", "{n}.ª" or "Plazo anterior" compra. */
  protected purchaseLabel(plan: StoreCreditLedgerPlan): string {
    const key = `sales.storeCredit.ledger.purchase.${plan.purchase ?? ''}`;
    const text = this.translate.instant(key, { turn: plan.turn }) as string;
    return text === key ? (plan.purchase ?? '') : text;
  }

  private label(key: string, code: string): string {
    const text = this.translate.instant(key) as string;
    return text === key ? code : text;
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  // ---- the picker ----------------------------------------------------------------------------------------------------------------

  /** Every associate (`customer.read`), by name, with its SAP code. */
  private async loadCustomerOptions(): Promise<void> {
    try {
      const found: ComboOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.cli.listCustomers({ query: { page, size: PAGE_SIZE, sort: 'legalName' } }));
        for (const customer of answer.items) {
          if (customer.associate)
            found.push({ value: customer.id, label: customer.legalName, code: customer.employeeCode ?? customer.code });
        }
        if (!answer.page.hasNext) break;
      }
      this.options.set(found);
      this.optionsHint.set(null);
    } catch {
      this.optionsHint.set(this.translate.instant('sales.storeCredit.ledger.optionsFailed') as string);
    }
  }

  /** Without `customer.read`: the associates with a plan in the month (UC-SAL-049, `store_credit.read`). */
  private async loadPlanOptions(month: string): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listStoreCreditPlans({ query: { month, size: PAGE_SIZE, sort: 'customer' } }));
      const seen = new Map<string, ComboOption>();
      for (const plan of answer.items) {
        seen.set(plan.customer.id, {
          value: plan.customer.id,
          label: plan.customer.legalName,
          code: plan.customer.employeeCode ?? plan.customer.code
        });
      }
      this.options.set([...seen.values()]);
      this.optionsHint.set(this.translate.instant('sales.storeCredit.ledger.optionsFromPlans') as string);
    } catch {
      this.optionsHint.set(this.translate.instant('sales.storeCredit.ledger.optionsFailed') as string);
    }
  }

  // ---- the ledger ----------------------------------------------------------------------------------------------------------------

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const customerId = this.customer();
    if (customerId === null) {
      this.load.set({ state: 'idle' });
      return;
    }
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.storeCreditLedger({ query: { customerId, month: this.month() } }));
      if (generation === this.generation) {
        this.load.set({ state: 'ready', answer });
        // An associate reached by a link is in the picker even when its list has not loaded or does not name it.
        if (!this.options().some((option) => option.value === answer.customerId)) {
          this.options.update((list) => [
            ...list,
            { value: answer.customerId, label: answer.legalName, code: answer.employeeCode ?? answer.customerCode }
          ]);
        }
      }
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SAL-059: the same ledger as a workbook (sheet CEDULA). */
  protected async download(data: StoreCreditLedgerResponse): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/store-credit/ledger.xlsx',
        { customerId: data.customerId, month: this.month() },
        XLSX,
        `cedula-${data.employeeCode ?? data.customerCode}-${this.month()}.xlsx`
      );
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.downloading.set(false);
    }
  }
}
