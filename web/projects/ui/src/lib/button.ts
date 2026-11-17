import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButton, MatIconButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatProgressSpinner } from '@angular/material/progress-spinner';

export type ButtonVariant = 'filled' | 'accent' | 'outlined' | 'text' | 'icon';

/**
 * The one button (components.md, "Actions"). One `filled` primary per view; `accent` only where gold is the one thing to do here
 * (sign-in). Labels are verbs. `loading` shows a spinner and disables. An icon button needs `ariaLabel`.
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
    button.accent {
      --mat-button-filled-container-color: var(--accent);
      --mat-button-filled-label-text-color: var(--on-accent);
      --mat-button-filled-state-layer-color: var(--on-accent);
    }
    button.warn {
      --mat-button-filled-container-color: var(--danger);
      --mat-button-filled-label-text-color: var(--on-solid);
      --mat-button-outlined-label-text-color: var(--danger);
      --mat-button-outlined-outline-color: var(--danger);
      --mat-button-text-label-text-color: var(--danger);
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
