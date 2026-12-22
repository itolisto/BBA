import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { BookEntry, JournalBookResponse } from '@bba/api';
import { FinApi } from '@bba/api/fin';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { SessionStore, errorKey, toApiError, OriginNav } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { amountOrDash } from '../shared/amounts';
import { DateRangePage, PRINT_MAX_ROWS } from '../shared/date-range-page';
import { type DimensionParams, DimensionFilterComponent, dimensionQuery } from '../shared/dimension-filter';
import { Loader } from '../shared/loader';
import { firstOfMonth, lastOfMonth } from '../shared/months';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';

interface Book {
  readonly items: BookEntry[];
  readonly totals: JournalBookResponse['totals'];
  /** The answer is of the lines that carry the chosen dimension values only (BR-FIN-016). */
  readonly filtered: boolean;
  readonly next: string | null;
}

const SIZE = 50;

/**
 * The journal book (UC-FIN-002): every entry of a range of dates, oldest first, each with its lines; voided entries and their
 * reversals are both there. Further pages follow the API's cursor ("Cargar más"); printing loads the rest first. The range is in
 * the URL (`?desde=2026-11-01&hasta=2026-11-30`) and defaults to the current month. The four dimension filters (BR-FIN-016) are in
 * the URL too (`?region=&sucursal=&centro=&linea=`): the book then holds the lines that carry them, each entry's sums are not shown
 * (they are the whole entry's) and a new filter starts from the first page, because a cursor of another filter is refused.
 */
@Component({
  selector: 'bba-journal-book-page',
  imports: [
    ReportHeaderComponent,
    DateInputComponent,
    DimensionFilterComponent,
    TableComponent,
    ButtonComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './journal-book-page.html',
  styleUrl: './journal-book-page.scss'
})
export class JournalBookPage extends DateRangePage {
  protected readonly origin = inject(OriginNav);
  /** The dimension filters of BR-FIN-016. */
  readonly region = input<string | undefined>();
  readonly sucursal = input<string | undefined>();
  readonly centro = input<string | undefined>();
  readonly linea = input<string | undefined>();

  private readonly api = inject(FinApi);
  /** BR-FIN-001, BR-APR-005: the entry's page and the register's search need `journal.read`, which `report.read` alone does not give. */
  protected readonly session = inject(SessionStore);

  protected readonly oneYear = false;
  protected readonly loader = new Loader<Book>();
  protected readonly book = computed(() => {
    const load = this.loader.load();
    return load.state === 'ready' ? load.data : null;
  });
  protected readonly loadingMore = signal(false);
  protected readonly dimensions = computed<DimensionParams>(() => ({
    region: this.region() ?? null,
    sucursal: this.sucursal() ?? null,
    centro: this.centro() ?? null,
    linea: this.linea() ?? null
  }));
  private readonly query = computed(() => ({ from: this.from(), to: this.to(), ...dimensionQuery(this.dimensions()) }));
  protected readonly csv = computed<CsvRequest | null>(() => (this.problem() ? null : { path: 'journal-book', query: this.query() }));
  protected readonly prepare = (): Promise<boolean> => this.loadAll();
  protected formatMoney = formatMoney;
  protected formatDate = formatDate;
  protected amount = amountOrDash;

  constructor() {
    super();
    effect(() => {
      this.query();
      untracked(() => void this.reload());
    });
  }

  protected setDimensions(params: DimensionParams): void {
    this.navigate({ ...params });
  }

  protected defaultFrom(): string {
    return firstOfMonth(this.today);
  }

  protected defaultTo(): string {
    return lastOfMonth(this.today);
  }

  protected async reload(): Promise<void> {
    if (this.problem()) return this.loader.idle();
    await this.loader.run(async () => {
      const answer = await this.page(null);
      return { items: answer.items, totals: answer.totals, filtered: answer.filtered, next: answer.page.nextCursor ?? null };
    });
  }

  private page(cursor: string | null): Promise<JournalBookResponse> {
    return firstValueFrom(this.api.getJournalBook({ query: { ...this.query(), size: SIZE, ...(cursor ? { cursor } : {}) } }));
  }

  /** The next page, appended. A failure is said in a toast and what is on screen stays. */
  protected async loadMore(): Promise<boolean> {
    const next = this.book()?.next;
    if (!next || this.loadingMore()) return false;
    this.loadingMore.set(true);
    try {
      const answer = await this.page(next);
      this.loader.update((book) => ({
        items: [...book.items, ...answer.items],
        totals: answer.totals,
        filtered: answer.filtered,
        next: answer.page.nextCursor ?? null
      }));
      return true;
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      return false;
    } finally {
      this.loadingMore.set(false);
    }
  }

  /** Before printing: the whole range on screen, or a refusal when it is too large to print from here. */
  private async loadAll(): Promise<boolean> {
    while (this.book()?.next) {
      const lines = this.book()!.items.reduce((sum, entry) => sum + entry.lines.length + 1, 0);
      if (lines > PRINT_MAX_ROWS) {
        this.toast.error('reporting.common.tooLargeToPrint');
        return false;
      }
      if (!(await this.loadMore())) return false;
    }
    return this.book() !== null;
  }

  /** "Consultar partidas" (UC-JRN-002 A2): the register, with its search box ready. */
  protected searchEntries(): void {
    void this.router.navigate(['/contabilidad/partidas'], { queryParams: { buscar: 1 } });
  }
}
