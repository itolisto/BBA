import { Router } from '@angular/router';

/** Where the person came from: an in-app path and the name of the screen, already translated ("Libro de ventas · diciembre 2026"). */
export interface Origin {
  readonly url: string;
  readonly label: string;
}

/** The router-state key a link sets and the page reads (UX-2; patterns.md, "Breadcrumbs and back navigation"). */
const KEY = 'origin';

/**
 * The navigation state a link carries so the page it opens can send the person back: `[state]="originState(router.url, label)"` on a
 * `routerLink`. Only an in-app path is read back, so a crafted state cannot lead anywhere else.
 */
export function originState(url: string, label: string): { origin: Origin } {
  return { [KEY]: { url, label } } as { origin: Origin };
}

/** The origin a navigation state holds, or null when it holds none or one that is not an in-app path with a name. */
export function readOrigin(state: unknown): Origin | null {
  const value = state && typeof state === 'object' ? (state as Record<string, unknown>)[KEY] : null;
  if (!value || typeof value !== 'object') return null;
  const { url, label } = value as Record<string, unknown>;
  const inApp = typeof url === 'string' && url.startsWith('/') && !url.startsWith('//') && !url.includes('://');
  return inApp && typeof label === 'string' && label.trim() ? { url, label } : null;
}

/**
 * The back target of a page (UX-2): where the person came from when the link said so, the page's parent list (`fallback`) on a direct
 * link, a reload or a bookmark. Reads the state of the navigation in progress, else the one the browser kept for this entry.
 */
export function backTarget(router: Router, fallback: Origin): Origin {
  const state = router.currentNavigation()?.extras.state ?? (typeof history === 'undefined' ? null : history.state);
  return readOrigin(state) ?? fallback;
}
