import { ChangeDetectionStrategy, Component, input } from '@angular/core';

export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'neutral' | 'accent';

/**
 * A state as words and a tone (components.md, "Status tone table"): the text is always there, the colour only supports it. The
 * state-to-tone mapping lives in the tone table, not per screen.
 */
@Component({
  selector: 'bba-status-tag',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class]': "'tone-' + tone()" },
  template: `{{ label() }}`,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      padding: var(--space-1) var(--space-2);
      border-radius: var(--radius-full);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-bold);
      line-height: var(--line-height-tight);
      white-space: nowrap;
      border: 1px solid transparent;
    }
    // The navy workspace (ADR-0024, stage 5b): V231's square chip (.bp137-chip, radius 4); the status colours stay.
    :host-context(.navy-workspace),
    :host-context(.navy-dialog) {
      border-radius: var(--radius-md);
    }
    :host(.tone-success) {
      color: var(--success);
      background: var(--success-bg);
    }
    :host(.tone-warning) {
      color: var(--warning);
      background: var(--warning-bg);
    }
    :host(.tone-danger) {
      color: var(--danger);
      background: var(--danger-bg);
    }
    :host(.tone-info) {
      color: var(--info);
      background: var(--info-bg);
    }
    :host(.tone-neutral) {
      color: var(--text-secondary);
      background: var(--bg-sunken);
    }
    :host(.tone-accent) {
      color: var(--accent-text);
      background: var(--bg-selected);
    }
  `
})
export class StatusTagComponent {
  readonly tone = input<StatusTone>('neutral');
  readonly label = input.required<string>();
}
