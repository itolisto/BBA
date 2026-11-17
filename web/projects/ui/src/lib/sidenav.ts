import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { RouterLink, RouterLinkActive } from '@angular/router';
import type { MenuGroup } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The side navigation (components.md, "Navigation"): the tenant's company name in the header, the groups the user may open, one
 * active item (gold rule, filled icon, `aria-current`), and `[footer]` for the user and sign-out.
 */
@Component({
  selector: 'bba-sidenav',
  imports: [MatIcon, RouterLink, RouterLinkActive, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="company">
      <span class="text-overline">{{ 'ui.sidenav.company' | translate }}</span>
      <span class="name" data-testid="company-name">{{ company() }}</span>
    </div>
    <nav [attr.aria-label]="'ui.sidenav.label' | translate">
      <a
        class="item"
        routerLink="/"
        routerLinkActive="active"
        ariaCurrentWhenActive="page"
        [routerLinkActiveOptions]="{ exact: true }"
        #home="routerLinkActive"
      >
        <mat-icon aria-hidden="true" [class.icon-filled]="home.isActive">home</mat-icon>
        <span>{{ 'ui.sidenav.home' | translate }}</span>
      </a>
      @for (group of groups(); track group.id) {
        <p class="group">{{ group.label | translate }}</p>
        @for (entry of group.entries; track entry.id) {
          <a
            class="item"
            [routerLink]="entry.route"
            routerLinkActive="active"
            ariaCurrentWhenActive="page"
            [attr.data-menu]="entry.id"
            #link="routerLinkActive"
          >
            <mat-icon aria-hidden="true" [class.icon-filled]="link.isActive">{{ entry.icon }}</mat-icon>
            <span>{{ entry.label | translate }}</span>
          </a>
        }
      }
    </nav>
    <div class="footer"><ng-content select="[footer]" /></div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100%;
      background: var(--nav-bg);
      color: var(--nav-text);
    }
    .company {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding: var(--space-4);
      border-bottom: 1px solid var(--border-strong);
    }
    .company .text-overline {
      color: var(--nav-text-muted);
    }
    .name {
      color: var(--nav-active-text);
      font-weight: var(--font-weight-semibold);
      overflow-wrap: anywhere;
    }
    nav {
      flex: 1;
      overflow-y: auto;
      padding: var(--space-2) 0;
    }
    .group {
      padding: var(--space-4) var(--space-4) var(--space-1);
      color: var(--nav-text-muted);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-semibold);
      text-transform: uppercase;
      letter-spacing: var(--letter-spacing-overline);
    }
    .item {
      position: relative;
      display: flex;
      align-items: center;
      gap: var(--space-3);
      min-height: var(--control-height);
      padding: 0 var(--space-4);
      color: var(--nav-text);
      font-size: var(--font-size-small);
      font-weight: var(--font-weight-medium);
      text-decoration: none;
    }
    .item:hover {
      background: var(--nav-active-bg);
    }
    .item:focus-visible {
      outline-color: var(--focus-ring-on-dark);
      outline-offset: calc(var(--focus-ring-width) * -1);
    }
    .item.active {
      background: var(--nav-active-bg);
      color: var(--nav-active-text);
      font-weight: var(--font-weight-semibold);
    }
    .item.active::after {
      content: '';
      position: absolute;
      left: var(--space-4);
      right: var(--space-4);
      bottom: var(--space-1);
      border-bottom: 2px solid var(--accent);
    }
    .item mat-icon {
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    .footer {
      padding: var(--space-3) var(--space-4) var(--space-4);
      border-top: 1px solid var(--border-strong);
    }
  `
})
export class SidenavComponent {
  readonly company = input.required<string>();
  readonly groups = input.required<readonly MenuGroup[]>();
}
