import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatTabLink, MatTabNav, MatTabNavPanel } from '@angular/material/tabs';
import { RouterLink, RouterLinkActive } from '@angular/router';

/** One tab: its label (already translated), the route it opens, and an id for tests. */
export interface TabLink {
  readonly id: string;
  readonly label: string;
  readonly route: string;
}

/**
 * Tabs between the pages of one screen (components.md, "Navigation"): each tab is a route, so the chosen tab survives a reload
 * and can be shared, and only the chosen tab's content is loaded. One style; the active tab is marked by Material's indicator
 * and `aria-current`. The page projects the tab's content (a `<router-outlet>` or the page itself) into the panel.
 */
@Component({
  selector: 'bba-tabs',
  imports: [MatTabNav, MatTabLink, MatTabNavPanel, RouterLink, RouterLinkActive],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <nav mat-tab-nav-bar [tabPanel]="panel" [attr.aria-label]="label()" mat-stretch-tabs="false" mat-align-tabs="start">
      @for (tab of tabs(); track tab.id) {
        <a
          mat-tab-link
          [routerLink]="tab.route"
          routerLinkActive
          #active="routerLinkActive"
          [routerLinkActiveOptions]="{ exact: true }"
          [active]="active.isActive"
          [attr.data-testid]="'tab-' + tab.id"
          >{{ tab.label }}</a
        >
      }
    </nav>
    <mat-tab-nav-panel #panel>
      <ng-content />
    </mat-tab-nav-panel>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class TabsComponent {
  /** What the tabs choose between, read by screen readers. */
  readonly label = input.required<string>();
  readonly tabs = input.required<readonly TabLink[]>();
}
