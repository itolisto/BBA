import { figureOrDash, partBp, shareText, totalShareText, variationText } from './share';

describe('shareText (UC-REP-002, UC-REP-003 margins)', () => {
  it('shows basis points as a percent with one decimal, half away from zero', () => {
    expect(shareText(6667)).toBe('66.7 %');
    expect(shareText(3333)).toBe('33.3 %');
    expect(shareText(8000)).toBe('80.0 %');
    expect(shareText(5)).toBe('0.1 %');
    expect(shareText(4)).toBe('0.0 %');
    expect(shareText(0)).toBe('0.0 %');
    expect(shareText(10_000)).toBe('100.0 %');
  });

  it('keeps the sign as text and groups large shares', () => {
    expect(shareText(-1250)).toBe('-12.5 %');
    expect(shareText(-5)).toBe('-0.1 %');
    expect(shareText(123_456)).toBe('1,234.6 %');
  });

  it('shows a dash when the total income is 0', () => {
    expect(shareText(null)).toBe('—');
    expect(shareText(undefined)).toBe('—');
    expect(totalShareText(0)).toBe('—');
    expect(totalShareText(150)).toBe('100.0 %');
  });
});

describe('the comparative figures (BR-FIN-010)', () => {
  it('shows a variation with two decimals of a percent, "—" without one', () => {
    expect(variationText(40000)).toBe('400.00 %');
    expect(variationText(-3333)).toBe('-33.33 %');
    expect(variationText(1)).toBe('0.01 %');
    expect(variationText(123456)).toBe('1,234.56 %');
    expect(variationText(null)).toBe('—');
    expect(variationText(undefined)).toBe('—');
  });

  it('shows an amount, "—" without data', () => {
    expect(figureOrDash(12345)).toBe('123.45');
    expect(figureOrDash(0)).toBe('0.00');
    expect(figureOrDash(null)).toBe('—');
  });
});

describe('partBp', () => {
  it('shares a part of a total in basis points, half away from zero', () => {
    expect(partBp(1, 3)).toBe(3333);
    expect(partBp(2, 3)).toBe(6667);
    expect(partBp(500, 500)).toBe(10000);
    expect(partBp(-200, 1000)).toBe(-2000);
  });

  it('has no share of a total of 0 or below', () => {
    expect(partBp(5, 0)).toBeNull();
    expect(partBp(5, -10)).toBeNull();
  });
});
