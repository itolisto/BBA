import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { type SelectOption, SelectComponent, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type MonthRange, yearChoices } from './months';

const MONTHS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];

/**
 * The filter of a report that works on whole months of one fiscal year: the year, and either a range of months or (`single`) the
 * one month a balance sheet is cut at. It only reports a change; the page keeps the range in its URL and gives it back.
 */
@Component({
  selector: 'bba-months-filter',
  imports: [SelectComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-select class="year" data-testid="year" [label]="'reporting.common.year' | translate" [control]="year" [options]="years()" />
    @if (!single()) {
      <bba-select class="month" data-testid="from" [label]="'reporting.common.fromMonth' | translate" [control]="from" [options]="months" />
    }
    <bba-select
      class="month"
      data-testid="to"
      [label]="(single() ? 'reporting.common.asOfMonth' : 'reporting.common.toMonth') | translate"
      [control]="to"
      [options]="months"
    />
  `,
  styles: `
    :host {
      display: contents;
    }
    .year {
      flex: 0 0 8rem;
    }
    .month {
      flex: 0 0 11rem;
    }
  `
})
export class MonthsFilterComponent implements OnInit {
  readonly range = input.required<MonthRange>();
  readonly single = input(false);
  readonly changed = output<MonthRange>();

  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  private readonly thisYear = Number(todayInGuatemala().slice(0, 4));

  protected readonly year = new FormControl<string | null>(null);
  protected readonly from = new FormControl<string | null>(null);
  protected readonly to = new FormControl<string | null>(null);
  protected readonly months: SelectOption[] = MONTHS.map((month) => ({
    value: String(month),
    label: this.translate.instant(`reporting.month.${month}`) as string
  }));
  protected readonly years = computed<SelectOption[]>(() =>
    yearChoices(this.thisYear, this.range().year).map((year) => ({ value: String(year), label: String(year) }))
  );

  constructor() {
    // The URL is the source: whatever it holds shows in the boxes, without reporting a change.
    effect(() => {
      const range = this.range();
      this.year.setValue(String(range.year), { emitEvent: false });
      this.from.setValue(String(range.from), { emitEvent: false });
      this.to.setValue(String(range.to), { emitEvent: false });
    });
  }

  ngOnInit(): void {
    for (const control of [this.year, this.from, this.to]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => this.report(control));
    }
  }

  /** The other end follows when the one just changed would cross it: a range always runs forward. */
  private report(changed: FormControl<string | null>): void {
    const year = Number(this.year.value);
    let from = Number(this.from.value);
    let to = Number(this.to.value);
    if (this.single()) from = 1;
    else if (from > to) changed === this.from ? (to = from) : (from = to);
    this.changed.emit({ year, from, to });
  }
}
