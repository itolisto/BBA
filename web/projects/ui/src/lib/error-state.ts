import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { type ApiError, errorKey } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';

/** Codes that a retry cannot fix: the error state explains them and offers no Retry (states.md, "Error"). */
const FINAL = new Set(['AUTH_FORBIDDEN', 'RESOURCE_NOT_FOUND']);

/** A load that failed (states.md): the translated code, the `traceId`, and Retry unless retrying cannot help. */
@Component({
  selector: 'bba-error-state',
  imports: [MatIcon, TranslatePipe, ButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'alert', '[class.compact]': 'compact()' },
  template: `
    <mat-icon aria-hidden="true">{{ error().code === 'RESOURCE_NOT_FOUND' ? 'search_off' : 'error' }}</mat-icon>
    <p>{{ key() | translate: error().params }}</p>
    @if (error().traceId) {
      <p class="text-caption">{{ 'ui.errorState.trace' | translate: { traceId: error().traceId } }}</p>
    }
    @if (retryable()) {
      <bba-button variant="outlined" icon="refresh" [label]="'ui.errorState.retry' | translate" (clicked)="retry.emit()" />
    }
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
    :host(.compact) {
      padding: var(--space-4);
    }
    mat-icon {
      color: var(--danger);
    }
  `
})
export class ErrorStateComponent {
  readonly error = input.required<ApiError>();
  readonly compact = input(false);
  readonly retry = output();
  protected readonly key = computed(() => errorKey(this.error().code));
  protected readonly retryable = computed(() => !FINAL.has(this.error().code));
}
