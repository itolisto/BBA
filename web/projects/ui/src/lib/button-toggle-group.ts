import { ChangeDetectionStrategy, Component, input, model } from '@angular/core';
import { MatIcon } from '@angular/material/icon';

export interface ToggleOption {
  readonly value: string;
  readonly label: string;
}

/**
 * Toggle buttons for a few known values (components.md, "bba-button-toggle-group"): the status chips of a list. With `multiple`
 * any number may be on and none means "all"; without it one is on at a time and pressing it again turns it off. A pressed button
 * is `bg-selected` with a check mark and `aria-pressed`, never colour alone. The buttons wrap at narrow widths (a segmented
 * `MatButtonToggleGroup` cannot, so this is a row of native buttons).
 */
@Component({
  selector: 'bba-button-toggle-group',
  imports: [MatIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'group', '[attr.aria-label]': 'label()' },
  template: `
    @for (option of options(); track option.value) {
      <button
        type="button"
        [attr.aria-pressed]="selected().includes(option.value)"
        [attr.data-value]="option.value"
        (click)="toggle(option.value)"
      >
        @if (selected().includes(option.value)) {
          <mat-icon aria-hidden="true">check</mat-icon>
        }
        <span>{{ option.label }}</span>
      </button>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    button {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      min-height: var(--control-height-compact);
      padding: 0 var(--space-3);
      border: 1px solid var(--border-control);
      border-radius: var(--radius-full);
      background: var(--bg-surface);
      color: var(--text-primary);
      font: inherit;
      font-size: var(--font-size-small);
      font-weight: var(--font-weight-medium);
      cursor: pointer;
    }
    button:hover {
      background: var(--bg-sunken);
    }
    button:focus-visible {
      outline: 2px solid var(--focus-ring);
      outline-offset: 2px;
    }
    button[aria-pressed='true'] {
      background: var(--bg-selected);
      border-color: var(--accent);
      font-weight: var(--font-weight-semibold);
    }
    mat-icon {
      font-size: var(--icon-sm);
      width: var(--icon-sm);
      height: var(--icon-sm);
    }
  `
})
export class ButtonToggleGroupComponent {
  /** The group's accessible name. */
  readonly label = input.required<string>();
  readonly options = input.required<readonly ToggleOption[]>();
  readonly multiple = input(true);
  /** The values that are on. */
  readonly selected = model<readonly string[]>([]);

  protected toggle(value: string): void {
    const on = this.selected().includes(value);
    if (this.multiple()) {
      this.selected.set(on ? this.selected().filter((item) => item !== value) : [...this.selected(), value]);
    } else {
      this.selected.set(on ? [] : [value]);
    }
  }
}
