import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SupplierStatementResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { SupApi } from '@bba/api/sup';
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
import {
  FIRST_STATEMENT_DATE,
  realDateOf,
  documentRoute,
  movementKindKey,
  pastDueTone,
  statementSupplierOf,
  statementFileName,
  statementProblem,
  statementQuery,
  statementRange
} from '../statement-rules';
import { loadSuppliers, supplierOptions } from '@bba/widgets';

type Load =
  { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: SupplierStatementResponse };

/**
 * "Estado de cuenta" of a supplier (UC-PAY-030, BR-PAY-040), for who holds `supplier_invoice.read` and `payment.read`; the twin of
 * the customer's (UC-SAL-025): the opening (the payables aging's total the day before the range), every invoice and posted payment
 * of the range and their voids with the running balance, the totals and the closing (the aging's total at its end), then the
 * invoices still open with their DTE and days past due in the agings' tones. The supplier and the range are in the URL
 * (`?proveedor=&desde=&hasta=`; without dates the API reads from the 1st of January to today, A1); a range the API would refuse (E3)
 * is named in a banner and not sent. The supplier is chosen in a combobox for who holds `supplier.read`; without it the page still
 * reads the supplier of the URL (the aging's and the supplier page's links). "Imprimir" prints the page (A3) with the supplier and
 * the range in its heading; "Descargar CSV" asks the API for the same statement as a file (A2).
 */
@Component({
  selector: 'bba-supplier-statement-page',
  imports: [
    RouterLink,
    PrintHeaderComponent,
    BannerComponent,
    ButtonComponent,
    FiltersBarComponent,
    ComboboxComponent,
    DateInputComponent,
    KpiTileComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="'purchasing.statement.title' | translate"
      [subtitle]="'purchasing.statement.subtitle' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="csv"
        [label]="'purchasing.statement.csv' | translate"
        [loading]="downloading()"
        [disabled]="load().state !== 'ready'"
        (clicked)="download()"
      />
    </bba-print-header>

    <bba-filters-bar class="no-print" [active]="dated()" (clear)="clearRange()">
      @if (canSuppliers) {
        <bba-combobox
          class="supplier"
          data-testid="statement-supplier"
          [label]="'purchasing.statement.supplier' | translate"
          [control]="supplier"
          [options]="supplierChoices()"
          name="proveedor"
        />
      }
      <bba-date-input
        class="date"
        data-testid="from"
        [label]="'purchasing.statement.from' | translate"
        [control]="fromControl"
        [min]="firstDate"
        [max]="today"
        name="desde"
      />
      <bba-date-input
        class="date"
        data-testid="to"
        [label]="'purchasing.statement.to' | translate"
        [control]="toControl"
        [min]="firstDate"
        [max]="today"
        name="hasta"
      />
    </bba-filters-bar>

    @if (problem(); as problem) {
      <bba-banner class="no-print" tone="warning" data-testid="range-problem">{{
        'purchasing.statement.rangeProblem.' + problem | translate
      }}</bba-banner>
    }

    @switch (load().state) {
      @case ('idle') {
        @if (!supplierId()) {
          <bba-empty-state
            icon="list_alt"
            data-testid="choose-supplier"
            [title]="'purchasing.statement.chooseTitle' | translate"
            [body]="(canSuppliers ? 'purchasing.statement.chooseBody' : 'purchasing.statement.chooseBodyNoList') | translate"
          />
        }
      }
      @case ('loading') {
        <bba-spinner [label]="'purchasing.statement.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as a) {
          <p class="party" data-testid="statement-party">
            <span class="name">{{ a.supplier.legalName }}</span>
            <span class="text-secondary mono">{{ a.supplier.code }}</span>
            <span class="text-secondary">{{ 'purchasing.statement.nit' | translate: { nit: a.supplier.nit } }}</span>
            <span class="text-secondary">{{ range(a.from, a.to) }}</span>
          </p>

          <div class="tiles" data-testid="statement-tiles">
            <bba-kpi-tile
              data-testid="tile-opening"
              [label]="'purchasing.statement.opening' | translate"
              [value]="'Q ' + money(a.openingBalance)"
            />
            <bba-kpi-tile
              data-testid="tile-charges"
              [label]="'purchasing.statement.charges' | translate"
              [value]="'Q ' + money(a.totals.charges)"
            />
            <bba-kpi-tile
              data-testid="tile-credits"
              [label]="'purchasing.statement.credits' | translate"
              [value]="'Q ' + money(a.totals.credits)"
            />
            <bba-kpi-tile
              data-testid="tile-closing"
              [label]="'purchasing.statement.closing' | translate"
              [value]="'Q ' + money(a.closingBalance)"
            />
          </div>

          <h2 class="text-section">{{ 'purchasing.statement.movements' | translate }}</h2>
          <bba-table
            data-testid="statement-movements"
            [label]="('purchasing.statement.movements' | translate) + ', ' + range(a.from, a.to)"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'purchasing.statement.date' | translate }}</th>
                <th scope="col">{{ 'purchasing.statement.kindColumn' | translate }}</th>
                <th scope="col">{{ 'purchasing.statement.document' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.statement.reference' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'purchasing.statement.dueDate' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.statement.charge' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.statement.credit' | translate }}</th>
                <th scope="col" class="num">{{ 'purchasing.statement.balance' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              <tr class="computed" data-testid="opening-row">
                <td class="cell-nowrap">{{ date(a.from) }}</td>
                <th scope="row" colspan="2">{{ 'purchasing.statement.opening' | translate }}</th>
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
                  <td colspan="8" class="text-secondary">{{ 'purchasing.statement.noMovements' | translate }}</td>
                </tr>
              }
            </tbody>
            <tfoot>
              <tr class="totals" data-testid="closing-row">
                <td class="cell-nowrap">{{ date(a.to) }}</td>
                <th scope="row" colspan="2">{{ 'purchasing.statement.totalsRow' | translate }}</th>
                <td class="hide-xs"></td>
                <td class="hide-xs"></td>
                <td class="num cell-nowrap">{{ money(a.totals.charges) }}</td>
                <td class="num cell-nowrap">{{ money(a.totals.credits) }}</td>
                <td class="num cell-nowrap">{{ money(a.closingBalance) }}</td>
              </tr>
            </tfoot>
          </bba-table>

          <h2 class="text-section">{{ 'purchasing.statement.openDocuments' | translate }}</h2>
          @if (a.openDocuments.length === 0) {
            <p class="text-secondary" data-testid="no-open-documents">{{ 'purchasing.statement.noOpenDocuments' | translate }}</p>
          } @else {
            <bba-table data-testid="statement-open" [label]="'purchasing.statement.openDocuments' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'purchasing.statement.invoice' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.statement.dte' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'purchasing.statement.date' | translate }}</th>
                  <th scope="col">{{ 'purchasing.statement.dueDate' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.statement.total' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.statement.openBalance' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.statement.daysPastDue' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (document of a.openDocuments; track document.id) {
                  <tr [attr.data-number]="document.number">
                    <th scope="row" class="cell-nowrap">
                      <a class="mono link" [routerLink]="['/compras/facturas', document.id]" [state]="origin.from()">{{
                        document.number
                      }}</a>
                    </th>
                    <td class="mono cell-nowrap hide-xs" data-testid="open-dte">{{ document.dte }}</td>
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
    .supplier {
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
    /* The opening and the closing are computed, not documents: set apart as the books' rows are. */
    .computed th,
    .computed td,
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    /* The agings' tones (UC-SAL-006 step 5): the column's heading says what the figure is. */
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
export class SupplierStatementPage implements OnInit {
  readonly proveedor = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();

  private readonly api = inject(PayApi);
  private readonly suppliers = inject(SupApi);
  private readonly files = inject(FileDownload);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = FIRST_STATEMENT_DATE;
  protected readonly canSuppliers = this.session.can('supplier.read');
  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly downloading = signal(false);
  protected readonly supplierChoices = signal<ComboOption[]>([]);
  protected readonly supplier = new FormControl<string | null>(null);
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  private generation = 0;

  private readonly url = computed(() => ({ proveedor: this.proveedor(), desde: this.desde(), hasta: this.hasta() }));
  protected readonly supplierId = computed(() => statementSupplierOf(this.url()));
  /** The range the API will read (A1), checked before it is sent (E3). */
  protected readonly asked = computed(() => statementRange(this.url(), this.today));
  protected readonly problem = computed(() => statementProblem(this.asked(), this.today));
  protected readonly dated = computed(() => !!(realDateOf(this.desde()) || realDateOf(this.hasta())));
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  /** The printed heading's cut: the supplier and the range the API answered (A3). */
  protected readonly cut = computed(() => {
    const answer = this.answer();
    if (!answer) return '';
    return `${answer.supplier.legalName} (${answer.supplier.code}) · ${this.range(answer.from, answer.to)}`;
  });

  constructor() {
    // The box names the supplier of the URL, also after Back or a link from another page.
    effect(() => {
      const id = this.supplierId();
      untracked(() => this.supplier.setValue(id, { emitEvent: false }));
    });
    effect(() => {
      const range = this.asked();
      this.fromControl.setValue(range.from, { emitEvent: false });
      this.toControl.setValue(range.to, { emitEvent: false });
    });
    effect(() => {
      this.supplierId();
      this.asked();
      this.problem();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.supplier.setValue(this.supplierId(), { emitEvent: false });
    this.supplier.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // Typing in the box empties the choice (null) before another is picked: only a choice, or an emptied box, changes the page.
      if (value !== null || this.supplierId() !== null) this.navigate({ proveedor: value });
    });
    // A date reaches the URL only when it is complete and real; an emptied or half-typed box keeps the range it had ("Limpiar"
    // of the filters bar goes back to the default, A1).
    this.fromControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (realDateOf(value)) this.navigate({ desde: value });
    });
    this.toControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (realDateOf(value)) this.navigate({ hasta: value });
    });
    if (this.canSuppliers) void this.loadSupplierChoices();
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
    return this.translate.instant('purchasing.statement.range', { from: formatDate(from), to: formatDate(to) }) as string;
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

  /** Every supplier: a deactivated one still has its statement. */
  private async loadSupplierChoices(): Promise<void> {
    try {
      this.supplierChoices.set(supplierOptions(await loadSuppliers(this.suppliers)));
      // The supplier of the URL shows in the box once its name is known.
      this.supplier.setValue(this.supplierId(), { emitEvent: false });
    } catch {
      this.supplierChoices.set([]);
    }
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    const id = this.supplierId();
    if (!id || this.problem()) {
      this.load.set({ state: 'idle' });
      return;
    }
    // Another supplier or range: never the previous one's figures under the new choice.
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.getSupplierAccountStatement({ path: { id }, query: statementQuery(this.url()) }));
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
        `/api/v1/suppliers/${encodeURIComponent(answer.supplier.id)}/account-statement`,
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
