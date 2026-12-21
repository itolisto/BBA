import { describe, expect, it } from 'vitest';
import { of } from 'rxjs';
import type { CoaApi } from '@bba/api/coa';
import { canLookUpAccounts, canLookUpDimensions, lookUpAccountsById, lookUpAccountsByRole, lookUpConsumptionAccounts } from './lookups';

type Query = { systemRole?: string[]; id?: string[]; purpose?: string; page: number; size: number };

/** A CoaApi whose lookup answers the given pages, recording each question. */
function fakeApi(pagesOf: (query: Query) => { items: unknown[]; hasNext: boolean }) {
  const asked: Query[] = [];
  const api = {
    lookupAccounts: (params: { query: Query }) => {
      asked.push(params.query);
      const answer = pagesOf(params.query);
      return of({ items: answer.items, page: { size: params.query.size, hasNext: answer.hasNext } });
    }
  } as unknown as CoaApi;
  return { api, asked };
}

describe('account lookup helpers', () => {
  it('opens for the lookup code or the read code', () => {
    expect(canLookUpAccounts((code) => code === 'account.lookup')).toBe(true);
    expect(canLookUpAccounts((code) => code === 'account.read')).toBe(true);
    expect(canLookUpAccounts((code) => code === 'dimension.read')).toBe(false);
    expect(canLookUpDimensions((code) => code === 'dimension.lookup')).toBe(true);
    expect(canLookUpDimensions((code) => code === 'dimension.read')).toBe(true);
    expect(canLookUpDimensions(() => false)).toBe(false);
  });

  it('asks the roles in one request, distinct, and nothing for none', async () => {
    const { api, asked } = fakeApi(() => ({ items: [{ id: 'a' }], hasNext: false }));
    expect(await lookUpAccountsByRole(api, [])).toEqual([]);
    expect(asked).toHaveLength(0);
    await lookUpAccountsByRole(api, ['CASH', 'SALES', 'CASH']);
    expect(asked).toHaveLength(1);
    expect(asked[0].systemRole).toEqual(['CASH', 'SALES']);
    expect(asked[0].id).toBeUndefined();
  });

  it('splits ids at 100 per request and sends them apart from roles', async () => {
    const { api, asked } = fakeApi((query) => ({ items: (query.id ?? []).map((id) => ({ id })), hasNext: false }));
    const ids = Array.from({ length: 230 }, (_, index) => `id-${index}`);
    const found = await lookUpAccountsById(api, [...ids, 'id-0']);
    expect(asked.map((query) => query.id?.length)).toEqual([100, 100, 30]);
    expect(asked.every((query) => query.systemRole === undefined)).toBe(true);
    expect(found).toHaveLength(230);
  });

  it('follows hasNext for the consumption purpose', async () => {
    const { api, asked } = fakeApi((query) => ({ items: [{ id: `p${query.page}` }], hasNext: query.page < 3 }));
    const found = await lookUpConsumptionAccounts(api);
    expect(found).toHaveLength(3);
    expect(asked.map((query) => [query.purpose, query.page])).toEqual([
      ['CONSUMPTION', 1],
      ['CONSUMPTION', 2],
      ['CONSUMPTION', 3]
    ]);
  });
});
