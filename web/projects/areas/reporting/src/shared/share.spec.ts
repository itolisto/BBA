import { shareText, totalShareText } from './share';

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
