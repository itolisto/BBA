/** A screen stops loading for print past this many rows: beyond it the print dialog would freeze the tab. */
export const PRINT_MAX_ROWS = 5000;

/** The largest page the offset lists answer (`PAGE_SIZE_INVALID` above it). */
export const MAX_PAGE_SIZE = 200;

/**
 * Every page of an offset list, concatenated, for print: the first answer with the items of all pages, or null when there are
 * more than [max] rows (the caller says so instead of freezing the tab).
 */
export async function allPages<T, A extends { items: T[]; page: { hasNext: boolean } }>(
  fetch: (page: number, size: number) => Promise<A>,
  max = PRINT_MAX_ROWS
): Promise<A | null> {
  const first = await fetch(1, MAX_PAGE_SIZE);
  const items = [...first.items];
  let answer = first;
  for (let page = 2; answer.page.hasNext; page++) {
    if (items.length >= max) return null;
    answer = await fetch(page, MAX_PAGE_SIZE);
    items.push(...answer.items);
  }
  return { ...first, items, page: { ...answer.page, hasNext: false } };
}
