import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';

/** Nothing to show (states.md): what the list holds, or for `filtered`, that the filters match nothing, with Clear filters. */
@Component({
  selector: 'bba-empty-state',
  imports: [MatIcon, TranslatePipe, ButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'status' },
  template: `
    <mat-icon aria-hidden="true">{{ variant() === 'filtered' ? 'search_off' : icon() }}</mat-icon>
    <p class="text-section">{{ variant() === 'filtered' ? ('ui.emptyState.filteredTitle' | translate) : title() }}</p>
    @if (body()) {
      <p class="text-secondary">{{ body() }}</p>
    }
    @if (variant() === 'filtered') {
      <bba-button variant="text" icon="filter_alt_off" [label]="'ui.emptyState.clearFilters' | translate" (clicked)="clearFilters.emit()" />
    }
    <ng-content />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-2);
      padding: var(--space-8) var(--space-4);
      text-align: center;
    }
    mat-icon {
      color: var(--text-muted);
    }
  `
})
export class EmptyStateComponent {
  readonly variant = input<'default' | 'filtered'>('default');
  readonly icon = input('inbox');
  readonly title = input('');
  readonly body = input<string | null>(null);
  readonly clearFilters = output();
}
