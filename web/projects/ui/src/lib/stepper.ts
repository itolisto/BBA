import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';

/** Where a step of a plan stands: done, refused, waiting for someone now, or still ahead. */
export type StepState = 'done' | 'rejected' | 'current' | 'pending';

/** One step of an approval plan, its texts already translated by the screen. */
export interface StepperStep {
  readonly label: string;
  readonly state: StepState;
  /** Who and when ("Compras Demo · 23/11/2026 15:00"), or what it waits for. */
  readonly detail?: string | null;
  /** A reason given at this step (a rejection's). */
  readonly note?: string | null;
}

const ICON: Readonly<Record<StepState, string>> = {
  done: 'check_circle',
  rejected: 'cancel',
  current: 'schedule',
  pending: 'schedule'
};

/**
 * The read-only progress of an approval plan (components.md, "bba-stepper"; patterns.md, "Approvals"): capture, review, approval,
 * each with who and when, one under the other (it fits the half-width card of a record page at every width). Each step says its state in words beside the icon, so the colour only
 * supports it (accessibility.md).
 */
@Component({
  selector: 'bba-stepper',
  imports: [MatIcon, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <ol [attr.aria-label]="label()">
      @for (step of steps(); track $index) {
        <li [class]="'state-' + step.state" [attr.data-step]="$index + 1" [attr.data-state]="step.state">
          <mat-icon aria-hidden="true">{{ icon(step.state) }}</mat-icon>
          <div class="body">
            <span class="label">{{ step.label }}</span>
            <span class="state text-caption">{{ 'ui.stepper.' + step.state | translate }}</span>
            @if (step.detail) {
              <span class="detail text-caption">{{ step.detail }}</span>
            }
            @if (step.note) {
              <span class="note">{{ step.note }}</span>
            }
          </div>
        </li>
      }
    </ol>
  `,
  styles: `
    :host {
      display: block;
    }
    ol {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--space-2);
    }
    li {
      display: flex;
      gap: var(--space-2);
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      background: var(--bg-surface);
    }
    li.state-current {
      border-color: var(--border-strong);
      background: var(--bg-sunken);
    }
    mat-icon {
      flex: none;
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
      color: var(--text-muted);
    }
    .state-done mat-icon {
      color: var(--success);
    }
    .state-rejected mat-icon {
      color: var(--danger);
    }
    .state-current mat-icon {
      color: var(--warning);
    }
    .body {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      min-width: 0;
    }
    .label {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .state,
    .detail {
      color: var(--text-secondary);
    }
    .note {
      color: var(--text-primary);
      overflow-wrap: anywhere;
    }
  `
})
export class StepperComponent {
  /** The plan's accessible name ("Aprobación de la orden"). */
  readonly label = input.required<string>();
  readonly steps = input.required<readonly StepperStep[]>();

  protected icon(state: StepState): string {
    return ICON[state];
  }
}
