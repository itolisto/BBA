/**
 * A month's book read page by page for print (the purchases book, UC-REP-001, and the sales book, UC-SAL-005): each page is its own
 * request, so its own snapshot. A document recorded or voided between two requests shifts the offset pages, so a row repeats or is
 * skipped while the rows still number the month's count (the last page's). Each page also carries the whole month's summary from its
 * own snapshot, so the pages disagree exactly when the month changed under them (the security review of slice 11a-1, L2).
 */

/** One page as the check sees it: its rows' ids and the month's summary its request answered. */
export interface PrintPage<S> {
  readonly ids: readonly string[];
  readonly summary: S;
}

/** Two summaries with the same figures (flat objects of numbers, as the books answer them). */
function sameSummary(one: object, other: object): boolean {
  const a = one as Record<string, unknown>;
  const b = other as Record<string, unknown>;
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length && keys.every((key) => a[key] === b[key]);
}

/**
 * Whether [pages] make one consistent month: every page answered the same summary, no row id repeats, and the rows number the
 * month's documents ([count] of the summary).
 */
export function pagesAgree<S extends object>(pages: readonly PrintPage<S>[], count: (summary: S) => number): boolean {
  if (pages.length === 0) return false;
  const first = pages[0].summary;
  if (!pages.every((page) => sameSummary(page.summary, first))) return false;
  const ids = pages.flatMap((page) => page.ids);
  return new Set(ids).size === ids.length && ids.length === count(first);
}

/** What reading the whole month gave: its pages, or why there are none to print. */
export type WholeMonth<R> =
  { readonly kind: 'pages'; readonly pages: readonly R[] } | { readonly kind: 'tooLarge' } | { readonly kind: 'changed' };

/**
 * Every page of the month from page 1 ([fetch]), at most [maxRows] rows; read again once from page 1 when the pages do not agree
 * ([agree]), and `changed` when they still do not, so the book is never printed stitched from two states of the month.
 */
export async function readWholeMonth<R extends { readonly items: readonly unknown[]; readonly page: { readonly hasNext: boolean } }>(
  fetch: (page: number) => Promise<R>,
  agree: (pages: readonly R[]) => boolean,
  maxRows: number
): Promise<WholeMonth<R>> {
  for (let attempt = 0; attempt < 2; attempt++) {
    const pages: R[] = [];
    let rows = 0;
    for (let page = 1; ; page++) {
      const answer = await fetch(page);
      pages.push(answer);
      rows += answer.items.length;
      if (rows > maxRows) return { kind: 'tooLarge' };
      if (!answer.page.hasNext) break;
    }
    if (agree(pages)) return { kind: 'pages', pages };
  }
  return { kind: 'changed' };
}
