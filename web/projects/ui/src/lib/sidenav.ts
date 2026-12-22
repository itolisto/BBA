import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, ElementRef, Injector, afterNextRender, computed, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatIcon } from '@angular/material/icon';
import { NavigationEnd, Router, RouterLink } from '@angular/router';
import type { RailGroup, RailGroupId, RailHeading, RailLink, RailSoon, RailSubmenu } from '@bba/core';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { filter, map } from 'rxjs';

/** The path of an address, without its query string and fragment: a navigation that keeps it is the same page. */
function pathOf(url: string): string {
  return url.split(/[?#]/, 1)[0];
}

/** The entry that is active and the group it is shown in (an id listed in two groups is active in one only). */
export interface ActiveEntry {
  readonly group: RailGroupId;
  /** The entry's id; null when the page has no entry of its own and only its group is marked. */
  readonly id: string | null;
}

/** What the side panel shows: one group's entries, or the search's matches under one block per group. */
type Panel =
  | { readonly kind: 'group'; readonly id: RailGroupId; readonly label: string; readonly group: RailGroup }
  | {
      readonly kind: 'search';
      readonly id: 'search';
      readonly label: string;
      readonly results: readonly { readonly group: RailGroup; readonly entries: readonly (RailLink | RailSoon)[] }[];
    };

/**
 * The side navigation (components.md, "Navigation"; ADR-0028): V270's rail and side panel. The rail holds a brand card (a link to the
 * landing, `/`) with the tenant's company name, a search over the menu, the groups as headers and `[footer]` for the user and
 * sign-out, on V231's navy (ADR-0024). A click on a group's header opens its entries in a panel beside the rail, over the page
 * (one at a time; closed by a second click, Escape, ArrowLeft, "‹ Menú principal", a click or focus outside, or choosing an entry).
 * The header of the group holding the active entry carries `data-current`. A search shows its matches in the same panel. Below md
 * the panel replaces the group list inside the rail's overlay (a drill-in). An entry of a screen not built yet is greyed out with
 * "Próximamente", is no link and cannot be focused. The panel is a non-modal disclosure: no focus trap.
 *
 * A group's panel may hold one disclosure entry, a submenu (ADR-0028 amendment 1, V338's "Proceso de grabación de nóminas"): its
 * entries open in a second panel beside the first. A click, Enter, Space or ArrowRight on the trigger opens it and moves focus to its
 * first entry; ArrowUp and ArrowDown wrap; Escape, ArrowLeft inside it or its back control close only the second panel and return
 * focus to the trigger. Below md it is a third drill-in level.
 */
@Component({
  selector: 'bba-sidenav',
  imports: [MatIcon, NgTemplateOutlet, RouterLink, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[class.narrow]': 'narrow()',
    '(keydown.escape)': 'escape($event)',
    '(document:pointerdown)': 'outside($event)',
    '(document:focusin)': 'outside($event)'
  },
  template: `
    <div class="brand">
      <div class="brand-card">
        <a class="card" routerLink="/" data-testid="brand-home" [attr.aria-label]="'ui.sidenav.brandHome' | translate">
          <span class="chip">{{ 'ui.sidenav.brandChip' | translate }}</span>
          <span class="product">{{ 'ui.sidenav.brand' | translate }}</span>
        </a>
        <div class="company">
          <span class="text-overline">{{ 'ui.sidenav.company' | translate }}</span>
          <span class="name" data-testid="company-name">{{ company() }}</span>
        </div>
      </div>
    </div>
    <div class="switch"><ng-content select="[company-switch]" /></div>
    <div class="search">
      <mat-icon aria-hidden="true">search</mat-icon>
      <input
        #searchInput
        type="search"
        data-testid="menu-search"
        autocomplete="off"
        [attr.aria-label]="'ui.sidenav.searchLabel' | translate"
        [placeholder]="'ui.sidenav.search' | translate"
        [value]="query()"
        (input)="search($any($event.target).value)"
        (focus)="reopenSearch()"
        (keydown.escape)="$event.stopPropagation(); clearSearch()"
      />
    </div>
    <nav class="groups" [class.covered]="narrow() && panel() !== null" [attr.aria-label]="'ui.sidenav.label' | translate">
      @for (group of groups(); track group.id) {
        <div class="group" [attr.data-group]="group.id" [class.open]="opened() === group.id && panel()?.kind === 'group'">
          <button
            type="button"
            class="head"
            data-group-head
            [attr.data-entries]="links(group)"
            [attr.data-current]="current()?.group === group.id ? '' : null"
            [attr.aria-expanded]="opened() === group.id && panel()?.kind === 'group'"
            [attr.aria-controls]="'panel-' + group.id"
            (click)="toggle(group)"
          >
            <mat-icon class="icon" aria-hidden="true">{{ group.icon }}</mat-icon>
            <span class="title">{{ group.label | translate }}</span>
            @if (badgeOf(group); as waiting) {
              <span class="badge" data-testid="group-badge" aria-hidden="true">{{ shown(waiting) }}</span>
              <span class="sr-only">{{ 'ui.sidenav.waiting' | translate: { count: waiting } }}</span>
            }
            @if (current()?.group === group.id) {
              <span class="mark" aria-hidden="true"></span>
              <span class="sr-only">{{ 'ui.sidenav.currentGroup' | translate }}</span>
            }
            <mat-icon class="chevron" aria-hidden="true">chevron_right</mat-icon>
          </button>
        </div>
      }
    </nav>
    @if (panel(); as open) {
      <nav
        class="panel"
        [class.covered]="narrow() && sub() !== null"
        [id]="'panel-' + open.id"
        [attr.data-panel]="open.id"
        [attr.aria-labelledby]="'panel-title-' + open.id"
        (keydown)="panelKey($event)"
      >
        <div class="panel-head">
          @if (narrow()) {
            <button type="button" class="back" data-panel-back (click)="back()">
              <span aria-hidden="true">‹</span> {{ 'ui.sidenav.back' | translate }}
            </button>
          }
          <h2 class="panel-title" [id]="'panel-title-' + open.id">{{ open.label | translate }}</h2>
        </div>
        <div class="panel-body">
          @if (open.kind === 'group') {
            <ul class="entries">
              @for (entry of open.group.entries; track entry.id) {
                <li [class.heading-item]="entry.kind === 'heading'">
                  <ng-container *ngTemplateOutlet="row; context: { entry: entry, group: open.group }" />
                </li>
              }
            </ul>
          } @else {
            @for (result of open.results; track result.group.id) {
              <section class="results-group" [attr.data-results-group]="result.group.id">
                <h3 class="results-title">{{ result.group.label | translate }}</h3>
                <ul class="entries">
                  @for (entry of result.entries; track entry.id) {
                    <li><ng-container *ngTemplateOutlet="row; context: { entry: entry, group: result.group }" /></li>
                  }
                </ul>
              </section>
            } @empty {
              <p class="none" role="status">{{ 'ui.sidenav.noResults' | translate }}</p>
            }
          }
        </div>
      </nav>
    }
    @if (subpanel(); as second) {
      <nav
        class="subpanel"
        [id]="'subpanel-' + second.submenu.id"
        [attr.data-subpanel]="second.submenu.id"
        [attr.aria-labelledby]="'subpanel-title-' + second.submenu.id"
        (keydown)="subKey($event)"
      >
        <div class="panel-head">
          <button type="button" class="back" data-subpanel-back (click)="closeSub()">
            <span aria-hidden="true">‹</span> {{ second.submenu.back | translate }}
          </button>
          <h2 class="panel-title" [id]="'subpanel-title-' + second.submenu.id">{{ second.submenu.title | translate }}</h2>
        </div>
        <div class="panel-body">
          <ul class="entries">
            @for (entry of second.submenu.entries; track entry.id) {
              <li><ng-container *ngTemplateOutlet="row; context: { entry: entry, group: second.group }" /></li>
            }
          </ul>
        </div>
      </nav>
    }
    <ng-template #row let-entry="entry" let-group="group">
      @if (entry.kind === 'heading') {
        <span class="heading" data-heading>{{ entry.label | translate }}</span>
      } @else if (entry.kind === 'submenu') {
        <button
          type="button"
          class="item submenu"
          [class.open]="sub() === entry.id"
          [attr.data-submenu]="entry.id"
          [attr.data-entries]="submenuLinks(entry)"
          [attr.data-current]="submenuCurrent(group, entry) ? '' : null"
          [attr.aria-expanded]="sub() === entry.id"
          [attr.aria-controls]="'subpanel-' + entry.id"
          (click)="toggleSub(entry)"
        >
          <mat-icon aria-hidden="true">{{ entry.icon }}</mat-icon>
          <span class="label">{{ entry.label | translate }}</span>
          @if (submenuCurrent(group, entry)) {
            <span class="mark" aria-hidden="true"></span>
            <span class="sr-only">{{ 'ui.sidenav.currentGroup' | translate }}</span>
          }
          <mat-icon class="chevron" aria-hidden="true">chevron_right</mat-icon>
        </button>
      } @else if (entry.kind === 'link') {
        <a
          class="item"
          [routerLink]="entry.route"
          [queryParams]="entry.query ?? null"
          [class.active]="isActive(group, entry)"
          [attr.aria-current]="isActive(group, entry) ? 'page' : null"
          [attr.data-menu]="entry.id"
          (click)="choose(group)"
        >
          <mat-icon aria-hidden="true" [class.icon-filled]="isActive(group, entry)">{{ entry.icon }}</mat-icon>
          <span class="label">{{ entry.label | translate }}</span>
          @if (entry.badge) {
            <span class="badge" data-testid="menu-badge" aria-hidden="true">{{ shown(entry.badge) }}</span>
            <span class="sr-only">{{ 'ui.sidenav.waiting' | translate: { count: entry.badge } }}</span>
          }
        </a>
      } @else {
        <a class="item soon" role="link" aria-disabled="true" [attr.data-soon]="entry.id">
          <mat-icon aria-hidden="true">{{ entry.icon }}</mat-icon>
          <span class="label">{{ entry.label | translate }}</span>
          <span class="tag">{{ 'ui.sidenav.soon' | translate }}</span>
        </a>
      }
    </ng-template>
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
    // The brand card (ADR-0028, V270's 83 px card with radius 9 and no shadow) opens the landing, V231's splash (ADR-0024).
    .brand-card {
      display: flex;
      flex-direction: column;
      min-height: var(--rail-brand-height);
      border-radius: var(--radius-rail-brand);
      overflow: hidden;
    }
    .card {
      display: flex;
      flex: none;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-2) var(--space-3);
      background: var(--bg-surface);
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
      flex: 1;
      flex-direction: column;
      justify-content: center;
      padding: var(--space-2) var(--space-3);
      background: color-mix(in srgb, var(--nav-text) 8%, transparent);
    }
    .company .text-overline {
      color: var(--nav-text-muted);
      line-height: var(--line-height-tight);
    }
    .name {
      color: var(--nav-active-text);
      font-weight: var(--font-weight-bold);
      line-height: var(--line-height-tight);
      overflow-wrap: anywhere;
    }
    // "Cambiar empresa" (ADR-0028 amendment 1, item 7): the shell projects the button, only for a person with several companies, and
    // it takes the footer's tokens like the footer's own button.
    .switch:empty {
      display: none;
    }
    .switch {
      margin: 0 var(--space-3) var(--space-2);
      padding: var(--space-2);
      border-radius: var(--radius-button);
      background: var(--nav-footer-bg);
      border: 1px solid var(--nav-footer-border);
      color: var(--nav-footer-text);
      --mat-button-outlined-label-text-color: var(--nav-footer-text);
      --mat-button-outlined-outline-color: var(--nav-footer-control);
      --mat-button-outlined-state-layer-color: var(--nav-footer-text);
      --mat-button-outlined-container-shape: var(--radius-button);
    }
    .switch:focus-within {
      --focus-ring: var(--focus-ring-on-dark);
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
    .back:focus-visible,
    .item:focus-visible {
      outline: var(--focus-ring-width) solid var(--focus-ring-on-dark);
      outline-offset: calc(var(--focus-ring-width) * -1);
    }
    .groups {
      flex: 1;
      overflow-y: auto;
      padding: var(--space-1) var(--space-3) var(--space-3);
    }
    // Below md the panel replaces the group list (a drill-in): the list stays in the page, hidden, so focus can return to its header.
    .groups.covered {
      display: none;
    }
    // V270's group header (ADR-0028): 40 px, radius 4, the open one on its own surface with a 3 px edge in the splash's orange.
    .head {
      position: relative;
      display: flex;
      align-items: center;
      gap: var(--space-2);
      box-sizing: border-box;
      width: 100%;
      min-height: var(--control-height);
      padding: var(--space-1) var(--space-2);
      background: transparent;
      border: 0;
      border-radius: var(--radius-md);
      color: var(--nav-active-text);
      font: inherit;
      text-align: left;
      cursor: pointer;
    }
    .head:hover {
      background: var(--nav-hover-bg);
    }
    .group.open > .head {
      background: var(--nav-head-open-bg);
      box-shadow: inset 3px 0 0 var(--splash-accent);
    }
    .icon {
      flex: none;
      width: var(--icon-lg);
      height: var(--icon-lg);
      font-size: var(--icon-lg);
      color: var(--accent-light);
    }
    .title {
      flex: 1;
      overflow-wrap: anywhere;
      font-size: var(--font-size-rail-title);
      font-weight: var(--font-weight-bold);
      line-height: var(--line-height-tight);
    }
    // The current-group mark (ADR-0028, ours): a dot, distinct from the open state (the background and the edge).
    .mark {
      flex: none;
      width: var(--space-2);
      height: var(--space-2);
      background: var(--accent-light);
      border-radius: var(--radius-full);
    }
    .chevron {
      flex: none;
      color: var(--nav-text-muted);
    }
    // A count of work waiting (UX-4): a light pill with the rail's own navy for its figure, 12:1 in both themes; the figure is
    // hidden from a screen reader, which hears the sentence beside it.
    .badge {
      flex: none;
      min-width: var(--space-5);
      box-sizing: border-box;
      padding: 0 var(--space-2);
      background: var(--nav-panel-heading);
      border-radius: var(--radius-full);
      color: var(--nav-bg);
      font-size: var(--font-size-caption);
      font-weight: var(--font-weight-bold);
      line-height: var(--space-5);
      text-align: center;
    }
    // The panel (ADR-0028): beside the rail, over the page, full height, V270's width and its shadow.
    .panel,
    .subpanel {
      position: fixed;
      top: 0;
      bottom: 0;
      left: var(--sidenav-width);
      z-index: var(--z-nav-panel);
      display: flex;
      flex-direction: column;
      box-sizing: border-box;
      width: min(var(--nav-panel-width), calc(100vw - var(--sidenav-width)));
      background: var(--nav-panel-bg);
      border-right: 1px solid var(--nav-panel-border);
      box-shadow: var(--shadow-lg);
      color: var(--nav-active-text);
    }
    // The second panel (ADR-0028 amendment 1): over the page beside the first, the first panel's width and surface, nothing shifts.
    // From md the room is always there (rail + 2 panels < 960 px), so V338's covering mode is not built.
    .subpanel {
      left: calc(var(--sidenav-width) + var(--nav-panel-width));
      width: min(var(--nav-panel-width), calc(100vw - var(--sidenav-width) - var(--nav-panel-width)));
      border-right: 0;
      border-left: 1px solid var(--nav-panel-border);
    }
    // Below md a third drill-in level: the first panel is hidden (it stays in the page so focus can return to its trigger).
    .panel.covered {
      display: none;
    }
    :host(.narrow) .panel,
    :host(.narrow) .subpanel {
      position: static;
      flex: 1;
      width: auto;
      min-height: 0;
      border-right: 0;
      border-left: 0;
      box-shadow: none;
    }
    .panel-head {
      display: flex;
      flex: none;
      flex-direction: column;
      justify-content: center;
      gap: var(--space-1);
      box-sizing: border-box;
      min-height: var(--nav-panel-head-height);
      padding: var(--space-3) var(--space-4);
      background: var(--nav-panel-head-bg);
      border-bottom: 1px solid var(--nav-panel-divider);
    }
    .back {
      align-self: flex-start;
      padding: var(--space-1) var(--space-2);
      margin-left: calc(var(--space-2) * -1);
      background: transparent;
      border: 0;
      border-radius: var(--radius-md);
      color: var(--nav-text);
      font: inherit;
      font-size: var(--font-size-caption);
      cursor: pointer;
    }
    .back:hover {
      color: var(--nav-active-text);
    }
    .panel-title {
      margin: 0;
      font-size: var(--font-size-nav-panel-title);
      font-weight: var(--font-weight-bold);
      line-height: var(--line-height-tight);
      overflow-wrap: anywhere;
    }
    .panel-body {
      flex: 1;
      overflow-y: auto;
    }
    .entries {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .entries li {
      border-bottom: 1px solid color-mix(in srgb, var(--nav-active-text) 15%, transparent);
    }
    .item {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      box-sizing: border-box;
      min-height: var(--nav-panel-entry-height);
      padding: var(--space-2) var(--space-4);
      color: var(--nav-active-text);
      font-size: var(--font-size-nav-panel-entry);
      text-decoration: none;
    }
    a.item:not(.soon):hover,
    button.item:hover,
    .item.active,
    .item.open {
      background: var(--nav-panel-hover-bg);
    }
    // The disclosure entry: a button dressed as an entry; its open state takes the open group header's edge.
    button.item {
      width: 100%;
      background: transparent;
      border: 0;
      font: inherit;
      font-size: var(--font-size-nav-panel-entry);
      text-align: left;
      cursor: pointer;
    }
    button.item:hover,
    button.item.open {
      background: var(--nav-panel-hover-bg);
    }
    button.item.open {
      box-shadow: inset 3px 0 0 var(--splash-accent);
    }
    .item .chevron {
      color: var(--nav-text-muted);
    }
    .item.active {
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
      color: var(--accent-light);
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
    .soon mat-icon {
      color: inherit;
    }
    .soon .label {
      // The label's own width, so a tag that does not fit beside it wraps under it instead of squeezing it.
      flex: 1 1 auto;
    }
    .tag {
      flex: none;
      // A long label leaves the tag a line of its own, under the label.
      margin-left: calc(var(--icon-md) + var(--space-3));
      padding: 1px var(--space-2);
      border: 1px solid color-mix(in srgb, var(--nav-text-muted) 50%, transparent);
      border-radius: var(--radius-full);
      font-size: var(--font-size-caption);
    }
    // A heading inside a group ("Preparación" in Presupuestos) and a group's name over its search matches.
    .heading,
    .results-title {
      display: block;
      padding: var(--space-3) var(--space-4) var(--space-2);
      color: var(--nav-panel-heading);
      font-size: var(--font-size-nav-heading);
      font-weight: var(--font-weight-bold);
      letter-spacing: var(--letter-spacing-nav-heading);
      text-transform: uppercase;
    }
    .results-title {
      margin: 0;
      font-size: var(--font-size-small);
      letter-spacing: normal;
      text-transform: none;
    }
    .heading-item {
      border-bottom: 0;
    }
    .none {
      margin: 0;
      padding: var(--space-4);
      color: var(--nav-text-muted);
      font-size: var(--font-size-small);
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
  `
})
export class SidenavComponent {
  readonly company = input.required<string>();
  readonly groups = input.required<readonly RailGroup[]>();
  /** Below md the rail is an overlay and the panel replaces its group list (set by the shell, which owns the breakpoint). */
  readonly narrow = input(false);

  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly injector = inject(Injector);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly path = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => this.router.url)
    ),
    { initialValue: this.router.url }
  );

  protected readonly query = signal('');
  /** The group whose panel is open. */
  protected readonly opened = signal<RailGroupId | null>(null);
  /** The submenu whose second panel is open (one at a time, only inside an open group panel). */
  protected readonly sub = signal<string | null>(null);
  /** The search's results are showing (a search with text; closed by Escape, an outside click and choosing an entry). */
  private readonly searchOpen = signal(false);
  /** The group the last entry was chosen from, for an id listed in two groups (the books in Finanzas and Reportería). */
  private readonly from = signal<RailGroupId | null>(null);

  /** What was lit for the page before this one: a record page opened from another group's page keeps it (SHELL-09). */
  private previous: ActiveEntry | null = null;

  /** The one active entry; an id in two groups is active in the group it was chosen from, else in the first. */
  protected readonly active = computed(() => {
    const now = activeEntry(this.path(), this.groups(), this.from(), this.previous);
    this.previous = now;
    return now;
  });
  /** The group whose header carries the current-page mark. */
  protected readonly current = this.active;

  /** The panel on show: the search's matches while it has text and is open, else the open group's entries. */
  protected readonly panel = computed<Panel | null>(() => {
    const text = fold(this.query().trim());
    if (text && this.searchOpen()) {
      const has = (key: string) => fold(this.translate.instant(key)).includes(text);
      // An entry is found by its label or by one of its keywords: the page's title, tabs, acronyms and synonyms (UX-3, SHELL-02).
      const found = (entry: RailLink | RailSoon) =>
        has(entry.label) || (entry.kind === 'link' && (entry.keywords ?? []).some((key) => has(key)));
      const results = this.groups()
        .map((group) => {
          // A submenu's entries are listed flat under their group; the trigger itself is no result.
          const entries = flatEntries(group).filter((entry): entry is RailLink | RailSoon => entry.kind !== 'heading');
          return { group, entries: has(group.label) ? entries : entries.filter(found) };
        })
        .filter((result) => result.entries.length > 0);
      return { kind: 'search', id: 'search', label: 'ui.sidenav.results', results };
    }
    const group = this.groups().find((candidate) => candidate.id === this.opened());
    return group ? { kind: 'group', id: group.id, label: group.label, group } : null;
  });

  /** The second panel on show: the open submenu of the open group's panel. */
  protected readonly subpanel = computed(() => {
    const open = this.panel();
    const id = this.sub();
    if (id === null || open?.kind !== 'group') return null;
    const submenu = open.group.entries.find((entry): entry is RailSubmenu => entry.kind === 'submenu' && entry.id === id);
    return submenu ? { submenu, group: open.group } : null;
  });

  constructor() {
    // Choosing an entry (or any navigation to another page) closes the panel and the search. A navigation that stays on the
    // page's path (a screen keeping its filters or selection in the query string, `replaceUrl`) is not a choice: it can land a moment
    // after the person opened a panel, and must not close it.
    let current = pathOf(this.router.url);
    this.router.events.pipe(filter((event) => event instanceof NavigationEnd)).subscribe((event) => {
      const next = pathOf(event.urlAfterRedirects);
      if (next === current) return;
      current = next;
      this.close(true);
    });
  }

  /** The work waiting behind a group: the sum of its entries' counts (UX-4), shown on the header, since the entries sit in the closed panel. */
  protected badgeOf(group: RailGroup): number {
    return flatEntries(group).reduce((sum, entry) => sum + (entry.kind === 'link' ? (entry.badge ?? 0) : 0), 0);
  }

  /** A count as it is drawn: up to 99, then "99+". */
  protected shown(count: number): string {
    return count > 99 ? '99+' : String(count);
  }

  protected toggle(group: RailGroup): void {
    if (this.opened() === group.id && this.panel()?.kind === 'group') {
      this.close();
      return;
    }
    this.query.set('');
    this.searchOpen.set(false);
    this.sub.set(null);
    this.opened.set(group.id);
    this.focusLater(() => this.host.nativeElement.querySelector<HTMLElement>(FIRST_ENTRY));
  }

  protected choose(group: RailGroup): void {
    this.from.set(group.id);
    this.close(true);
  }

  protected search(value: string): void {
    this.query.set(value);
    this.sub.set(null);
    this.opened.set(null);
    this.searchOpen.set(value.trim() !== '');
  }

  protected reopenSearch(): void {
    if (this.query().trim() !== '') this.searchOpen.set(true);
  }

  /** Escape in the search field: clear the text, which closes the results. */
  protected clearSearch(): void {
    this.query.set('');
    this.searchOpen.set(false);
  }

  /** Close the panel; `andSearch` also clears the search text (an entry was chosen). */
  private close(andSearch = false): void {
    this.opened.set(null);
    this.sub.set(null);
    this.searchOpen.set(false);
    if (andSearch) this.query.set('');
  }

  /** The trigger: opens the second panel with focus on its first entry, or closes it when it is open. */
  protected toggleSub(entry: RailSubmenu): void {
    if (this.sub() === entry.id) this.closeSub();
    else this.openSub(entry.id);
  }

  private openSub(id: string): void {
    this.sub.set(id);
    this.focusLater(
      () =>
        this.host.nativeElement.querySelector<HTMLElement>('.subpanel a[data-menu]') ??
        this.host.nativeElement.querySelector<HTMLElement>('[data-subpanel-back]')
    );
  }

  /** "‹ Menú de nóminas", Escape or ArrowLeft in the second panel: only it closes, focus returns to its trigger. */
  protected closeSub(): void {
    const id = this.sub();
    if (id === null) return;
    this.sub.set(null);
    this.focusLater(() => this.host.nativeElement.querySelector<HTMLElement>(`[data-submenu="${id}"]`));
  }

  /** ArrowUp and ArrowDown walk the second panel's entries and wrap; ArrowLeft closes it. */
  protected subKey(event: KeyboardEvent): void {
    if (event.key === 'ArrowLeft') {
      event.preventDefault();
      this.closeSub();
      return;
    }
    this.walk(event, '.subpanel a[data-menu]');
  }

  /** "‹ Menú principal": back to the group list, focus on the header the panel opened from (the search field after a search). */
  protected back(): void {
    const open = this.panel();
    if (!open) return;
    const searched = open.kind === 'search';
    this.close(searched);
    this.focusLater(() =>
      searched
        ? this.host.nativeElement.querySelector<HTMLElement>('[data-testid="menu-search"]')
        : this.host.nativeElement.querySelector<HTMLElement>(`[data-group="${open.id}"] [data-group-head]`)
    );
  }

  /**
   * Escape anywhere in the rail or the panels closes the second panel first, then the first panel (below md the next Escape reaches
   * the overlay and closes it).
   */
  protected escape(event: Event): void {
    if (this.sub() !== null) {
      event.stopPropagation();
      event.preventDefault();
      this.closeSub();
      return;
    }
    if (!this.panel()) return;
    event.stopPropagation();
    event.preventDefault();
    this.back();
  }

  /** ArrowUp and ArrowDown walk the panel's entries and wrap; ArrowLeft closes the panel; ArrowRight on the trigger opens its panel. */
  protected panelKey(event: KeyboardEvent): void {
    if (event.key === 'ArrowLeft') {
      event.preventDefault();
      this.back();
      return;
    }
    const trigger = event.target instanceof Element ? event.target.closest<HTMLElement>('[data-submenu]') : null;
    if (event.key === 'ArrowRight' && trigger) {
      event.preventDefault();
      this.openSub(trigger.dataset['submenu'] ?? '');
      return;
    }
    this.walk(event, '.panel a[data-menu], .panel button[data-submenu]');
  }

  private walk(event: KeyboardEvent, selector: string): void {
    if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
    const items = Array.from(this.host.nativeElement.querySelectorAll<HTMLElement>(selector));
    if (items.length === 0) return;
    event.preventDefault();
    const at = items.indexOf(document.activeElement as HTMLElement);
    const step = event.key === 'ArrowDown' ? 1 : -1;
    const next = at < 0 ? (step === 1 ? 0 : items.length - 1) : (at + step + items.length) % items.length;
    items[next].focus();
  }

  /** A pointer or focus outside the rail and the panel closes the panel. */
  protected outside(event: Event): void {
    if (!this.panel()) return;
    if (event.target instanceof Node && !this.host.nativeElement.contains(event.target)) this.close();
  }

  private focusLater(find: () => HTMLElement | null): void {
    afterNextRender(() => find()?.focus(), { injector: this.injector });
  }

  protected isActive(group: RailGroup, entry: RailLink): boolean {
    const active = this.active();
    return active !== null && active.group === group.id && active.id === entry.id;
  }

  /** The ids of a group's built entries (a submenu's included), for the e2e helper that opens the group holding an entry. */
  protected links(group: RailGroup): string {
    return linkIds(flatEntries(group));
  }

  /** The ids of a submenu's built entries, for the e2e helper that opens the second panel holding an entry. */
  protected submenuLinks(entry: RailSubmenu): string {
    return linkIds(entry.entries);
  }

  /** The active entry is one of the submenu's: its trigger carries the current-page mark, as the group's header does. */
  protected submenuCurrent(group: RailGroup, entry: RailSubmenu): boolean {
    const active = this.active();
    return active !== null && active.group === group.id && entry.entries.some((child) => child.id === active.id);
  }
}

/** The first thing the keyboard reaches in a group's panel: a built entry or the submenu's trigger. */
const FIRST_ENTRY = '.panel a[data-menu], .panel button[data-submenu]';

/** A group's entries with its submenus' entries in place of the trigger (they are listed, searched and lit as the group's own). */
export function flatEntries(group: RailGroup): readonly (RailLink | RailSoon | RailHeading)[] {
  return group.entries.flatMap<RailLink | RailSoon | RailHeading>((entry) => (entry.kind === 'submenu' ? entry.entries : [entry]));
}

function linkIds(entries: readonly { readonly kind: string; readonly id: string }[]): string {
  return entries
    .filter((entry) => entry.kind === 'link')
    .map((entry) => entry.id)
    .join(' ');
}

/** Lower case without accents, so "balanza" finds "Balanza" and "poliza" finds "Póliza". */
function fold(text: string): string {
  return text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
}

/** The first segment of a path: `/activos-fijos/carga-inicial` is `activos-fijos`. */
const firstSegment = (path: string): string => path.split('/')[1] ?? '';

/**
 * The one active entry of the menu for a URL: the longest route the path is, or is under (`/ventas/cobros/…` is "Cobros", not also
 * "Facturas de venta", whose route `/ventas` it starts with too). Among entries of that one route (a screen two entries open with
 * different queries), the first whose query the URL holds wins, else the first of them. The fragment never counts. An entry listed
 * in two groups (the books) is active in `prefer` when that group has it, else in the first group that does. "Próximamente"
 * entries have no route and never count.
 *
 * SHELL-09: a page below an entry's route (a record: `/contabilidad/partidas/<id>`) opened from a page of another group keeps what
 * was lit there (`previous`, the entry that was active a page ago), so opening a depreciation's entry does not move the mark to
 * Finanzas (unless that group's panel is where the person just chose: `prefer`); a page an entry lists in `alsoRoutes` is that entry's own
 * (the customer statement, under `/ventas`); a page no entry holds (the assets' opening load) is marked on the group whose entries share its first path segment, with
 * no entry lit (`id` null), the `previous` group first.
 */
export function activeEntry(
  url: string,
  groups: readonly RailGroup[],
  prefer: RailGroupId | null = null,
  previous: ActiveEntry | null = null
): ActiveEntry | null {
  const [path, rest = ''] = url.split('#')[0].split('?');
  const query = new URLSearchParams(rest);
  let best: { group: RailGroupId; entry: RailLink; route: string; matches: boolean } | null = null;
  for (const group of groups) {
    for (const entry of flatEntries(group)) {
      if (entry.kind !== 'link') continue;
      // The route the path is, or is under, and that is the longest of the entry's own and its `alsoRoutes`.
      const route = [entry.route, ...(entry.alsoRoutes ?? [])]
        .filter((candidate) => path === candidate || path.startsWith(`${candidate}/`))
        .sort((a, b) => b.length - a.length)[0];
      if (route === undefined) continue;
      const matches = Object.entries(entry.query ?? {}).every(([key, value]) => query.get(key) === value);
      const longer = best === null || route.length > best.route.length;
      const sameRoute = best !== null && route === best.route;
      const sameButMatches = sameRoute && matches && !best?.matches;
      const sameEntryInPreferred = sameRoute && entry.id === best?.entry.id && group.id === prefer && best?.group !== prefer;
      if (longer || sameButMatches || sameEntryInPreferred) best = { group: group.id, entry, route, matches };
    }
  }
  const stays = previous !== null && groups.some((group) => group.id === previous.group);
  if (best) {
    // A record page below the entry's route, reached from another group's page: the user's place does not move. An entry just chosen
    // from its own group's panel (`prefer`) is no record page: a tab of it (`…/aprobaciones/por-revisar`) lights its own group.
    if (stays && path !== best.route && previous.group !== best.group && prefer !== best.group) return previous;
    return { group: best.group, id: best.entry.id };
  }
  const segment = firstSegment(path);
  if (!segment) return null;
  const sharing = groups.filter((group) =>
    flatEntries(group).some((entry) => entry.kind === 'link' && firstSegment(entry.route) === segment)
  );
  const home = sharing.find((group) => group.id === previous?.group) ?? sharing[0];
  return home ? { group: home.id, id: null } : null;
}
