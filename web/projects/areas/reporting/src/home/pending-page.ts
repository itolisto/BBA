import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { SessionStore } from '@bba/core';
import { BannerComponent, PageHeaderComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { PendingCardComponent } from './pending-card';

/**
 * "Por atender" (UC-REP-004), a page of its own since ADR-0024 (1a): the first rail entry of every signed-in user, no permission.
 * It was the card of "Inicio", the landing, which became V231's figure-free splash. The warning for a profile with no permission
 * moved here with it (UC-REP-003 A1 before). Loaded by the shell's `/por-atender` from `@bba/reporting`.
 */
@Component({
  selector: 'bba-pending-page',
  imports: [PageHeaderComponent, BannerComponent, PendingCardComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'reporting.pending.heading' | translate" [subtitle]="'reporting.pending.subtitle' | translate" />
    @if (noAccess()) {
      <bba-banner tone="warning" data-testid="no-access-notice">{{ 'reporting.home.noAccess' | translate }}</bba-banner>
    }
    <bba-pending-card [showHeading]="false" />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    bba-banner,
    bba-pending-card {
      box-sizing: border-box;
      max-width: 45rem;
    }
  `
})
export class PendingPage {
  private readonly store = inject(SessionStore);
  protected readonly noAccess = computed(() => this.store.permissions().size === 0);
}
