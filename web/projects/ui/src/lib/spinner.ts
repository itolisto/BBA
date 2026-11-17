import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatProgressSpinner } from '@angular/material/progress-spinner';

/** Loading state of a content area (states.md): `role="status"` with its translated label. */
@Component({
  selector: 'bba-spinner',
  imports: [MatProgressSpinner],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'status', '[class.compact]': 'compact()' },
  template: `
    <mat-progress-spinner mode="indeterminate" [diameter]="compact() ? 24 : 40" aria-hidden="true" />
    <span class="text-secondary">{{ label() }}</span>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-8) var(--space-4);
    }
    :host(.compact) {
      flex-direction: row;
      padding: var(--space-3);
    }
  `
})
export class SpinnerComponent {
  readonly label = input.required<string>();
  readonly compact = input(false);
}
