import { DEFAULT_RATE_SORT, dateOf, formatRate, rateListQuery, rateOf, sourceOf } from './fx-rules';

describe('fx rules', () => {
  it('reads a typed rate with a point or a comma, at most 6 places, above 0 and below 1000', () => {
    expect(rateOf('7.62635')).toBe('7.62635');
    expect(rateOf(' 7,62635 ')).toBe('7.62635');
    expect(rateOf('7.800000')).toBe('7.8');
    expect(rateOf('7')).toBe('7');
    expect(rateOf('007.5')).toBe('7.5');
    expect(rateOf('0.000001')).toBe('0.000001');
    expect(rateOf('999.999999')).toBe('999.999999');
    for (const refused of ['', '0', '0.000000', '1000', '7.1234567', '-7.5', '+7.5', '7.5.1', '1,234.5', 'abc', '7.', '.5']) {
      expect(rateOf(refused), refused).toBeNull();
    }
  });

  it('shows a stored rate with five places, the sixth only when it counts', () => {
    expect(formatRate('7.626350')).toBe('7.62635');
    expect(formatRate('7.800000')).toBe('7.80000');
    expect(formatRate('7.626351')).toBe('7.626351');
    expect(formatRate('7')).toBe('7.00000');
  });

  it('reads only real dates and known sources', () => {
    expect(dateOf('2026-12-11')).toBe('2026-12-11');
    expect(dateOf('2026-02-30')).toBeNull();
    expect(dateOf('11/12/2026')).toBeNull();
    expect(dateOf(undefined)).toBeNull();
    expect(sourceOf('MANUAL')).toBe('MANUAL');
    expect(sourceOf('WEB')).toBeNull();
  });

  it('builds the list query from the URL', () => {
    expect(rateListQuery({})).toEqual({ sort: DEFAULT_RATE_SORT, page: 1, size: 50 });
    expect(rateListQuery({ desde: '2026-12-01', hasta: '2026-12-10', fuente: 'BANGUAT', orden: 'rateDate', pagina: '2' })).toEqual({
      from: '2026-12-01',
      to: '2026-12-10',
      source: 'BANGUAT',
      sort: 'rateDate',
      page: 2,
      size: 50
    });
    expect(rateListQuery({ desde: '2026-12-10', hasta: '2026-12-01' })).toEqual({
      from: '2026-12-10',
      sort: DEFAULT_RATE_SORT,
      page: 1,
      size: 50
    });
    expect(rateListQuery({ desde: 'x', fuente: 'WEB', orden: 'rate', pagina: '0' })).toEqual({
      sort: DEFAULT_RATE_SORT,
      page: 1,
      size: 50
    });
  });
});
