import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButton, MatIconButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatProgressSpinner } from '@angular/material/progress-spinner';

export type ButtonVariant = 'filled' | 'accent' | 'outlined' | 'text' | 'icon';

/**
 * The one button (components.md, "Actions"). One `filled` primary per view, the blue gradient of V136 (ADR-0020); `accent` is the
 * same button under its older name (sign-in, approvals) and never sits beside a `filled` one. Labels are verbs. `loading` shows a spinner and disables. An icon button needs `ariaLabel`.
 */
@Component({
  selector: 'bba-button',
  imports: [MatButton, MatIconButton, MatIcon, MatProgressSpinner],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '[class.full-width]': 'fullWidth()', '[class.size-sm]': "size() === 'sm'" },
  template: `
    @if (variant() === 'icon') {
      <button
        matIconButton
        [type]="type()"
        [disabled]="disabled() || loading()"
        [attr.aria-label]="ariaLabel()"
        [attr.aria-busy]="loading() || null"
        (click)="clicked.emit($event)"
      >
        <mat-icon aria-hidden="true">{{ icon() }}</mat-icon>
      </button>
    } @else {
      <button
        [matButton]="appearance()"
        [class.accent]="variant() === 'accent'"
        [class.warn]="tone() === 'warn'"
        [type]="type()"
        [disabled]="disabled() || loading()"
        [attr.aria-label]="ariaLabel() || null"
        [attr.aria-busy]="loading() || null"
        (click)="clicked.emit($event)"
      >
        @if (loading()) {
          <mat-progress-spinner mode="indeterminate" [diameter]="18" aria-hidden="true" />
        } @else if (icon()) {
          <mat-icon aria-hidden="true">{{ icon() }}</mat-icon>
        }
        {{ label() }}
      </button>
    }
  `,
  styles: `
    :host {
      display: inline-flex;
    }
    :host(.full-width),
    :host(.full-width) button {
      width: 100%;
    }
    :host(.size-sm) button {
      --mat-button-filled-container-height: var(--control-height-compact);
      --mat-button-outlined-container-height: var(--control-height-compact);
      --mat-button-text-container-height: var(--control-height-compact);
    }
    // The primary is a gradient and Material's container colour takes a single colour: the gradient is painted over it.
    button.mat-mdc-unelevated-button:not(:disabled, .warn) {
      background-image: linear-gradient(var(--accent-top), var(--accent));
      box-shadow: var(--shadow-button);
    }
    // The navy workspace's main action is flat: the orange on a page, the navy in a dialog (ADR-0024, 1i; _material.scss).
    :host-context(.navy-workspace) button.mat-mdc-unelevated-button:not(:disabled, .warn),
    :host-context(.navy-dialog) button.mat-mdc-unelevated-button:not(:disabled, .warn) {
      background-image: none;
    }
    button.warn {
      --mat-button-filled-container-color: var(--danger);
      --mat-button-filled-label-text-color: var(--on-solid);
      --mat-button-outlined-label-text-color: var(--danger);
      --mat-button-outlined-outline-color: var(--danger);
      --mat-button-text-label-text-color: var(--danger);
    }
    // A warn button that is not filled, in the navy header: the light red of the dark theme (ws-danger, 5.08:1 on the navy), since
    // danger on the navy is 1.7:1 (UX audit, PARTNERS-10, SALES-17).
    :host-context(.navy-workspace bba-page-header) button.warn.mat-mdc-outlined-button,
    :host-context(.navy-workspace bba-page-header) button.warn.mat-mdc-button {
      --mat-button-outlined-label-text-color: var(--ws-danger);
      --mat-button-outlined-outline-color: var(--ws-danger);
      --mat-button-text-label-text-color: var(--ws-danger);
    }
    mat-progress-spinner {
      margin-inline-end: var(--space-2);
    }
  `
})
export class ButtonComponent {
  readonly label = input('');
  readonly variant = input<ButtonVariant>('outlined');
  readonly tone = input<'default' | 'warn'>('default');
  readonly size = input<'md' | 'sm'>('md');
  readonly type = input<'button' | 'submit'>('button');
  readonly icon = input<string | null>(null);
  readonly ariaLabel = input<string | null>(null);
  readonly loading = input(false);
  readonly disabled = input(false);
  readonly fullWidth = input(false);
  readonly clicked = output<MouseEvent>();

  protected readonly appearance = computed(() =>
    this.variant() === 'accent' ? 'filled' : (this.variant() as 'filled' | 'outlined' | 'text')
  );
}
