import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { SessionStore } from '@bba/core';
import { ButtonComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { type RequestAction, type RequestType, requestActions } from './changes-rules';

const ICONS: Readonly<Record<RequestAction, string>> = {
  complete: 'edit',
  correct: 'edit',
  discard: 'cancel',
  approve: 'task_alt',
  return: 'undo',
  close: 'close'
};

/**
 * The buttons a request offers the person (BR-PRL-077, BR-PRL-078; `requestActions`): its proposer completes a draft, corrects a
 * returned request and discards a draft; a holder of `payroll_change.approve` authorises, returns or closes a pending one, but not his
 * own, whose buttons stay disabled with the reason. A convenience: the API decides (BR-APR-002). The screen runs the action it hears.
 */
@Component({
  selector: 'bba-request-actions',
  imports: [ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown().actions.length > 0) {
      <div class="row-actions">
        @for (action of shown().actions; track action) {
          <bba-button
            size="sm"
            [variant]="action === 'approve' || action === 'complete' || action === 'correct' ? 'filled' : 'outlined'"
            [tone]="action === 'close' || action === 'discard' ? 'warn' : 'default'"
            [icon]="icons[action]"
            [attr.data-testid]="'request-' + action"
            [label]="'payroll.requests.' + action | translate"
            [disabled]="busy() || (shown().own && (action === 'approve' || action === 'return' || action === 'close'))"
            (clicked)="act.emit(action)"
          />
        }
      </div>
      @if (shown().own) {
        <p class="text-secondary note" data-testid="own-request">{{ 'payroll.requests.own' | translate }}</p>
      }
    }
  `,
  styles: `
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note {
      margin: var(--space-1) 0 0;
    }
  `
})
export class RequestActionsComponent {
  readonly type = input.required<RequestType>();
  readonly status = input.required<string>();
  /** Who proposed the pay or file change, or recorded the document. */
  readonly author = input<string | null | undefined>(null);
  /** An action of the screen is running: every button waits (GEN-10). */
  readonly busy = input(false);
  readonly act = output<RequestAction>();

  private readonly session = inject(SessionStore);
  protected readonly icons = ICONS;
  protected readonly shown = computed(() =>
    requestActions(
      { type: this.type(), status: this.status(), author: this.author() },
      { userId: this.session.me()?.user?.id, can: (code) => this.session.can(code) }
    )
  );
}
