import { Directive, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { todayInGuatemala } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { type MonthRange, monthRange, yearMonth } from './months';

/**
 * What the screens on whole months share: the range kept in the URL (`?anio=2026&de=1&a=11`) and given back as the API's
 * `from` and `to`. A page extends it and adds its own read.
 */
@Directive()
export abstract class MonthsPage {
  readonly anio = input<string | undefined>();
  readonly de = input<string | undefined>();
  readonly a = input<string | undefined>();

  protected readonly router = inject(Router);
  protected readonly translate = inject(TranslateService);

  protected readonly range = computed<MonthRange>(() => monthRange(this.anio(), this.de(), this.a(), todayInGuatemala()), {
    equal: (one, other) => one.year === other.year && one.from === other.from && one.to === other.to
  });
  protected readonly from = computed(() => yearMonth(this.range().year, this.range().from));
  protected readonly to = computed(() => yearMonth(this.range().year, this.range().to));

  protected setRange(range: MonthRange): void {
    this.navigate({ anio: range.year, de: range.from, a: range.to });
  }

  protected navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}
