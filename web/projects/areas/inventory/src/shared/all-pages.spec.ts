import { MAX_PAGE_SIZE, allPages } from './all-pages';

interface Answer {
  items: number[];
  page: { hasNext: boolean; size: number; total: number };
  totalValue: number;
}

/** A list of [count] rows served in pages of [size], as the offset lists answer. */
function server(count: number, size: number) {
  const asked: number[][] = [];
  const fetch = (page: number, wanted: number): Promise<Answer> => {
    asked.push([page, wanted]);
    const start = (page - 1) * size;
    const items = Array.from({ length: Math.max(0, Math.min(size, count - start)) }, (_, i) => start + i);
    return Promise.resolve({ items, page: { hasNext: start + size < count, size, total: count }, totalValue: 99 });
  };
  return { fetch, asked };
}

describe('allPages', () => {
  it('concatenates every page in order and ends with no next page', async () => {
    const { fetch, asked } = server(5, 2);
    const answer = await allPages(fetch);
    expect(answer?.items).toEqual([0, 1, 2, 3, 4]);
    expect(answer?.page.hasNext).toBe(false);
    expect(answer?.totalValue).toBe(99);
    expect(asked).toEqual([
      [1, MAX_PAGE_SIZE],
      [2, MAX_PAGE_SIZE],
      [3, MAX_PAGE_SIZE]
    ]);
  });

  it('asks once when everything fits in the first page', async () => {
    const { fetch, asked } = server(3, 200);
    expect((await allPages(fetch))?.items).toHaveLength(3);
    expect(asked).toHaveLength(1);
  });

  it('gives up past the cap', async () => {
    const { fetch } = server(10, 2);
    expect(await allPages(fetch, 4)).toBeNull();
  });
});
