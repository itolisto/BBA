import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type CompareChoice, type Comparison } from './compare';
import { MonthsFilterComponent } from './months-filter';
import { type MonthRange } from './months';

/**
 * "Comparar con" of a statement (BR-FIN-010): the default period, another one chosen with a months filter, or none. It only reports
 * a change; the page keeps the comparison in its URL and gives it back. [single] is the balance sheet's: one month.
 */
@Component({
  selector: 'bba-compare-filter',
  imports: [SelectComponent, MonthsFilterComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-select
      class="compare"
      data-testid="compare"
      [label]="'reporting.compare.label' | translate"
      [control]="choice"
      [options]="choices()"
    />
    @if (comparison().choice === 'other' && comparison().range; as range) {
      <bba-months-filter
        class="compare-months"
        data-testid="compare-months"
        [range]="range"
        [single]="single()"
        (changed)="moved($event)"
      />
    }
  `,
  styles: `
    :host {
      display: contents;
    }
    .compare {
      flex: 0 0 16rem;
    }
  `
})
export class CompareFilterComponent implements OnInit {
  readonly comparison = input.required<Comparison>();
  /** The period "Otro período" starts from when chosen. */
  readonly other = input.required<MonthRange>();
  readonly single = input(false);
  readonly changed = output<Comparison>();

  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly choice = new FormControl<string | null>('default');
  protected readonly choices = computed<SelectOption[]>(() => {
    const kind = this.single() ? 'sheet' : 'income';
    return (['default', 'other', 'none'] as const).map((value) => ({
      value,
      label: this.translate.instant(`reporting.compare.${kind}.${value}`) as string
    }));
  });

  constructor() {
    effect(() => this.choice.setValue(this.comparison().choice, { emitEvent: false }));
  }

  ngOnInit(): void {
    this.choice.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      const choice = value as CompareChoice;
      this.changed.emit({ choice, range: choice === 'other' ? this.other() : null });
    });
  }

  protected moved(range: MonthRange): void {
    this.changed.emit({ choice: 'other', range });
  }
}
