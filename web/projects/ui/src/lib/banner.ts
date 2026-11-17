import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';

const ICONS = { info: 'info', warning: 'warning', danger: 'error', success: 'check_circle' } as const;

/** An inline notice (components.md): the `412` conflict notice, a refused sign-in. `alert` for a failure, `status` otherwise. */
@Component({
  selector: 'bba-banner',
  imports: [MatIcon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class]': "'tone-' + tone()", '[attr.role]': 'role()' },
  template: `
    <mat-icon aria-hidden="true">{{ icon() }}</mat-icon>
    <div class="body"><ng-content /></div>
    <div class="action"><ng-content select="[action]" /></div>
  `,
  styles: `
    :host {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      align-items: start;
      gap: var(--space-1) var(--space-3);
      padding: var(--space-3) var(--space-4);
      border-radius: var(--radius-md);
      border: 1px solid currentColor;
    }
    .body {
      color: var(--text-primary);
    }
    .action {
      grid-column: 2;
    }
    .action:empty {
      display: none;
    }
    mat-icon {
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    :host(.tone-info) {
      color: var(--info);
      background: var(--info-bg);
    }
    :host(.tone-warning) {
      color: var(--warning);
      background: var(--warning-bg);
    }
    :host(.tone-danger) {
      color: var(--danger);
      background: var(--danger-bg);
    }
    :host(.tone-success) {
      color: var(--success);
      background: var(--success-bg);
    }
  `
})
export class BannerComponent {
  readonly tone = input<'info' | 'warning' | 'danger' | 'success'>('info');
  protected readonly icon = computed(() => ICONS[this.tone()]);
  protected readonly role = computed(() => (this.tone() === 'danger' ? 'alert' : 'status'));
}
