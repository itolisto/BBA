import { type ComboOption, enterChoiceOf } from './combobox';

const products: ComboOption[] = [
  { value: 'a', code: 'P-1001', label: 'Agua pura 600 ml' },
  { value: 'b', code: 'P-100', label: 'Agua pura 1 litro' },
  { value: 'c', code: 'P-200', label: 'Galletas' }
];

describe('enterChoiceOf (the counter, P1 of the 7d parity check)', () => {
  it('chooses the exact code before any containing match, ignoring case and spaces', () => {
    expect(enterChoiceOf(products, 'P-100')).toEqual({ kind: 'pick', value: 'b' });
    expect(enterChoiceOf(products, '  p-1001 ')).toEqual({ kind: 'pick', value: 'a' });
  });

  it('chooses the only match when no code equals the text', () => {
    expect(enterChoiceOf(products, 'gallet')).toEqual({ kind: 'pick', value: 'c' });
  });

  it('refuses a text several options match and no code equals', () => {
    expect(enterChoiceOf(products, 'agua')).toEqual({ kind: 'ambiguous' });
  });

  it('chooses nothing for an empty text or one nothing matches', () => {
    expect(enterChoiceOf(products, '  ')).toEqual({ kind: 'none' });
    expect(enterChoiceOf(products, 'zzz')).toEqual({ kind: 'none' });
  });
});
