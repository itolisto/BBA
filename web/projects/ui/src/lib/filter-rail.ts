import { ChangeDetectionStrategy, Component, input, model } from '@angular/core';

export interface FilterRailItem {
  readonly id: string;
  readonly label: string;
  /** Supporting line under the label, such as the counts. */
  readonly detail: string | null;
}

/**
 * Toggle buttons with their counts that filter a tree or list (components.md, "Feedback and overlays"): what the prototype calls
 * "cajones laterales". One is pressed at a time; the pressed one is `bg-selected` plus `aria-pressed` and a check mark, never a
 * colour edge. A column from xl, a row above the content below it (patterns.md, "Workspace").
 */
@Component({
  selector: 'bba-filter-rail',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'group', '[attr.aria-label]': 'label()' },
  template: `
    @for (item of items(); track item.id) {
      <button type="button" [attr.aria-pressed]="item.id === selected()" [attr.data-filter]="item.id" (click)="selected.set(item.id)">
        <span class="label">{{ item.label }}</span>
        @if (item.detail) {
          <span class="detail text-caption">{{ item.detail }}</span>
        }
      </button>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      @include bp.up(xl) {
        flex-direction: column;
        flex-wrap: nowrap;
      }
      @include bp.down(sm) {
        flex-wrap: nowrap;
        overflow-x: auto;
      }
    }
    button {
      flex: 1 0 auto;
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--space-1);
      min-height: var(--control-height);
      padding: var(--space-2) var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      background: var(--bg-surface);
      color: var(--text-primary);
      font: inherit;
      text-align: start;
      cursor: pointer;
    }
    button:hover {
      background: var(--bg-sunken);
    }
    button[aria-pressed='true'] {
      background: var(--bg-selected);
      border-color: var(--accent);
    }
    button[aria-pressed='true'] .label::after {
      content: ' ✓';
    }
    .label {
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class FilterRailComponent {
  readonly label = input.required<string>();
  readonly items = input.required<readonly FilterRailItem[]>();
  readonly selected = model.required<string>();
}
