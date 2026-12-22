import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { IsrWithholdingList, IsrWithholdingResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  CardComponent,
  ComboboxComponent,
  type ComboOption,
  dialogSize,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  formatDate,
  formatMoney,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SearchComponent,
  SelectComponent,
  type SelectOption,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  todayInGuatemala,
  type ToggleOption
} from '@bba/ui';
import { loadSuppliers, supplierOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import {
  DEFAULT_WITHHOLDING_SORT,
  WITHHOLDING_STATUSES,
  WITHHOLDING_TONE,
  type WithholdingStatus,
  certificateOffered,
  isrListQuery,
  monthChoices,
  monthFilterOf,
  monthOf,
  monthPayable,
  monthText,
  withholdingSortOf,
  withholdingStatusesOf
} from '../isr-rules';
import { idFilterOf, orderPageOf } from '../order-rules';
import { paymentSearchOf } from '../payment-rules';
import { CertificateDialog, type CertificateDialogData } from './certificate-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; list: IsrWithholdingList };

const SIZE = 50;

/**
 * "Retenciones ISR" (UC-PAY-016): the ISR withheld at supplier payments, newest first, with the two figures of what is still to be
 * paid to SAT ("Pendiente por enterar" and "Vencidas", over every pending withholding whatever the filters; "Vencidas" filters the
 * list) and each pending month with its due date and "Pagar a SAT" (UC-PAY-020, for `payment.prepare`). Filters (status chips, month,
 * supplier, a search of the payment's, invoice's or certificate's number) and the sort are in the URL
 * (`?estado=&mes=&proveedor=&vencidas=1&q=&orden=&pagina=`). A row's "Registrar constancia" (UC-PAY-017, `isr_withholding.update`)
 * opens the certificate dialog; a row that has one shows its number and date.
 */
@Component({
  selector: 'bba-isr-withholdings-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    CardComponent,
    KpiTileComponent,
    FiltersBarComponent,
    SearchComponent,
    ComboboxComponent,
    SelectComponent,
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
    <bba-page-header [title]="'purchasing.isr.title' | translate" [subtitle]="'purchasing.isr.subtitle' | translate">
      <div actions>
        @if (canSat) {
          <bba-button
            variant="outlined"
            icon="account_balance"
            data-testid="to-sat-payments"
            [label]="'purchasing.isr.satPayments' | translate"
            (clicked)="goToSatPayments()"
          />
        }
      </div>
    </bba-page-header>

    @if (summary(); as s) {
      <div class="kpis" data-testid="isr-kpis">
        <bba-kpi-tile
          data-testid="kpi-pending"
          [label]="'purchasing.isr.kpiPending' | translate"
          [value]="'Q ' + money(s.pendingTotal)"
          [caption]="'purchasing.isr.count' | translate: { count: s.pendingCount }"
        />
        <bba-kpi-tile
          data-testid="kpi-overdue"
          [label]="'purchasing.isr.kpiOverdue' | translate"
          [value]="'Q ' + money(s.overdueTotal)"
          [caption]="'purchasing.isr.count' | translate: { count: s.overdueCount }"
          [pressed]="overdueOnly()"
          (toggled)="toggleOverdue()"
        />
      </div>

      @if (s.months.length > 0) {
        <bba-card [heading]="'purchasing.isr.months' | translate">
          <ul class="months" data-testid="pending-months">
            @for (item of s.months; track item.month) {
              <li class="month" [attr.data-month]="monthKey(item.month)">
                <span class="month-name mono">{{ monthLabel(item.month) }}</span>
                <span class="text-secondary">{{ 'purchasing.isr.count' | translate: { count: item.count } }}</span>
                <span class="amount" data-testid="month-total">Q {{ money(item.total) }}</span>
                <span class="text-secondary">{{ 'purchasing.isr.dueOn' | translate: { date: date(item.dueDate) } }}</span>
                @if (item.overdue) {
                  <bba-status-tag data-testid="month-overdue" tone="danger" [label]="'purchasing.isr.overdue' | translate" />
                }
                @if (payable(item)) {
                  <bba-button
                    variant="outlined"
                    icon="account_balance"
                    data-testid="pay-month"
                    [label]="'purchasing.isr.payMonth' | translate"
                    (clicked)="payMonth(item.month)"
                  />
                }
              </li>
            }
          </ul>
        </bba-card>
      }
    }

    <bba-button-toggle-group
      data-testid="status-chips"
      [label]="'purchasing.isr.status' | translate"
      [options]="statusOptions"
      [selected]="statusFilter()"
      (selectedChange)="pickStatuses($event)"
    />

    <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
      @for (key of [searchKey()]; track key) {
        <bba-search
          class="search"
          data-testid="isr-search"
          [label]="'purchasing.isr.search' | translate"
          [value]="qFilter() ?? ''"
          (valueChange)="search($event)"
        />
      }
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="supplier-filter"
          [label]="'purchasing.isr.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
        />
      }
      <bba-select
        class="month-filter"
        data-testid="month-filter"
        [label]="'purchasing.isr.month' | translate"
        [control]="month"
        [options]="monthOptions"
        [emptyLabel]="'purchasing.isr.anyMonth' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.isr.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (items().length === 0 && page() === 1) {
          @if (filtered()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="request_quote"
              [title]="'purchasing.isr.emptyTitle' | translate"
              [body]="'purchasing.isr.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="isr-withholdings"
            [label]="'purchasing.isr.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="hasNext()"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="withholdingDate" [label]="'purchasing.isr.date' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'purchasing.isr.payment' | translate }}</th>
                <th scope="col">{{ 'purchasing.isr.supplierColumn' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.isr.nit' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.isr.invoice' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'purchasing.isr.base' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'purchasing.isr.amount' | translate"></th>
                <th class="hide-xs" bba-sort-header="dueDate" [label]="'purchasing.isr.dueDate' | translate"></th>
                <th scope="col">{{ 'purchasing.isr.certificate' | translate }}</th>
                <th scope="col">{{ 'purchasing.isr.statusColumn' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.isr.satPayment' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of items(); track row.id) {
                <tr [attr.data-id]="row.id" [attr.data-payment]="row.paymentNumber" [attr.data-invoice]="row.invoice.number">
                  <td class="cell-nowrap">{{ date(row.withholdingDate) }}</td>
                  <td class="cell-nowrap hide-xs">
                    @if (row.paymentId) {
                      <a
                        class="mono link"
                        data-testid="payment-link"
                        [routerLink]="['/compras/pagos', row.paymentId]"
                        [state]="origin.from()"
                        >{{ row.paymentNumber }}</a
                      >
                    } @else {
                      <span class="caption text-secondary" data-testid="at-application">{{
                        'purchasing.isr.atApplication' | translate
                      }}</span>
                    }
                  </td>
                  <th scope="row" class="supplier-cell">
                    <span class="block">{{ row.supplier.legalName }}</span>
                  </th>
                  <td class="mono hide-xs">{{ row.supplier.nit ?? '—' }}</td>
                  <td class="mono cell-nowrap hide-xs">
                    @if (canInvoices) {
                      <a
                        class="link"
                        data-testid="invoice-link"
                        [routerLink]="['/compras/facturas', row.invoice.id]"
                        [state]="origin.from()"
                        >{{ row.invoice.number }}</a
                      >
                    } @else {
                      {{ row.invoice.number }}
                    }
                  </td>
                  <td class="num cell-nowrap hide-xs">{{ money(row.base) }}</td>
                  <td class="num" data-testid="withholding-amount">
                    <span class="cell-nowrap">{{ money(row.amount) }}</span>
                    @if (row.adjusted) {
                      <bba-status-tag data-testid="withholding-adjusted" tone="warning" [label]="'purchasing.isr.adjusted' | translate" />
                      <bba-info-tip text="purchasing.isr.adjustedTip" [topic]="'purchasing.isr.adjusted' | translate" />
                    }
                  </td>
                  <td class="cell-nowrap hide-xs" data-testid="withholding-due">
                    {{ date(row.dueDate) }}
                    @if (row.overdue) {
                      <bba-status-tag tone="danger" [label]="'purchasing.isr.overdue' | translate" />
                    }
                  </td>
                  <td data-testid="withholding-certificate">
                    @if (row.certificateNumber; as number) {
                      <span class="mono block">{{ number }}</span>
                      <span class="caption text-secondary">{{ date(row.certificateDate ?? '') }}</span>
                    } @else {
                      <span class="text-secondary">—</span>
                    }
                    @if (offered(row)) {
                      <bba-button
                        variant="text"
                        icon="edit"
                        data-testid="register-certificate"
                        [label]="
                          (row.certificateNumber ? 'purchasing.isr.changeCertificate' : 'purchasing.isr.registerCertificate') | translate
                        "
                        [disabled]="acting.running()"
                        (clicked)="openCertificate(row)"
                      />
                    }
                  </td>
                  <td>
                    <bba-status-tag data-testid="withholding-status" [tone]="tone(row.status)" [label]="statusLabel(row.status)" />
                  </td>
                  <td class="cell-nowrap hide-xs">
                    @if (row.satPayment; as sat) {
                      <a class="mono link" data-testid="sat-link" [routerLink]="['/compras/pagos-sat', sat.id]" [state]="origin.from()">{{
                        sat.number
                      }}</a>
                    } @else {
                      <span class="text-secondary">—</span>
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
    .kpis {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(16rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .months {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .month {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-4);
    }
    .month-name {
      font-weight: var(--font-weight-semibold);
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .search {
      flex: 0 1 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .supplier {
      flex: 1 1 16rem;
    }
    .month-filter {
      flex: 0 1 12rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .block {
      display: block;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .supplier-cell {
      font-weight: var(--font-weight-regular);
    }
  `
})
export class IsrWithholdingsPage implements OnInit {
  readonly estado = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly vencidas = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);

  protected readonly canSat = this.session.can('payment.read');
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly canInvoices = this.session.can('supplier_invoice.read');
  /** A write behind a dialog runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly month = new FormControl<string | null>(null);
  protected readonly searchKey = signal(0);
  protected readonly monthOptions: SelectOption[] = monthChoices(todayInGuatemala());
  protected readonly statusOptions: ToggleOption[] = WITHHOLDING_STATUSES.map((value) => ({
    value,
    label: this.label(`withholdingStatus.${value}`, value)
  }));
  private generation = 0;

  private readonly url = computed(() => ({
    estado: this.estado(),
    mes: this.mes(),
    proveedor: this.proveedor(),
    vencidas: this.vencidas(),
    q: this.q(),
    orden: this.orden(),
    pagina: this.pagina()
  }));
  protected readonly statusFilter = computed(() => withholdingStatusesOf(this.estado()));
  protected readonly overdueOnly = computed(() => this.vencidas() === '1');
  protected readonly qFilter = computed(() => paymentSearchOf(this.q()));
  protected readonly sort = computed(() => withholdingSortOf(this.orden()));
  protected readonly page = computed(() => orderPageOf(this.pagina()));
  protected readonly filtered = computed(
    () =>
      this.statusFilter().length > 0 ||
      this.overdueOnly() ||
      !!(idFilterOf(this.proveedor()) || monthFilterOf(this.mes()) || this.qFilter())
  );
  protected readonly list = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.list : null;
  });
  protected readonly summary = computed(() => this.list()?.summary ?? null);
  protected readonly items = computed(() => this.list()?.items ?? []);
  protected readonly hasNext = computed(() => this.list()?.page.hasNext ?? false);

  constructor() {
    effect(() => {
      this.url();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.supplier.setValue(idFilterOf(this.proveedor()), { emitEvent: false });
    this.month.setValue(monthFilterOf(this.mes()), { emitEvent: false });
    this.supplier.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ proveedor: value, pagina: null }));
    this.month.valueChanges
      .pipe(debounceTime(0), takeUntilDestroyed(this.destroy))
      .subscribe((value) => this.navigate({ mes: value, pagina: null }));
    if (this.canSuppliers) void this.loadSupplierChoices();
  }

  protected tone(status: WithholdingStatus) {
    return WITHHOLDING_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`withholdingStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return iso ? formatDate(iso) : '';
  }

  protected monthKey(iso: string): string {
    return monthOf(iso);
  }

  protected monthLabel(iso: string): string {
    return monthText(monthOf(iso));
  }

  protected payable(item: { count: number; total: number }): boolean {
    return monthPayable(item, (permission) => this.session.can(permission));
  }

  protected offered(row: IsrWithholdingResponse): boolean {
    return certificateOffered(row, (permission) => this.session.can(permission));
  }

  protected pickStatuses(statuses: readonly string[]): void {
    const ordered = WITHHOLDING_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: ordered.length > 0 ? ordered.join(',') : null, pagina: null });
  }

  protected toggleOverdue(): void {
    this.navigate({ vencidas: this.overdueOnly() ? null : '1', pagina: null });
  }

  protected search(text: string): void {
    this.navigate({ q: paymentSearchOf(text), pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_WITHHOLDING_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  protected clearFilters(): void {
    this.supplier.setValue(null, { emitEvent: false });
    this.month.setValue(null, { emitEvent: false });
    this.searchKey.update((key) => key + 1);
    this.navigate({ estado: null, mes: null, proveedor: null, vencidas: null, q: null, pagina: null });
  }

  protected goToSatPayments(): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos-sat']));
  }

  /** UC-PAY-020: "Pagar a SAT" opens the preparation on the month. */
  protected payMonth(month: string): void {
    void this.origin.open(this.router.createUrlTree(['/compras/pagos-sat/nuevo'], { queryParams: { mes: monthOf(month) } }));
  }

  /** UC-PAY-017: the dialog answers the saved row, or `'reload'` when the row changed elsewhere. */
  protected openCertificate(row: IsrWithholdingResponse): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const answer = await firstValueFrom(
        this.dialog
          .open<CertificateDialog, CertificateDialogData, IsrWithholdingResponse | 'reload'>(CertificateDialog, {
            ...dialogSize('md'),
            data: { withholding: row }
          })
          .afterClosed()
      );
      if (!answer) return;
      if (answer !== 'reload')
        this.toast.success(answer.certificateNumber ? 'purchasing.certificate.saved' : 'purchasing.certificate.cleared', {
          number: answer.certificateNumber ?? ''
        });
      await this.reload();
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every supplier, stopped ones too (their withholdings stay listed); a failure leaves the filter empty. */
  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
    } catch {
      this.supplierChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const list = await firstValueFrom(this.api.listIsrWithholdings({ query: isrListQuery(this.url(), SIZE) }));
      if (generation === this.generation) this.load.set({ state: 'ready', list });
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
