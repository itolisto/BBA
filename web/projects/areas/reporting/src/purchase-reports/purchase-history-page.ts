import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { PurchaseHistoryItem } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, toApiError, OriginNav } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SearchComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatDate,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { isIsoDate } from '../shared/months';
import { datesText } from '../shared/range-text';
import { ReportHeaderComponent } from '../shared/report-header';
import { historyFrom, purchaseRangeProblem } from './purchase-reports';

interface History {
  readonly items: PurchaseHistoryItem[];
  readonly page: number;
  readonly hasNext: boolean;
}

const SIZE = 50;
const MAX_Q = 100;

/**
 * "Historial de compras" (UC-INV-038, BR-INV-035): the inventory lines of the posted supplier invoices of a range, newest first,
 * with the price per presentation (IVA included) and the net unit cost per base unit. The range and the search are in the URL
 * (`?desde=&hasta=&q=`, the last 90 days by default; `proveedor` and `articulo`, ids, narrow it further when a link brings them);
 * "Cargar más" appends the next page. An invoice's number opens it (a route of the purchasing area). No CSV: the API offers none.
 */
@Component({
  selector: 'bba-purchase-history-page',
  imports: [
    RouterLink,
    ReportHeaderComponent,
    DateInputComponent,
    SearchComponent,
    BannerComponent,
    ButtonComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'print-landscape' },
  templateUrl: './purchase-history-page.html',
  styleUrl: './purchase-reports.scss'
})
export class PurchaseHistoryPage implements OnInit {
  protected readonly origin = inject(OriginNav);
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly proveedor = input<string | undefined>();
  readonly articulo = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly today = todayInGuatemala();

  protected readonly to = computed(() => (isIsoDate(this.hasta()) ? this.hasta()! : this.today));
  protected readonly from = computed(() => (isIsoDate(this.desde()) ? this.desde()! : historyFrom(this.to())));
  protected readonly search = computed(() => (this.q() ?? '').trim().slice(0, MAX_Q));
  protected readonly problem = computed(() => purchaseRangeProblem(this.from(), this.to()));
  protected readonly rangeText = computed(() => datesText(this.translate, this.from(), this.to()));
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  protected readonly loader = new Loader<History>();
  protected readonly history = computed(() => this.loader.data);
  protected readonly loadingMore = signal(false);
  protected readonly formatDate = formatDate;
  protected readonly formatMoney = formatMoney;
  protected readonly formatQuantity = formatQuantity;
  protected readonly formatCount = formatCount;

  constructor() {
    effect(() => this.fromControl.setValue(this.from(), { emitEvent: false }));
    effect(() => this.toControl.setValue(this.to(), { emitEvent: false }));
    effect(() => {
      this.from();
      this.to();
      this.search();
      this.proveedor();
      this.articulo();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    // A date reaches the URL only when it is complete and real; an emptied box keeps the range it had.
    this.fromControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (isIsoDate(value)) this.navigate({ desde: value });
    });
    this.toControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (isIsoDate(value)) this.navigate({ hasta: value });
    });
  }

  protected searchFor(text: string): void {
    this.navigate({ q: text.trim() ? text.trim().slice(0, MAX_Q) : null });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private fetch(page: number) {
    const query = {
      from: this.from(),
      to: this.to(),
      page,
      size: SIZE,
      ...(this.search() ? { q: this.search() } : {}),
      ...(this.proveedor() ? { supplierId: this.proveedor()! } : {}),
      ...(this.articulo() ? { productId: this.articulo()! } : {})
    };
    return firstValueFrom(this.api.listPurchaseHistory({ query }));
  }

  protected async reload(): Promise<void> {
    if (this.problem()) return this.loader.idle();
    await this.loader.run(async () => {
      const answer = await this.fetch(1);
      return { items: answer.items, page: 1, hasNext: answer.page.hasNext };
    });
  }

  /** The next page, appended. A failure is said in a toast and what is on screen stays. */
  protected async loadMore(): Promise<void> {
    const current = this.history();
    if (!current?.hasNext || this.loadingMore()) return;
    this.loadingMore.set(true);
    try {
      const answer = await this.fetch(current.page + 1);
      this.loader.update((history) => ({
        items: [...history.items, ...answer.items],
        page: history.page + 1,
        hasNext: answer.page.hasNext
      }));
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.loadingMore.set(false);
    }
  }

  /** The line's quantity in its presentation, with the base units under it when the presentation holds more than one. */
  protected presentationText(row: PurchaseHistoryItem): string {
    const name = this.translate.instant(`reporting.purchaseReports.presentations.${row.presentation}`) as string;
    return `${formatQuantity(row.presentationQuantity)} ${name}`;
  }
}
