/** One page of a list endpoint, in the API's shape (`API_CONVENTIONS.md`, section 5). */
export interface ListPage<T> {
  readonly items: readonly T[];
  readonly page: { readonly hasNext: boolean };
}

/**
 * Every item of an offset-paged list: [fetch] is called for page 1, 2, … until a page says it has no next one, so no row past the
 * first page is silently missing (the approval trays).
 */
export async function allPages<T>(fetch: (page: number) => Promise<ListPage<T>>): Promise<T[]> {
  const items: T[] = [];
  for (let page = 1; ; page++) {
    const answer = await fetch(page);
    items.push(...answer.items);
    if (!answer.page.hasNext) return items;
  }
}
