import { Injectable, inject, signal } from '@angular/core';
import { NavigationExtras, Router, UrlTree } from '@angular/router';

/** The key of the router's navigation state that carries the page a record was opened from. */
export const ORIGIN_STATE_KEY = 'bbaOrigin';

/** A page the user can go back to: its address (path and query, so the list comes back with its filters) and its title. */
export interface PageOrigin {
  /** A path inside the app, with its query string: `/ventas/cotizaciones?estado=ENVIADA`. */
  readonly url: string;
  /** The page's own title, the one in its header ("Cotizaciones"): the page header writes "Volver a {label}". */
  readonly label: string;
}

/** Where a record page's "Volver" goes: the page the user came from, or, on a direct link, the record's parent list. */
export interface BackTarget extends PageOrigin {
  /** True when the user came from [url] (carried in the navigation state), false for the fallback. */
  readonly fromOrigin: boolean;
}

/** Only a path inside the app may be a place to go back to (the same rule as `safeReturnUrl`, which sends anything else home). */
function isAppPath(url: unknown): url is string {
  return typeof url === 'string' && url.startsWith('/') && !url.startsWith('//') && !url.includes('\\') && !url.startsWith('/ingresar');
}

/** What the navigation state holds under [ORIGIN_STATE_KEY], when it is a well-formed origin; anything else is no origin. */
export function readOrigin(state: unknown): PageOrigin | null {
  if (typeof state !== 'object' || state === null) return null;
  const value = (state as Record<string, unknown>)[ORIGIN_STATE_KEY];
  if (typeof value !== 'object' || value === null) return null;
  const { url, label } = value as Record<string, unknown>;
  return isAppPath(url) && typeof label === 'string' && label.trim() !== '' ? { url, label: label.trim() } : null;
}

/**
 * Origin-aware "Volver" (UX-2, decision 2026-12-21; `patterns.md`, "Breadcrumbs and back navigation"). A page that opens a record
 * hands the router the page it is on, and the record page offers "Volver a <that page>", falling back to the record's parent list
 * when it was opened by a direct link, a bookmark or an emailed link. The origin travels in the router's navigation state
 * (`history.state`), so it survives a reload and the browser's own back and forward buttons, and it is never part of the address.
 *
 * **The page that opens a record** puts `origin.from()` in the navigation state:
 *
 * ```html
 * <a [routerLink]="['/ventas', sale.id]" [state]="origin.from()">{{ sale.number }}</a>
 * ```
 * ```ts
 * this.router.navigate(['/ventas', id], { state: this.origin.from() });
 * ```
 * (or `this.origin.open(['/ventas', id])`). `from()` is `undefined` when the page shows no title yet, which is a navigation with no
 * state and so a fallback on the record page. A record page that opens a sub-page, or another record, does the same, so each
 * page goes back one step.
 *
 * **The record page** reads it once, when it is built, and gives the result to its header:
 *
 * ```ts
 * protected readonly back = this.origin.back({ url: '/ventas', label: listTitle });
 * ```
 * ```html
 * <bba-page-header [title]="…" [back]="back" />
 * ```
 * The header draws the link ("Volver a Cotizaciones") and the router goes to [BackTarget.url] with `navigateByUrl`, never
 * `history.back()`. Read it once and keep the object: a screen that later changes its own query string (`replaceUrl`) drops the
 * state, so a second read would find no origin.
 */
@Injectable({ providedIn: 'root' })
export class OriginNav {
  private readonly router = inject(Router);
  private readonly title = signal<string | null>(null);

  /** The title of the page now showing, as its header gave it (read-only: the page header writes it). */
  readonly pageTitle = this.title.asReadonly();

  /** For the page header: the title of the page now showing, or null when it is going away. */
  setPageTitle(title: string | null): void {
    this.title.set(title);
  }

  /**
   * The navigation state that makes the page now showing the origin of the page about to open (`undefined` when this page has no
   * title to name it by). Call it at the click, while the page is still the current one.
   */
  from(): Record<string, PageOrigin> | undefined {
    const label = this.title()?.trim();
    const url = this.router.url;
    return label && isAppPath(url) ? { [ORIGIN_STATE_KEY]: { url, label } } : undefined;
  }

  /** Opens a page with the current one as its origin: `navigateByUrl` with `from()` in its state. */
  open(url: string | UrlTree, extras: Omit<NavigationExtras, 'state'> = {}): Promise<boolean> {
    return this.router.navigateByUrl(url, { ...extras, state: this.from() });
  }

  /**
   * The back target of the record page being built: the origin carried in the navigation that opened it, else [fallback], the
   * record's parent list (the list the page's menu entry opens, with the area's own label).
   */
  back(fallback: PageOrigin): BackTarget {
    const origin = this.arrived();
    return origin ? { ...origin, fromOrigin: true } : { ...fallback, fromOrigin: false };
  }

  /**
   * The page this one was opened from, or null when it was reached any other way (the rail, a direct link, a reload with no state).
   * For a top-level page that other pages link into (a list, a report): it draws "Volver a ..." only when someone sent the person
   * there, and none otherwise, since it has no parent to fall back to. Read it once, when the page is built, like [back].
   */
  arrived(): PageOrigin | null {
    return readOrigin(this.router.currentNavigation()?.extras.state) ?? readOrigin(historyState());
  }
}

function historyState(): unknown {
  return typeof history === 'undefined' ? null : history.state;
}
