import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ButtonComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import type { RowAction } from './benefits-rules';

/**
 * The steps a row of an opening or an application offers (`benefits-rules.ts`: `openingActions`, `applicationActions`): "Aprobar",
 * "Rechazar", "Pagar" or "Anular pago", each disabled with the reason beneath when a rule bars this person (the recorder or requester
 * of the paper, the payer of the payment, a payment a 20h run netted). The server decides; this only explains. Test ids are the action, a
 * hyphen and the kind (`approve-opening`, `pay-application`), and `blocked-<kind>` for the reason.
 */
@Component({
  selector: 'bba-benefit-row-actions',
  imports: [ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (actions().length > 0) {
      <div class="row-actions">
        @for (step of actions(); track step.action) {
          <bba-button
            size="sm"
            [variant]="step.action === 'approve' || step.action === 'pay' ? 'filled' : 'outlined'"
            [tone]="step.action === 'reject' || step.action === 'void' ? 'warn' : 'default'"
            [attr.data-testid]="step.action + '-' + kind()"
            [label]="'payroll.benefits.actions.' + step.action | translate"
            [disabled]="busy() || step.blocked !== null"
            (clicked)="act.emit(step.action)"
          />
        }
      </div>
      @if (reason(); as why) {
        <p class="text-secondary note" [attr.data-testid]="'blocked-' + kind()">{{ 'payroll.benefits.blocked.' + why | translate }}</p>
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
export class BenefitRowActions {
  readonly actions = input.required<readonly RowAction[]>();
  /** `opening` or `application`: the test ids and the reasons are of the kind. */
  readonly kind = input.required<'opening' | 'application'>();
  /** The screen is writing or reading again after a write: no step starts (GEN-10). */
  readonly busy = input(false);
  readonly act = output<RowAction['action']>();

  protected readonly reason = computed(() => this.actions().find((step) => step.blocked !== null)?.blocked ?? null);
}
