import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIcon } from '@angular/material/icon';
import { NavigationEnd, Router, RouterLink, RouterLinkActive } from '@angular/router';
import type { MenuEntry, MenuGroup } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, map } from 'rxjs';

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
            [queryParams]="entry.query ?? null"
            [class.active]="entry.id === active()"
            [attr.aria-current]="entry.id === active() ? 'page' : null"
            [attr.data-menu]="entry.id"
          >
            <mat-icon aria-hidden="true" [class.icon-filled]="entry.id === active()">{{ entry.icon }}</mat-icon>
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
      box-sizing: border-box;
      min-height: var(--control-height);
      // A label of two lines ("Resultado por línea de negocio") keeps clear of the active rule below it.
      padding: var(--space-2) var(--space-4);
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

  private readonly router = inject(Router);
  private readonly path = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => this.router.url)
    ),
    { initialValue: this.router.url }
  );

  /** The id of the one active entry (`activeEntry`). */
  protected readonly active = computed(() => activeEntry(this.path(), this.groups()));
}

/**
 * The one active entry of the menu for a URL: the longest route the path is, or is under (`/ventas/cobros/…` is "Cobros", not also
 * "Facturas de venta", whose route `/ventas` it starts with too). Among entries of that one route (a screen two entries open with
 * different queries), the first whose query the URL holds wins, else the first of them. The fragment never counts.
 */
export function activeEntry(url: string, groups: readonly MenuGroup[]): string | null {
  const [path, rest = ''] = url.split('#')[0].split('?');
  const query = new URLSearchParams(rest);
  let best: MenuEntry | null = null;
  let bestMatches = false;
  for (const group of groups) {
    for (const entry of group.entries) {
      if (path !== entry.route && !path.startsWith(`${entry.route}/`)) continue;
      const matches = Object.entries(entry.query ?? {}).every(([key, value]) => query.get(key) === value);
      const longer = best === null || entry.route.length > best.route.length;
      const sameButMatches = best !== null && entry.route === best.route && matches && !bestMatches;
      if (longer || sameButMatches) {
        best = entry;
        bestMatches = matches;
      }
    }
  }
  return best?.id ?? null;
}
