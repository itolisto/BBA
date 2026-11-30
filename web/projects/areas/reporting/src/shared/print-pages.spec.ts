import { pagesAgree, readWholeMonth } from './print-pages';

interface Summary {
  documentCount: number;
  total: number;
}

const page = (ids: string[], documentCount: number, total = documentCount * 100) => ({ ids, summary: { documentCount, total } });
const count = (summary: Summary) => summary.documentCount;

describe('pagesAgree (the security review of slice 11a-1, L2)', () => {
  it('takes pages of one month: the same summary, no repeated id, the rows its count', () => {
    expect(pagesAgree([page(['a', 'b'], 3), page(['c'], 3)], count)).toBe(true);
    expect(pagesAgree([page([], 0)], count)).toBe(true);
  });

  it('refuses a row repeated by an invoice recorded early in the month between two pages, though the rows number its count', () => {
    // Page 1 read with a, b (count 3); then x is recorded before b; page 2 (offset 2) gives b again: 4 rows, count 4.
    expect(pagesAgree([page(['a', 'b'], 3), page(['b', 'c'], 4)], count)).toBe(false);
  });

  it('refuses a row skipped by a void between two pages, though the rows number its count', () => {
    // Page 1 read with a, b (count 4); then a is voided; page 2 (offset 2) gives d only: c is skipped; 3 rows, count 3.
    expect(pagesAgree([page(['a', 'b'], 4), page(['d'], 3)], count)).toBe(false);
  });

  it('refuses pages whose summaries differ in any figure, or rows that do not number the count', () => {
    expect(pagesAgree([page(['a'], 2, 100), page(['b'], 2, 150)], count)).toBe(false);
    expect(pagesAgree([page(['a', 'b'], 3), page([], 3)], count)).toBe(false);
    expect(pagesAgree([], count)).toBe(false);
  });
});

describe('readWholeMonth', () => {
  const answer = (items: string[], hasNext: boolean, documentCount: number) => ({
    items: items.map((id) => ({ id })),
    page: { hasNext },
    summary: { documentCount, total: documentCount }
  });
  type Answer = ReturnType<typeof answer>;
  const agree = (pages: readonly Answer[]) =>
    pagesAgree(
      pages.map((p) => ({ ids: p.items.map((item) => item.id), summary: p.summary })),
      (s) => s.documentCount
    );

  it('reads every page once when they agree', async () => {
    const reads: number[] = [];
    const pages = [answer(['a', 'b'], true, 3), answer(['c'], false, 3)];
    const result = await readWholeMonth(async (n) => (reads.push(n), pages[n - 1]), agree, 10);
    expect(result).toEqual({ kind: 'pages', pages });
    expect(reads).toEqual([1, 2]);
  });

  it('reads again from page 1 once when the month changed under it', async () => {
    const reads: number[] = [];
    const first = [answer(['a', 'b'], true, 3), answer(['b', 'c'], false, 4)];
    const second = [answer(['a', 'x'], true, 4), answer(['b', 'c'], false, 4)];
    const result = await readWholeMonth(async (n) => (reads.push(n), (reads.length <= 2 ? first : second)[n - 1]), agree, 10);
    expect(result).toEqual({ kind: 'pages', pages: second });
    expect(reads).toEqual([1, 2, 1, 2]);
  });

  it('gives up when it still changed on the second reading', async () => {
    let reads = 0;
    const changing = [answer(['a', 'b'], true, 3), answer(['b', 'c'], false, 4)];
    const result = await readWholeMonth(async (n) => (reads++, changing[n - 1]), agree, 10);
    expect(result).toEqual({ kind: 'changed' });
    expect(reads).toBe(4);
  });

  it('stops at the row limit', async () => {
    const result = await readWholeMonth(async () => answer(['a', 'b', 'c'], true, 9), agree, 4);
    expect(result).toEqual({ kind: 'tooLarge' });
  });
});
