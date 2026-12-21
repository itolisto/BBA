import { copyFallbackName, copyPath, statementDate } from './statement-rules';

describe('the statement date (UC-ASO-083)', () => {
  it('takes a real date from 2000-01-01 to today and nothing else', () => {
    const today = '2026-12-20';
    expect(statementDate('2026-12-20', today)).toBe('2026-12-20');
    expect(statementDate('2000-01-01', today)).toBe('2000-01-01');
    expect(statementDate('1999-12-31', today)).toBeNull();
    expect(statementDate('2026-12-21', today)).toBeNull();
    expect(statementDate('2026-02-30', today)).toBeNull();
    expect(statementDate('hoy', today)).toBeNull();
    expect(statementDate(undefined, today)).toBeNull();
  });
});

describe('the statement helpers', () => {
  it('names the copy and its path', () => {
    expect(copyFallbackName('ASO-2026-000001', '2026-12-20')).toBe('estado-de-cuenta-ASO-2026-000001-2026-12-20.html');
    expect(copyPath('abc')).toBe('/api/v1/association/members/abc/statement/copy');
  });
});
