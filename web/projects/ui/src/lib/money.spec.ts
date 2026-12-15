import { parseMoney } from './money';

describe('parseMoney (integer cents, no float step)', () => {
  it('reads whole amounts, decimals and grouped thousands', () => {
    expect(parseMoney('125')).toBe(12500);
    expect(parseMoney('125.5')).toBe(12550);
    expect(parseMoney('125.50')).toBe(12550);
    expect(parseMoney('1,234.56')).toBe(123456);
    expect(parseMoney('.5')).toBe(50);
    expect(parseMoney('0')).toBe(0);
    expect(parseMoney('Q 12.00')).toBe(1200);
  });

  it('keeps 0.29 and 1.15 exact, where a float would not', () => {
    expect(parseMoney('0.29')).toBe(29);
    expect(parseMoney('1.15')).toBe(115);
    expect(parseMoney('19.99')).toBe(1999);
  });

  it('refuses what is not an amount', () => {
    for (const text of ['-5', '1.234', '12,34', '1,23,456', 'abc', '1.2.3', '.', ',', '12 345']) {
      expect(parseMoney(text), text).toBeNull();
    }
  });

  it('reads one leading minus only when the field allows a negative amount', () => {
    expect(parseMoney('-5', true)).toBe(-500);
    expect(parseMoney('-1,234.50', true)).toBe(-123450);
    expect(parseMoney('- 5', true)).toBe(-500);
    expect(parseMoney('-0', true)).toBe(0);
    expect(parseMoney('-', true)).toBeNull();
    expect(parseMoney('--5', true)).toBeNull();
    expect(parseMoney('5', true)).toBe(500);
    expect(parseMoney('-5')).toBeNull();
  });

  it('treats an empty text as nothing typed', () => {
    expect(parseMoney('')).toBeUndefined();
    expect(parseMoney('   ')).toBeUndefined();
  });

  it('refuses an amount beyond exact integers', () => {
    expect(parseMoney('99999999999999999999')).toBeNull();
  });
});
