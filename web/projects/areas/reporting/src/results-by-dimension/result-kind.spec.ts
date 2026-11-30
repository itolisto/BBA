import { DEFAULT_KIND, RESULT_KINDS, resultKind } from './result-kind';

describe('resultKind (UC-REP-002)', () => {
  it('reads a kind the API takes', () => {
    for (const kind of RESULT_KINDS) expect(resultKind(kind)).toBe(kind);
  });

  it('falls back to regions for what the API would refuse (E1)', () => {
    expect(DEFAULT_KIND).toBe('regions');
    expect(resultKind(undefined)).toBe('regions');
    expect(resultKind('')).toBe('regions');
    expect(resultKind('agencies')).toBe('regions');
    expect(resultKind('Regions')).toBe('regions');
  });
});
