import { levelOf, plural, levelTone, marginText, moneyText, ratioText } from './figures';

describe('ratioText (UC-REP-003 ratios)', () => {
  it('shows basis points as a ratio with two decimals, half away from zero', () => {
    expect(ratioText(12_000)).toBe('1.20');
    expect(ratioText(11_999)).toBe('1.20');
    expect(ratioText(11_949)).toBe('1.19');
    expect(ratioText(11_950)).toBe('1.20');
    expect(ratioText(8_500)).toBe('0.85');
    expect(ratioText(0)).toBe('0.00');
    expect(ratioText(49)).toBe('0.00');
    expect(ratioText(50)).toBe('0.01');
    expect(ratioText(10_000)).toBe('1.00');
  });

  it('keeps the sign as text and groups large ratios', () => {
    expect(ratioText(-12_550)).toBe('-1.26');
    expect(ratioText(123_456_700)).toBe('12,345.67');
  });

  it('shows a dash with no value', () => {
    expect(ratioText(null)).toBe('—');
    expect(ratioText(undefined)).toBe('—');
  });
});

describe('marginText (UC-REP-003 margins)', () => {
  it('shows basis points as a percent with one decimal', () => {
    expect(marginText(2_000)).toBe('20.0 %');
    expect(marginText(6_667)).toBe('66.7 %');
    expect(marginText(-450)).toBe('-4.5 %');
    expect(marginText(null)).toBe('—');
  });
});

describe('levels (BR-REP-007, components.md "Key figure")', () => {
  it('maps each level to its tone', () => {
    expect(levelTone('GOOD')).toBe('success');
    expect(levelTone('WARNING')).toBe('warning');
    expect(levelTone('BAD')).toBe('danger');
    expect(levelTone(null)).toBeNull();
    expect(levelTone(undefined)).toBeNull();
  });

  it('gives no level to a figure with no value', () => {
    expect(levelOf({ value: 12_000, level: 'GOOD' })).toBe('GOOD');
    expect(levelOf({ value: null, level: null })).toBeNull();
    expect(levelOf({ value: null, level: 'BAD' })).toBeNull();
    expect(levelOf(null)).toBeNull();
  });
});

describe('moneyText', () => {
  it('shows cents as quetzales', () => {
    expect(moneyText(123_456)).toBe('Q 1,234.56');
    expect(moneyText(-5)).toBe('Q -0.05');
    expect(moneyText(0)).toBe('Q 0.00');
  });
});

describe('plural', () => {
  it('picks the singular for one only', () => {
    expect(plural(1)).toBe('one');
    expect(plural(0)).toBe('other');
    expect(plural(3)).toBe('other');
  });
});
