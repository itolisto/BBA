import { parseQuantity, quantityText } from './quantity';

describe('parseQuantity (integer thousandths, ADR-0005)', () => {
  it('reads units and up to three decimals as thousandths', () => {
    expect(parseQuantity('12')).toBe(12000);
    expect(parseQuantity('12.5')).toBe(12500);
    expect(parseQuantity('0.1')).toBe(100);
    expect(parseQuantity(' 1,250.250 ')).toBe(1250250);
  });

  it('refuses what is not a quantity', () => {
    expect(parseQuantity('')).toBeNull();
    expect(parseQuantity('-1')).toBeNull();
    expect(parseQuantity('1.2345')).toBeNull();
    expect(parseQuantity('abc')).toBeNull();
  });
});

describe('quantityText', () => {
  it('writes thousandths back as editable text', () => {
    expect(quantityText(12000)).toBe('12');
    expect(quantityText(12500)).toBe('12.5');
    expect(quantityText(250)).toBe('0.25');
    expect(parseQuantity(quantityText(1234567))).toBe(1234567);
  });
});
