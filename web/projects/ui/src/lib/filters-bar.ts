import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';

/**
 * The filters above a list (components.md, "Data tables"): the screen projects its search and its selects, which wrap at narrow
 * widths; "Limpiar filtros" appears while [active] is true and asks the screen to clear them (`clear`); anything projected with
 * the `actions` attribute sits at the end. The screen keeps the filters in the URL.
 */
@Component({
  selector: 'bba-filters-bar',
  imports: [ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'search' },
  template: `
    <div class="filters">
      <ng-content />
      @if (active()) {
        <bba-button
          class="clear"
          variant="text"
          icon="filter_alt_off"
          data-testid="clear-filters"
          [label]="'ui.filters.clear' | translate"
          (clicked)="clear.emit()"
        />
      }
    </div>
    <div class="actions"><ng-content select="[actions]" /></div>
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .filters {
      display: flex;
      flex: 1 1 auto;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-3);
      min-width: 0;
    }
    .clear {
      align-self: center;
    }
    .actions:empty {
      display: none;
    }
  `
})
export class FiltersBarComponent {
  /** True while any filter differs from its default. */
  readonly active = input(false);
  readonly clear = output<void>();
}
