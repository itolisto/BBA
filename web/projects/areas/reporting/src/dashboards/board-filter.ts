import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import { type SelectOption, SelectComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type BoardPeriod, monthsOf } from './board-period';
import { boardYears } from './params';

/**
 * The filter every board shares, "Ejercicio" and "Período" (BR-REP-024, V231 `tableros-astra` L28960-28961): the fiscal year and
 * "Todo el ejercicio" or one month, in the URL as `?anio=` and `?mes=`, so the board a person sees can be shared and reloaded as it
 * is. Choosing navigates with the other query parameters kept (the matrix's line and accounts); the frame's tabs carry the two along.
 * Only the months that have started are offered, so the page never sends a period the API refuses.
 */
@Component({
  selector: 'bba-board-filter',
  imports: [SelectComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="filters no-print" role="search" data-testid="board-filter">
      <bba-select
        class="year"
        data-testid="filter-year"
        [label]="'reporting.boardFilter.year' | translate"
        [control]="yearControl"
        [options]="years"
      />
      <bba-select
        class="month"
        data-testid="filter-month"
        [label]="'reporting.boardFilter.period' | translate"
        [control]="monthControl"
        [options]="months()"
        [emptyLabel]="'reporting.boardFilter.wholeYear' | translate"
      />
    </div>
  `,
  styles: `
    .filters {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
    }
    .year {
      flex: 0 0 8rem;
    }
    .month {
      flex: 0 0 14rem;
    }
  `
})
export class BoardFilterComponent {
  /** The period the page reads (already clamped to what the API takes, `periodOf`). */
  readonly period = input.required<BoardPeriod>();

  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly today = todayInGuatemala();

  protected readonly yearControl = new FormControl<string | null>(null);
  protected readonly monthControl = new FormControl<string | null>(null);
  protected readonly years: SelectOption[] = boardYears(Number(this.today.slice(0, 4))).map((year) => ({
    value: String(year),
    label: String(year)
  }));
  protected readonly months = computed<SelectOption[]>(() =>
    monthsOf(this.period().year, this.today).map((month) => ({
      value: String(month),
      label: this.translate.instant(`reporting.month.${month}`) as string
    }))
  );

  constructor() {
    effect(() => {
      const period = this.period();
      this.yearControl.setValue(String(period.year), { emitEvent: false });
      this.monthControl.setValue(period.month === null ? null : String(period.month), { emitEvent: false });
    });
    const destroy = inject(DestroyRef);
    this.yearControl.valueChanges.pipe(takeUntilDestroyed(destroy)).subscribe((year) => {
      // A month that has not started in the chosen year falls back to the whole year.
      const month = this.period().month;
      const keep = year !== null && month !== null && monthsOf(Number(year), this.today).includes(month);
      void this.router.navigate([], { queryParams: { anio: year, mes: keep ? month : null }, queryParamsHandling: 'merge' });
    });
    this.monthControl.valueChanges.pipe(takeUntilDestroyed(destroy)).subscribe((month) => {
      void this.router.navigate([], { queryParams: { mes: month }, queryParamsHandling: 'merge' });
    });
  }
}
