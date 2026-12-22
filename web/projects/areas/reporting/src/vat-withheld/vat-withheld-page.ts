import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { VatWithheldResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala,
  InfoTipComponent
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { lastOfMonth, yearMonth } from '../shared/months';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { type BookMonth, bookMonth, bookMonths, bookYears } from '../sales-book/sales-book-month';

/**
 * "Retenciones de IVA recibidas" (UC-REP-026, slice 14f stage 4): the IVA the company's agent customers withheld on its live receipts
 * and its card processors on its live settlements in one month, each with its certificate when it has one, and the totals by source.
 * The month is in the URL (`?anio=2026&mes=12`), the current one by default, within the books' bounds (January 2026 to this month).
 * Not paged: a month holds few rows, so "Imprimir" prints what is on screen; "Descargar CSV" is the same request as a file.
 */
@Component({
  selector: 'bba-vat-withheld-page',
  imports: [
    InfoTipComponent,
    ReportHeaderComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'print-landscape' },
  templateUrl: './vat-withheld-page.html',
  styleUrl: './vat-withheld-page.scss'
})
export class VatWithheldPage implements OnInit {
  readonly anio = input<string | undefined>();
  readonly mes = input<string | undefined>();

  private readonly api = inject(RepApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  private readonly today = todayInGuatemala();
  protected readonly loader = new Loader<VatWithheldResponse>();
  protected readonly year = new FormControl<string | null>(null);
  protected readonly month = new FormControl<string | null>(null);
  protected readonly formatMoney = formatMoney;
  protected readonly formatDate = formatDate;

  protected readonly chosen = computed<BookMonth>(() => bookMonth(this.anio(), this.mes(), this.today), {
    equal: (one, other) => one.year === other.year && one.month === other.month
  });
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
    path: 'vat-withheld',
    query: { month: yearMonth(this.chosen().year, this.chosen().month) }
  }));
  protected readonly periodText = computed(() => {
    const first = `${yearMonth(this.chosen().year, this.chosen().month)}-01`;
    return this.translate.instant('reporting.vatWithheld.period', {
      from: formatDate(first),
      to: formatDate(lastOfMonth(first))
    }) as string;
  });

  constructor() {
    effect(() => {
      const chosen = this.chosen();
      this.year.setValue(String(chosen.year), { emitEvent: false });
      this.month.setValue(String(chosen.month), { emitEvent: false });
    });
    effect(() => {
      this.chosen();
      untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.year.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const allowed = bookMonths(Number(value), this.today);
      const month = Math.min(this.chosen().month, allowed[allowed.length - 1] ?? 1);
      this.navigate({ anio: value, mes: month });
    });
    this.month.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => this.navigate({ mes: value }));
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const { year, month } = this.chosen();
    await this.loader.run(() => firstValueFrom(this.api.getVatWithheld({ query: { month: yearMonth(year, month) } })));
  }
}
