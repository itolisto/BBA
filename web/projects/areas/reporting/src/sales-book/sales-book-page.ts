import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { SalesBookResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { PRINT_MAX_ROWS } from '../shared/date-range-page';
import { pagesAgree, readWholeMonth } from '../shared/print-pages';
import { Loader } from '../shared/loader';
import { lastOfMonth, yearMonth } from '../shared/months';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { type BookMonth, bookMonth, bookMonths, bookYears } from './sales-book-month';

interface Book {
  readonly answer: SalesBookResponse;
  /** Every page is on screen (loaded for print). */
  readonly whole: boolean;
}

const SIZE = 50;
const ALL_SIZE = 200;

/**
 * "Libro de ventas" (UC-SAL-005): the DTEs the company obtained in one month (certified, cancellation pending, cancelled), oldest
 * first by date and then the DTE's series and number, with the receiver as issued, the taxed bases of goods and services, the
 * exempt amount, exports, the IVA and the total; a cancelled DTE reads "Anulada" with dashes and is not summed. The month's summary
 * closes it. The month is in the URL (`?anio=2026&mes=11&pagina=2`), the current one by default, never before January 2026 nor
 * after this month. "Imprimir" loads every page first (the heading "REGISTRO DE VENTAS"); "Descargar CSV" is the same request as a
 * file. A row's internal number opens the sale for who holds `sale.read` (a route of the sales area, never its code).
 */
@Component({
  selector: 'bba-sales-book-page',
  imports: [
    RouterLink,
    ReportHeaderComponent,
    SelectComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  // Thirteen columns: the sheets are landscape (`_print.scss`).
  host: { class: 'print-landscape' },
  templateUrl: './sales-book-page.html',
  styleUrl: './sales-book-page.scss'
})
export class SalesBookPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(SalApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  private readonly today = todayInGuatemala();
  protected readonly canSales = this.session.can('sale.read');
  protected readonly loader = new Loader<Book>();
  protected readonly book = computed(() => this.loader.data);
  protected readonly year = new FormControl<string | null>(null);
  protected readonly month = new FormControl<string | null>(null);
  protected readonly amount = amountOrDash;
  protected readonly formatMoney = formatMoney;
  protected readonly formatDate = formatDate;
  protected readonly formatCount = formatCount;

  protected readonly chosen = computed<BookMonth>(() => bookMonth(this.anio(), this.mes(), this.today), {
    equal: (one, other) => one.year === other.year && one.month === other.month
  });
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly years = computed<SelectOption[]>(() =>
    bookYears(this.today).map((year) => ({ value: String(year), label: String(year) }))
  );
  protected readonly months = computed<SelectOption[]>(() =>
    bookMonths(this.chosen().year, this.today).map((month) => ({
      value: String(month),
      label: this.translate.instant(`reporting.month.${month}`) as string
    }))
  );
  protected readonly csv = computed<CsvRequest>(() => ({
    path: 'sales-book',
    query: { year: this.chosen().year, month: this.chosen().month }
  }));
  protected readonly prepare = (): Promise<boolean> => this.loadAll();
  /** The printed period line: "REGISTRO DE VENTAS · OPERACIÓN DEL MES · 01/11/2026 AL 30/11/2026". */
  protected readonly periodText = computed(() => {
    const first = `${yearMonth(this.chosen().year, this.chosen().month)}-01`;
    return this.translate.instant('reporting.salesBook.period', { from: formatDate(first), to: formatDate(lastOfMonth(first)) }) as string;
  });

  constructor() {
    effect(() => {
      const chosen = this.chosen();
      this.year.setValue(String(chosen.year), { emitEvent: false });
      this.month.setValue(String(chosen.month), { emitEvent: false });
    });
    effect(() => {
      this.chosen();
      this.page();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.year.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      // A year whose months stop before the chosen one (this year) takes its last allowed month.
      const allowed = bookMonths(Number(value), this.today);
      const month = Math.min(this.chosen().month, allowed[allowed.length - 1] ?? 1);
      this.navigate({ anio: value, mes: month, pagina: null });
    });
    this.month.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ mes: value, pagina: null }));
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private fetch(page: number, size: number): Promise<SalesBookResponse> {
    const { year, month } = this.chosen();
    return firstValueFrom(this.api.getSalesBook({ query: { year, month, page, size } }));
  }

  protected async reload(): Promise<void> {
    await this.loader.run(async () => ({ answer: await this.fetch(this.page(), SIZE), whole: false }));
  }

  /**
   * Before printing: every row of the month on screen, or a refusal when there are too many to print from here or when the month
   * changed while its pages were read and again on a second reading (`readWholeMonth`: the pages must agree, so the paper never
   * stitches two states of the month; the security review of slice 11a-1, L2).
   */
  private async loadAll(): Promise<boolean> {
    const current = this.book();
    if (!current) return false;
    if (current.whole || (this.page() === 1 && !current.answer.page.hasNext)) return true;
    try {
      const read = await readWholeMonth(
        (page) => this.fetch(page, ALL_SIZE),
        (pages) =>
          pagesAgree(
            pages.map((answer) => ({ ids: answer.items.map((row) => row.saleId), summary: answer.summary })),
            (summary) => summary.validCount + summary.cancelledCount + summary.reversalCount
          ),
        PRINT_MAX_ROWS
      );
      if (read.kind !== 'pages') {
        this.toast.error(read.kind === 'tooLarge' ? 'reporting.common.tooLargeToPrint' : 'reporting.common.changedWhilePrinting');
        return false;
      }
      const last = read.pages[read.pages.length - 1];
      const items = read.pages.flatMap((answer) => answer.items);
      this.loader.update(() => ({ answer: { ...last, items, page: { ...last.page, hasNext: false } }, whole: true }));
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    }
  }
}
