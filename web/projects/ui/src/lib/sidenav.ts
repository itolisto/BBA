import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIcon } from '@angular/material/icon';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import type { RailGroup, RailGroupId, RailLink } from '@bba/core';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { filter, map } from 'rxjs';

/** The entry that is active and the group it is shown in (an id listed in two groups is active in one only). */
export interface ActiveEntry {
  readonly group: RailGroupId;
  readonly id: string;
}

/**
 * The side navigation (components.md, "Navigation"; ADR-0020): V136's rail. A brand card (a link to the landing, `/`) with the
 * tenant's company name, a search
 * over the menu, the groups as an accordion (one open at a time; the active entry's group opens on every navigation), one
 * active entry (gradient, `aria-current`) and `[footer]` for the user and sign-out, on V231's navy (ADR-0024); the group titles in
 * Open Sans 800 (ADR-0024). An entry of a screen not built yet is greyed
 * out with "Próximamente", is no link and cannot be focused.
 */
@Component({
  selector: 'bba-sidenav',
  imports: [MatIcon, RouterLink, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="brand">
      <a class="card" routerLink="/" data-testid="brand-home" [attr.aria-label]="'ui.sidenav.brandHome' | translate">
        <span class="chip">{{ 'ui.sidenav.brandChip' | translate }}</span>
        <span class="product">{{ 'ui.sidenav.brand' | translate }}</span>
      </a>
      <div class="company">
        <span class="text-overline">{{ 'ui.sidenav.company' | translate }}</span>
        <span class="name" data-testid="company-name">{{ company() }}</span>
      </div>
    </div>
    <div class="search">
      <mat-icon aria-hidden="true">search</mat-icon>
      <input
        type="search"
        data-testid="menu-search"
        autocomplete="off"
        [attr.aria-label]="'ui.sidenav.searchLabel' | translate"
        [placeholder]="'ui.sidenav.search' | translate"
        [value]="query()"
        (input)="query.set($any($event.target).value)"
        (keydown.escape)="$event.stopPropagation(); query.set('')"
      />
    </div>
    <nav [attr.aria-label]="'ui.sidenav.label' | translate">
      @for (group of shown(); track group.id) {
        <div class="group" [attr.data-group]="group.id" [class.open]="isOpen(group)">
          <button
            type="button"
            class="head"
            data-group-head
            [attr.data-entries]="links(group)"
            [attr.aria-expanded]="isOpen(group)"
            [attr.aria-controls]="'menu-' + group.id"
            (click)="toggle(group)"
          >
            <span class="tile"
              ><mat-icon aria-hidden="true">{{ group.icon }}</mat-icon></span
            >
            <span class="title">{{ group.label | translate }}</span>
            <mat-icon class="chevron" aria-hidden="true">expand_more</mat-icon>
          </button>
          @if (isOpen(group)) {
            <ul class="subs" [id]="'menu-' + group.id">
              @for (entry of group.entries; track entry.id) {
                <li>
                  @if (entry.kind === 'link') {
                    <a
                      class="item"
                      [routerLink]="entry.route"
                      [queryParams]="entry.query ?? null"
                      [class.active]="isActive(group, entry)"
                      [attr.aria-current]="isActive(group, entry) ? 'page' : null"
                      [attr.data-menu]="entry.id"
                    >
                      <mat-icon aria-hidden="true" [class.icon-filled]="isActive(group, entry)">{{ entry.icon }}</mat-icon>
                      <span class="label">{{ entry.label | translate }}</span>
                    </a>
                  } @else {
                    <a class="item soon" role="link" aria-disabled="true" [attr.data-soon]="entry.id">
                      <mat-icon aria-hidden="true">{{ entry.icon }}</mat-icon>
                      <span class="label">{{ entry.label | translate }}</span>
                      <span class="tag">{{ 'ui.sidenav.soon' | translate }}</span>
                    </a>
                  }
                </li>
              }
            </ul>
          }
        </div>
      } @empty {
        <p class="none" role="status">{{ 'ui.sidenav.noResults' | translate }}</p>
      }
    </nav>
    <div class="footer"><ng-content select="[footer]" /></div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100%;
      background: linear-gradient(180deg, var(--nav-bg), var(--nav-bg-end));
      color: var(--nav-text);
    }
    .brand {
      padding: var(--space-4) var(--space-3) var(--space-3);
    }
    // The brand card opens the landing, V231's splash (ADR-0024).
    .card {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-3) var(--space-4);
      background: var(--bg-surface);
      border-radius: var(--radius-card) var(--radius-card) 0 0;
      color: inherit;
      text-decoration: none;
    }
    .chip {
      padding: var(--space-1) var(--space-2);
      background: var(--accent);
      color: var(--on-accent);
      border-radius: var(--radius-full);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-bold);
    }
    .product {
      color: var(--text-primary);
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-bold);
    }
    .company {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding: var(--space-3) var(--space-4);
      background: color-mix(in srgb, var(--nav-text) 8%, transparent);
      border-radius: 0 0 var(--radius-card) var(--radius-card);
    }
    .company .text-overline {
      color: var(--nav-text-muted);
    }
    .name {
      color: var(--nav-active-text);
      font-weight: var(--font-weight-bold);
      overflow-wrap: anywhere;
    }
    .search {
      position: relative;
      margin: 0 var(--space-3) var(--space-2);
    }
    .search mat-icon {
      position: absolute;
      top: 50%;
      left: var(--space-3);
      transform: translateY(-50%);
      color: var(--nav-text-muted);
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
      pointer-events: none;
    }
    .search input {
      box-sizing: border-box;
      width: 100%;
      height: var(--control-height);
      padding: 0 var(--space-3) 0 calc(var(--space-3) * 2 + var(--icon-md));
      background: color-mix(in srgb, var(--nav-text) 10%, transparent);
      border: 1px solid color-mix(in srgb, var(--nav-text) 20%, transparent);
      border-radius: var(--radius-control);
      color: var(--nav-active-text);
      font: inherit;
      font-size: var(--font-size-small);
    }
    .search input::placeholder {
      color: var(--nav-text-muted);
      opacity: 1;
    }
    .search input:focus-visible,
    .head:focus-visible,
    .item:focus-visible {
      outline: var(--focus-ring-width) solid var(--focus-ring-on-dark);
      outline-offset: calc(var(--focus-ring-width) * -1);
    }
    nav {
      flex: 1;
      overflow-y: auto;
      padding: var(--space-1) var(--space-3) var(--space-3);
    }
    .none {
      padding: var(--space-3);
      color: var(--nav-text-muted);
      font-size: var(--font-size-small);
    }
    .head {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      box-sizing: border-box;
      width: 100%;
      min-height: var(--control-height);
      padding: var(--space-1) var(--space-2);
      background: transparent;
      border: 0;
      border-radius: var(--radius-nav);
      color: var(--nav-active-text);
      font: inherit;
      font-size: var(--font-size-small);
      font-weight: var(--font-weight-bold);
      text-align: left;
      cursor: pointer;
    }
    .head:hover,
    .group.open > .head {
      background: var(--nav-hover-bg);
    }
    .tile {
      display: grid;
      flex: none;
      place-items: center;
      width: var(--control-height-compact);
      height: var(--control-height-compact);
      background: color-mix(in srgb, var(--nav-text) 8%, transparent);
      border: 1px solid color-mix(in srgb, var(--nav-text) 14%, transparent);
      border-radius: var(--radius-nav);
      color: var(--accent-light);
    }
    .tile mat-icon {
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    // V231's group title (ADR-0024, 1b): Open Sans 800 at a fixed 15 px, the one place besides the splash that uses it.
    .title {
      flex: 1;
      overflow-wrap: anywhere;
      font-family: var(--font-display); // design-audit-ignore: the display face, the shared rail only (ADR-0024)
      font-size: var(--font-size-rail-title);
      font-weight: var(--font-weight-extrabold);
      letter-spacing: var(--letter-spacing-display);
      line-height: var(--line-height-tight);
    }
    .chevron {
      flex: none;
      color: var(--nav-text-muted);
      transition: transform 0.15s;
    }
    .group.open > .head .chevron {
      transform: rotate(180deg);
    }
    .subs {
      margin: var(--space-1) 0 var(--space-2);
      padding: 0;
      list-style: none;
    }
    .item {
      position: relative;
      display: flex;
      align-items: center;
      gap: var(--space-2);
      box-sizing: border-box;
      min-height: var(--control-height-compact);
      margin-left: var(--space-4);
      padding: var(--space-1) var(--space-3);
      border-radius: var(--radius-nav);
      color: var(--nav-text);
      font-size: var(--font-size-small);
      text-decoration: none;
    }
    a.item:not(.soon):hover {
      background: var(--nav-hover-bg);
      color: var(--nav-active-text);
    }
    .item.active {
      background: linear-gradient(90deg, var(--nav-active-bg), var(--nav-active-bg-end));
      box-shadow: var(--shadow-md);
      color: var(--nav-active-text);
      font-weight: var(--font-weight-bold);
    }
    .item.active::after {
      content: '';
      flex: none;
      width: var(--space-2);
      height: var(--space-2);
      background: var(--accent-light);
      border-radius: var(--radius-full);
    }
    .item mat-icon {
      flex: none;
      font-size: var(--icon-md);
      width: var(--icon-md);
      height: var(--icon-md);
    }
    .label {
      flex: 1;
      overflow-wrap: anywhere;
    }
    .soon {
      flex-wrap: wrap;
      color: var(--nav-text-muted);
      cursor: default;
    }
    .soon .label {
      // The label's own width, so a tag that does not fit beside it wraps under it instead of squeezing it.
      flex: 1 1 auto;
    }
    .tag {
      flex: none;
      // A long label leaves the tag a line of its own, under the label.
      margin-left: calc(var(--icon-md) + var(--space-2));
      padding: 1px var(--space-2);
      border: 1px solid color-mix(in srgb, var(--nav-text-muted) 50%, transparent);
      border-radius: var(--radius-full);
      font-size: var(--font-size-caption);
    }
    // V231's navy footer (ADR-0024): white text and an outlined button whose boundary and hover are the footer's own tokens. The
    // Material button variables cascade from here, so the footer needs no global override.
    .footer {
      padding: var(--space-4) var(--space-4);
      background: var(--nav-footer-bg);
      border-top: 1px solid var(--nav-footer-border);
      color: var(--nav-footer-text);
      --mat-button-outlined-label-text-color: var(--nav-footer-text);
      --mat-button-outlined-outline-color: var(--nav-footer-control);
      --mat-button-outlined-state-layer-color: var(--nav-footer-text);
      --mat-button-outlined-container-shape: var(--radius-button);
    }
    .footer:focus-within {
      --focus-ring: var(--focus-ring-on-dark);
    }
    @media (prefers-reduced-motion: reduce) {
      .chevron {
        transition: none;
      }
    }
  `
})
export class SidenavComponent {
  readonly company = input.required<string>();
  readonly groups = input.required<readonly RailGroup[]>();

  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly path = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => this.router.url)
    ),
    { initialValue: this.router.url }
  );

  protected readonly query = signal('');
  /** The one group open (the accordion); a search opens every group that matches instead. */
  private readonly opened = signal<RailGroupId | null>(null);

  /** The groups to show: all of them, or with a search only the groups and entries whose label has the text. */
  protected readonly shown = computed<RailGroup[]>(() => {
    const text = fold(this.query().trim());
    if (!text) return [...this.groups()];
    const has = (key: string) => fold(this.translate.instant(key)).includes(text);
    return this.groups()
      .map((group) => (has(group.label) ? group : { ...group, entries: group.entries.filter((entry) => has(entry.label)) }))
      .filter((group) => group.entries.length > 0);
  });

  /** The one active entry; an id in two groups is active in the open one, else in the first. */
  protected readonly active = computed(() => activeEntry(this.path(), this.groups(), this.opened()));

  constructor() {
    // Each navigation (and the menu arriving) opens the group of the active entry, unless the open one holds it too.
    effect(() => {
      const found = activeEntry(this.path(), this.groups(), untracked(this.opened));
      if (found) untracked(() => this.opened.set(found.group));
    });
  }

  protected isOpen(group: RailGroup): boolean {
    return this.query().trim() !== '' || this.opened() === group.id;
  }

  protected toggle(group: RailGroup): void {
    this.opened.set(this.opened() === group.id ? null : group.id);
  }

  protected isActive(group: RailGroup, entry: RailLink): boolean {
    const active = this.active();
    return active !== null && active.group === group.id && active.id === entry.id;
  }

  /** The ids of a group's built entries, for the e2e helper that opens the group holding an entry. */
  protected links(group: RailGroup): string {
    return group.entries
      .filter((entry) => entry.kind === 'link')
      .map((entry) => entry.id)
      .join(' ');
  }
}

/** Lower case without accents, so "balanza" finds "Balanza" and "poliza" finds "Póliza". */
function fold(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
}

/**
 * The one active entry of the menu for a URL: the longest route the path is, or is under (`/ventas/cobros/…` is "Cobros", not also
 * "Facturas de venta", whose route `/ventas` it starts with too). Among entries of that one route (a screen two entries open with
 * different queries), the first whose query the URL holds wins, else the first of them. The fragment never counts. An entry listed
 * in two groups (the books) is active in `prefer` when that group has it, else in the first group that does. "Próximamente"
 * entries have no route and never count.
 */
export function activeEntry(url: string, groups: readonly RailGroup[], prefer: RailGroupId | null = null): ActiveEntry | null {
  const [path, rest = ''] = url.split('#')[0].split('?');
  const query = new URLSearchParams(rest);
  let best: { group: RailGroupId; entry: RailLink; matches: boolean } | null = null;
  for (const group of groups) {
    for (const entry of group.entries) {
      if (entry.kind !== 'link') continue;
      if (path !== entry.route && !path.startsWith(`${entry.route}/`)) continue;
      const matches = Object.entries(entry.query ?? {}).every(([key, value]) => query.get(key) === value);
      const longer = best === null || entry.route.length > best.entry.route.length;
      const sameRoute = best !== null && entry.route === best.entry.route;
      const sameButMatches = sameRoute && matches && !best?.matches;
      const sameEntryInPreferred = sameRoute && entry.id === best?.entry.id && group.id === prefer && best?.group !== prefer;
      if (longer || sameButMatches || sameEntryInPreferred) best = { group: group.id, entry, matches };
    }
  }
  return best ? { group: best.group, id: best.entry.id } : null;
}
