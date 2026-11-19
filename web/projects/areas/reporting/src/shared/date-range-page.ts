import { DestroyRef, Directive, OnInit, computed, effect, inject, input } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import { ToastService, todayInGuatemala } from '@bba/ui';
import { TranslateService } from '@ngx-translate/core';
import { debounceTime } from 'rxjs';
import { type RangeProblem, isIsoDate, rangeProblem } from './months';
import { datesText } from './range-text';

/** A book stops loading for print past this many rows: beyond it the print dialog would freeze the tab. */
export const PRINT_MAX_ROWS = 5000;

/**
 * What the two books share: a range of dates kept in the URL (`?desde=2026-11-01&hasta=2026-11-30`), the two date boxes bound to
 * it, and the check that names a range the API would refuse instead of asking for it.
 */
@Directive()
export abstract class DateRangePage implements OnInit {
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();

  protected readonly router = inject(Router);
  protected readonly translate = inject(TranslateService);
  protected readonly toast = inject(ToastService);
  protected readonly destroy = inject(DestroyRef);
  protected readonly today = todayInGuatemala();

  /** The range when the URL gives none. */
  protected abstract defaultFrom(): string;
  protected abstract defaultTo(): string;
  /** A book with a running balance stays inside one fiscal year (BR-FIN-007). */
  protected abstract readonly oneYear: boolean;

  protected readonly from = computed(() => (isIsoDate(this.desde()) ? this.desde()! : this.defaultFrom()));
  protected readonly to = computed(() => (isIsoDate(this.hasta()) ? this.hasta()! : this.defaultTo()));
  protected readonly problem = computed<RangeProblem | null>(() => rangeProblem(this.from(), this.to(), this.oneYear));
  protected readonly rangeText = computed(() => datesText(this.translate, this.from(), this.to()));
  protected readonly fromControl = new FormControl('', { nonNullable: true });
  protected readonly toControl = new FormControl('', { nonNullable: true });

  constructor() {
    effect(() => this.fromControl.setValue(this.from(), { emitEvent: false }));
    effect(() => this.toControl.setValue(this.to(), { emitEvent: false }));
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

  protected navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}
