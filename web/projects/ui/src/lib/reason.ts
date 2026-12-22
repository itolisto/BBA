import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The reason line of a disabled or blocked action (states.md, "Disabled with a reason"; UX-1): visible text beside the action, because a
 * disabled button takes no focus and so reads nothing attached to it. `text` is a translation key, or null when nothing blocks: the
 * component then renders nothing, so a screen binds `[text]="blockReason()"` without an `@if`. In a dialog's action row it takes the
 * free space at the start; `warning` is for a document that may still go ahead ("Superaría el disponible").
 */
@Component({
  selector: 'bba-reason',
  imports: [MatIcon, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.warning]': "tone() === 'warning'", '[class.empty]': '!text()' },
  template: `
    @if (text(); as key) {
      <mat-icon aria-hidden="true">{{ tone() === 'warning' ? 'warning' : 'info' }}</mat-icon>
      <span class="text">{{ key | translate: params() }}</span>
    }
  `,
  styles: `
    :host {
      display: flex;
      /* A zero basis with a minimum width: in an action row it takes the free space and wraps below 12rem, as before; in a column
         container (a page's stack) the basis is height, which a 12rem basis made 192 px of blank band. */
      flex: 1 1 0;
      min-inline-size: 12rem;
      align-items: center;
      gap: var(--space-2);
      margin-inline-end: auto;
      color: var(--text-secondary);
      font-size: var(--font-size-small);
      line-height: var(--line-height-body);
    }
    :host(.empty) {
      display: none;
    }
    mat-icon {
      flex: none;
      font-size: var(--icon-md);
      inline-size: var(--icon-md);
      block-size: var(--icon-md);
    }
    :host(.warning) mat-icon {
      color: var(--warning);
    }
    :host(.warning) .text {
      color: var(--text-primary);
    }
  `
})
export class ReasonComponent {
  /** The reason: a translation key, or null when nothing blocks the action. */
  readonly text = input<string | null>(null);
  readonly params = input<Record<string, unknown>>({});
  readonly tone = input<'default' | 'warning'>('default');
}
