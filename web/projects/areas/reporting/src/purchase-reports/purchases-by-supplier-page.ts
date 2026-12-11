import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { PurchasesBySupplierResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { errorKey, toApiError } from '@bba/core';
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
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { firstOfMonth, isIsoDate } from '../shared/months';
import { datesText } from '../shared/range-text';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { matchSuppliers, purchaseRangeProblem } from './purchase-reports';

interface Report {
  readonly answer: PurchasesBySupplierResponse;
  readonly page: number;
}

const SIZE = 100;

/**
 * "Compras por proveedor" (UC-INV-039, BR-INV-035): the posted supplier invoices of a range by supplier, total descending, with
 * their count, base, IVA and total and the range's totals; no balance (decision 6). The range is in the URL (`?desde=&hasta=`, the
 * current month to today by default); "Buscar proveedor" searches the rows on screen; "Cargar más" appends the next suppliers;
 * "Descargar CSV" gives every supplier of the range.
 */
@Component({
  selector: 'bba-purchases-by-supplier-page',
  imports: [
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
  templateUrl: './purchases-by-supplier-page.html',
  styleUrl: './purchase-reports.scss'
})
export class PurchasesBySupplierPage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly today = todayInGuatemala();

  protected readonly to = computed(() => (isIsoDate(this.hasta()) ? this.hasta()! : this.today));
  protected readonly from = computed(() => (isIsoDate(this.desde()) ? this.desde()! : firstOfMonth(this.to())));
  protected readonly problem = computed(() => purchaseRangeProblem(this.from(), this.to()));
  protected readonly rangeText = computed(() => datesText(this.translate, this.from(), this.to()));
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });
  protected readonly loader = new Loader<Report>();
  protected readonly report = computed(() => this.loader.data);
  protected readonly query = signal('');
  protected readonly rows = computed(() => matchSuppliers(this.report()?.answer.items ?? [], this.query()));
  protected readonly loadingMore = signal(false);
  protected readonly csv = computed<CsvRequest | null>(() =>
    this.problem() || !this.report()
      ? null
      : { path: 'purchases-by-supplier', query: { from: this.from(), to: this.to() }, fileName: 'compras-por-proveedor' }
  );
  protected readonly formatMoney = formatMoney;
  protected readonly formatCount = formatCount;

  constructor() {
    effect(() => this.fromControl.setValue(this.from(), { emitEvent: false }));
    effect(() => this.toControl.setValue(this.to(), { emitEvent: false }));
    effect(() => {
      this.from();
      this.to();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.fromControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (isIsoDate(value)) this.navigate({ desde: value });
    });
    this.toControl.valueChanges.pipe(debounceTime(150), takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (isIsoDate(value)) this.navigate({ hasta: value });
    });
  }

  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  private fetch(page: number): Promise<PurchasesBySupplierResponse> {
    return firstValueFrom(this.api.getPurchasesBySupplier({ query: { from: this.from(), to: this.to(), page, size: SIZE } }));
  }

  protected async reload(): Promise<void> {
    if (this.problem()) return this.loader.idle();
    await this.loader.run(async () => ({ answer: await this.fetch(1), page: 1 }));
  }

  /** The next suppliers, appended; the summary is the range's whatever the page. A failure is said in a toast. */
  protected async loadMore(): Promise<void> {
    const current = this.report();
    if (!current?.answer.page.hasNext || this.loadingMore()) return;
    this.loadingMore.set(true);
    try {
      const answer = await this.fetch(current.page + 1);
      this.loader.update((report) => ({
        answer: { ...answer, items: [...report.answer.items, ...answer.items] },
        page: report.page + 1
      }));
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
    } finally {
      this.loadingMore.set(false);
    }
  }
}
