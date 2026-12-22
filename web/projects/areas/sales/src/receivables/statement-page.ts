import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { MatIcon } from '@angular/material/icon';
import type { CustomerStatementResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { SalApi } from '@bba/api/sal';
import { type ApiError, FileDownload, OriginNav, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  InfoTipComponent,
  KpiTileComponent,
  PrintHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { dateFilterOf } from '../sale-rules';
import {
  FIRST_STATEMENT_DATE,
  documentRoute,
  movementKindKey,
  pastDueTone,
  statementCustomerOf,
  statementFileName,
  statementProblem,
  statementQuery,
  statementRange
} from '../statement-rules';
import { loadCustomers } from '../sales/sale-choices';

type Load =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: CustomerStatementResponse };

/**
 * "Estado de cuenta" of a customer (UC-SAL-025, BR-SAL-032), for who holds `sale.read` and `receipt.read`: the opening (the aging's
 * total the day before the range), every movement of the range with its running balance, the totals and the closing (the aging's
 * total at its end), then the sales still open with their days past due in the aging's tones. The customer and the range are in the
 * URL (`?cliente=&desde=&hasta=`; without dates the API reads from the 1st of January to today, A1); a range the API would refuse
 * (E3) is named in a banner and not sent. The customer is chosen in a combobox for who holds `customer.read`; without it the page
 * still reads the customer of the URL (the aging's and the customer page's links). "Imprimir" prints the page (A3) with the customer
 * and the range in its heading; "Descargar CSV" asks the API for the same statement as a file (A2).
 */
@Component({
  selector: 'bba-customer-statement-page',
  imports: [
    RouterLink,
    MatIcon,
    PrintHeaderComponent,
    BannerComponent,
    ButtonComponent,
    FiltersBarComponent,
    ComboboxComponent,
    DateInputComponent,
    InfoTipComponent,
    KpiTileComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  template: `
    <a class="back link no-print" data-testid="page-back" [routerLink]="backTree">
      <mat-icon aria-hidden="true">arrow_back</mat-icon>{{ 'ui.pageHeader.backTo' | translate: { label: back.label } }}
    </a>
    <bba-print-header
      [title]="'sales.statement.title' | translate"
      [subtitle]="'sales.statement.subtitle' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'sales.statement.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
    </bba-print-header>

    <bba-filters-bar class="no-print" [active]="dated()" (clear)="clearRange()">
      @if (canCustomers) {
        <bba-combobox
          class="customer"
          data-testid="statement-customer"
          [label]="'sales.statement.customer' | translate"
          [control]="customer"
          [options]="customerChoices()"
          name="cliente"
        />
      }
      <bba-date-input
        class="date"
        data-testid="from"
        [label]="'sales.statement.from' | translate"
        [control]="fromControl"
        [min]="firstDate"
        [max]="today"
        name="desde"
      />
      <bba-date-input
        class="date"
        data-testid="to"
        [label]="'sales.statement.to' | translate"
        [control]="toControl"
        [min]="firstDate"
        [max]="today"
        name="hasta"
      />
    </bba-filters-bar>

    @if (problem(); as problem) {
      <bba-banner class="no-print" tone="warning" data-testid="range-problem">{{
        'sales.statement.rangeProblem.' + problem | translate
      }}</bba-banner>
    }

    @switch (load().state) {
      @case ('idle') {
        @if (!customerId()) {
          <bba-empty-state
            icon="badge"
            data-testid="choose-customer"
            [title]="'sales.statement.chooseTitle' | translate"
            [body]="(canCustomers ? 'sales.statement.chooseBody' : 'sales.statement.chooseBodyNoList') | translate"
          />
        }
      }
      @case ('loading') {
        <bba-spinner [label]="'sales.statement.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <p class="party" data-testid="statement-party">
            <span class="name">{{ a.customer.legalName }}</span>
            <span class="text-secondary mono">{{ a.customer.code }}</span>
            <span class="text-secondary">{{ 'sales.statement.nit' | translate: { nit: a.customer.nit } }}</span>
            <span class="text-secondary">{{ range(a.from, a.to) }}</span>
          </p>

          <div class="tiles" data-testid="statement-tiles">
            <bba-kpi-tile
              data-testid="tile-opening"
              [label]="'sales.statement.opening' | translate"
              [value]="'Q ' + money(a.openingBalance)"
            >
              <bba-info-tip text="sales.statement.tip.opening" [topic]="'sales.statement.opening' | translate" />
            </bba-kpi-tile>
            <bba-kpi-tile
              data-testid="tile-charges"
              [label]="'sales.statement.charges' | translate"
              [value]="'Q ' + money(a.totals.charges)"
            />
            <bba-kpi-tile
              data-testid="tile-credits"
              [label]="'sales.statement.credits' | translate"
              [value]="'Q ' + money(a.totals.credits)"
            />
            <bba-kpi-tile
              data-testid="tile-closing"
              [label]="'sales.statement.closing' | translate"
              [value]="'Q ' + money(a.closingBalance)"
            >
              <bba-info-tip text="sales.statement.tip.closing" [topic]="'sales.statement.closing' | translate" />
            </bba-kpi-tile>
          </div>

          <h2 class="text-section">{{ 'sales.statement.movements' | translate }}</h2>
          <bba-table data-testid="statement-movements" [label]="('sales.statement.movements' | translate) + ', ' + range(a.from, a.to)">
            <thead>
              <tr>
                <th scope="col">{{ 'sales.statement.date' | translate }}</th>
                <th scope="col">{{ 'sales.statement.kindColumn' | translate }}</th>
                <th scope="col">{{ 'sales.statement.document' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'sales.statement.reference' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'sales.statement.dueDate' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.statement.charge' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.statement.credit' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.statement.balance' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              <tr class="computed" data-testid="opening-row">
                <td class="cell-nowrap">{{ date(a.from) }}</td>
                <th scope="row" colspan="2">{{ 'sales.statement.opening' | translate }}</th>
                <td class="hide-xs"></td>
                <td class="hide-xs"></td>
                <td class="num"></td>
                <td class="num"></td>
                <td class="num cell-nowrap">{{ money(a.openingBalance) }}</td>
              </tr>
              @for (movement of a.movements; track $index) {
                <tr [attr.data-number]="movement.number" [attr.data-kind]="movement.kind">
                  <td class="cell-nowrap">{{ date(movement.date) }}</td>
                  <td>{{ kindLabel(movement.kind) }}</td>
                  <td class="cell-nowrap">
                    <a class="mono link" data-testid="document-link" [routerLink]="route(movement)" [state]="origin.from()">{{
                      movement.number
                    }}</a>
                  </td>
                  <td class="mono hide-xs">{{ movement.reference ?? '' }}</td>
                  <td class="cell-nowrap hide-xs">{{ movement.dueDate ? date(movement.dueDate) : '' }}</td>
                  <td class="num cell-nowrap" data-testid="charge">{{ amount(movement.charge) }}</td>
                  <td class="num cell-nowrap" data-testid="credit">{{ amount(movement.credit) }}</td>
                  <td class="num cell-nowrap" data-testid="balance">{{ money(movement.balance) }}</td>
                </tr>
              } @empty {
                <tr data-testid="no-movements">
                  <td colspan="8" class="text-secondary">{{ 'sales.statement.noMovements' | translate }}</td>
                </tr>
              }
            </tbody>
            <tfoot>
              <tr class="totals" data-testid="closing-row">
                <td class="cell-nowrap">{{ date(a.to) }}</td>
                <th scope="row" colspan="2">{{ 'sales.statement.totalsRow' | translate }}</th>
                <td class="hide-xs"></td>
                <td class="hide-xs"></td>
                <td class="num cell-nowrap">{{ money(a.totals.charges) }}</td>
                <td class="num cell-nowrap">{{ money(a.totals.credits) }}</td>
                <td class="num cell-nowrap">{{ money(a.closingBalance) }}</td>
              </tr>
            </tfoot>
          </bba-table>

          <h2 class="text-section">{{ 'sales.statement.openDocuments' | translate }}</h2>
          @if (a.openDocuments.length === 0) {
            <p class="text-secondary" data-testid="no-open-documents">{{ 'sales.statement.noOpenDocuments' | translate }}</p>
          } @else {
            <bba-table data-testid="statement-open" [label]="'sales.statement.openDocuments' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.statement.invoice' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'sales.statement.date' | translate }}</th>
                  <th scope="col">{{ 'sales.statement.dueDate' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'sales.statement.total' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.statement.openBalance' | translate }}</th>
                  <th scope="col" class="num">
                    {{ 'sales.statement.daysPastDue' | translate
                    }}<bba-info-tip text="sales.statement.tip.daysPastDue" [topic]="'sales.statement.daysPastDue' | translate" />
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (document of a.openDocuments; track document.id) {
                  <tr [attr.data-number]="document.number">
                    <th scope="row" class="cell-nowrap">
                      <a class="mono link" [routerLink]="['/ventas', document.id]" [state]="origin.from()">{{ document.number }}</a>
                    </th>
                    <td class="cell-nowrap hide-xs">{{ date(document.date) }}</td>
                    <td class="cell-nowrap">{{ date(document.dueDate) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ money(document.total) }}</td>
                    <td class="num cell-nowrap" data-testid="open-balance">{{ money(document.balance) }}</td>
                    <td
                      class="num"
                      data-testid="days-past-due"
                      [class.tone-warning]="tone(document.daysPastDue) === 'warning'"
                      [class.tone-danger]="tone(document.daysPastDue) === 'danger'"
                    >
                      {{ document.daysPastDue }}
                    </td>
                  </tr>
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
    .customer {
      flex: 1 1 18rem;
    }
    .date {
      flex: 0 0 11rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .party {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: var(--space-1) var(--space-3);
      margin: 0;
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.down(sm) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    h2 {
      margin: 0;
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      align-self: flex-start;
    }
    /* The opening and the closing are computed, not documents: set apart as the books' rows are. */
    .computed th,
    .computed td,
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    /* UC-SAL-006 step 5's tones: the column's heading says what the figure is. */
    .tone-warning {
      color: var(--warning);
      font-weight: var(--font-weight-semibold);
    }
    .tone-danger {
      color: var(--danger);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class CustomerStatementPage implements OnInit {
  readonly cliente = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly customers = inject(CliApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: "Volver a <the page that opened this one>" (the aging, the customer's page), else the aging. Read once, at build. */
  protected readonly back = this.origin.back({
    url: '/ventas/cuentas-por-cobrar',
    label: this.translate.instant('sales.receivables.title') as string
  });
  protected readonly backTree = this.router.parseUrl(this.back.url);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_STATEMENT_DATE;
  protected readonly canCustomers = this.session.can('customer.read');
  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly downloading = signal(false);
  protected readonly customerChoices = signal<ComboOption[]>([]);
  protected readonly customer = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  private readonly url = computed(() => ({ cliente: this.cliente(), desde: this.desde(), hasta: this.hasta() }));
  protected readonly customerId = computed(() => statementCustomerOf(this.url()));
  /** The range the API will read (A1), checked before it is sent (E3). */
  protected readonly asked = computed(() => statementRange(this.url(), this.today));
  protected readonly problem = computed(() => statementProblem(this.asked(), this.today));
  protected readonly dated = computed(() => !!(dateFilterOf(this.desde()) || dateFilterOf(this.hasta())));
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  /** The printed heading's cut: the customer and the range the API answered (A3). */
  protected readonly cut = computed(() => {
    const answer = this.answer();
    if (!answer) return '';
    return `${answer.customer.legalName} (${answer.customer.code}) · ${this.range(answer.from, answer.to)}`;
  });

  constructor() {
    // The box names the customer of the URL, also after Back or a link from another page.
    effect(() => {
      const id = this.customerId();
      untracked(() => this.customer.setValue(id, { emitEvent: false }));
    });
    effect(() => {
      const range = this.asked();
      this.fromControl.setValue(range.from, { emitEvent: false });
      this.toControl.setValue(range.to, { emitEvent: false });
    });
    effect(() => {
      this.customerId();
      this.asked();
      this.problem();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.customer.setValue(this.customerId(), { emitEvent: false });
    this.customer.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Typing in the box empties the choice (null) before another is picked: only a choice, or an emptied box, changes the page.
      if (value !== null || this.customerId() !== null) this.navigate({ cliente: value });
    });
    // A date reaches the URL only when it is complete and real; an emptied or half-typed box keeps the range it had ("Limpiar"
    // of the filters bar goes back to the default, A1).
    this.fromControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (dateFilterOf(value)) this.navigate({ desde: value });
    });
    this.toControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (dateFilterOf(value)) this.navigate({ hasta: value });
    });
    if (this.canCustomers) void this.loadCustomerChoices();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** A charge or a credit: "—" for the side a movement does not touch. */
  protected amount(cents: number): string {
    return cents === 0 ? '—' : formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected range(from: string, to: string): string {
    return this.translate.instant('sales.statement.range', { from: formatDate(from), to: formatDate(to) }) as string;
  }

  /** The kind's label, or its raw code when it has none. */
  protected kindLabel(kind: string): string {
    const key = movementKindKey(kind);
    const label = this.translate.instant(key) as string;
    return label === key ? kind : label;
  }

  protected route = documentRoute;

  protected tone(days: number): 'warning' | 'danger' | null {
    return pastDueTone(days);
  }

  protected clearRange(): void {
    this.navigate({ desde: null, hasta: null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  /** Every customer: a stopped one still has its statement. */
  private async loadCustomerChoices(): Promise<void> {
    try {
      const customers = await loadCustomers(this.customers);
      this.customerChoices.set(customers.map((customer) => ({ value: customer.id, code: customer.code, label: customer.legalName })));
      // The customer of the URL shows in the box once its name is known.
      this.customer.setValue(this.customerId(), { emitEvent: false });
    } catch {
      this.customerChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const id = this.customerId();
    if (!id || this.problem()) {
      this.load.set({ state: 'idle' });
      return;
    }
    // Another customer or range: never the previous one's figures under the new choice.
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getCustomerAccountStatement({ path: { id }, query: statementQuery(this.url()) }));
      if (generation === this.generation) this.load.set({ state: 'ready', answer });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** A2: the same request as text/csv; the API names the file and writes `report.export`. */
  protected async download(): Promise<void> {
    const answer = this.answer();
    if (this.downloading() || !answer) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        `/api/v1/customers/${encodeURIComponent(answer.customer.id)}/account-statement`,
        { from: answer.from, to: answer.to },
        'text/csv',
        statementFileName(answer.from, answer.to)
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
