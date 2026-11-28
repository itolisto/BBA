import { decimalToCents, decodeBytes, detectDelimiter, parseCsv, requestBytes, sha256Hex } from './csv';

describe('decimalToCents (UC-TRE-009: integer cents from the text, never a float)', () => {
  it('reads amounts with a point as the decimal separator', () => {
    expect(decimalToCents('1,234.56', '.')).toBe(123456);
    expect(decimalToCents('0.1', '.')).toBe(10);
    expect(decimalToCents('.05', '.')).toBe(5);
    expect(decimalToCents('8496', '.')).toBe(849600);
    expect(decimalToCents('Q 1,000.00', '.')).toBe(100000);
    expect(decimalToCents('GTQ 12.50', '.')).toBe(1250);
  });

  it('reads amounts with a comma as the decimal separator', () => {
    expect(decimalToCents('1.234,56', ',')).toBe(123456);
    expect(decimalToCents('1 234,5', ',')).toBe(123450);
    expect(decimalToCents('0,07', ',')).toBe(7);
  });

  it('reads the signs banks write', () => {
    expect(decimalToCents('-45.00', '.')).toBe(-4500);
    expect(decimalToCents('45.00-', '.')).toBe(-4500);
    expect(decimalToCents('(45.00)', '.')).toBe(-4500);
    expect(decimalToCents('+45.00', '.')).toBe(4500);
    expect(decimalToCents('-Q45.00', '.')).toBe(-4500);
  });

  it('takes the thousands separator only between groups of three digits (security review LOW-3)', () => {
    expect(decimalToCents('1,500.00', '.')).toBe(150000);
    expect(decimalToCents('12,345,678.90', '.')).toBe(1234567890);
    expect(decimalToCents('1.500,00', ',')).toBe(150000);
    // A European Q1.50 read with "." for the cents is not 15 000 cents: it is not an amount.
    expect(decimalToCents('1,50', '.')).toBeUndefined();
    expect(decimalToCents('1,5000.00', '.')).toBeUndefined();
    expect(decimalToCents('1234,567.00', '.')).toBeUndefined();
    expect(decimalToCents(',500.00', '.')).toBeUndefined();
    expect(decimalToCents('1.50', ',')).toBeUndefined();
  });

  it('keeps exact cents where floating point would not (0.1 + 0.2, 1.005, 19.99)', () => {
    expect(decimalToCents('0.30', '.')).toBe(30);
    expect(decimalToCents('1.005', '.')).toBeUndefined();
    expect(decimalToCents('19.99', '.')).toBe(1999);
    expect(decimalToCents('4,503,599,627,370.49', '.')).toBe(450359962737049);
    expect(decimalToCents('12.500', '.')).toBe(1250);
  });

  it('answers null for an empty cell and undefined for text that is not an amount', () => {
    expect(decimalToCents('  ', '.')).toBeNull();
    expect(decimalToCents('abc', '.')).toBeUndefined();
    expect(decimalToCents('1.2.3', '.')).toBeUndefined();
    expect(decimalToCents('1,23', '.')).toBeUndefined();
    expect(decimalToCents('99999999999999999999', '.')).toBeUndefined();
  });
});

describe('parseCsv and detectDelimiter', () => {
  it('reads quoted cells, doubled quotes and line breaks of every kind', () => {
    const text =
      'Fecha,Descripción,Monto\r\n03/11/2026,"DEPOSITO, AGENCIA ""Z10""",500.00\n04/11/2026,"Línea\ncon salto",-1.00\r05/11/2026,X,2\n\n';
    expect(parseCsv(text, ',')).toEqual([
      ['Fecha', 'Descripción', 'Monto'],
      ['03/11/2026', 'DEPOSITO, AGENCIA "Z10"', '500.00'],
      ['04/11/2026', 'Línea\ncon salto', '-1.00'],
      ['05/11/2026', 'X', '2']
    ]);
  });

  it('finds the separator', () => {
    expect(detectDelimiter('Fecha;Descripción;Monto\n03/11/2026;"A, B";1.234,56')).toBe(';');
    expect(detectDelimiter('Fecha\tMonto\n03/11/2026\t1.00')).toBe('\t');
    expect(detectDelimiter('Fecha,Monto\n03/11/2026,1.00')).toBe(',');
  });

  it('decodes UTF-8 and falls back to Windows-1252', () => {
    expect(decodeBytes(new Uint8Array([0xef, 0xbb, 0xbf, 0x41, 0xc3, 0xb3]))).toBe('Aó');
    expect(decodeBytes(new Uint8Array([0x41, 0xf3]))).toBe('Aó');
  });
});

describe('requestBytes and sha256Hex', () => {
  it('counts UTF-8 bytes, not characters', () => {
    expect(requestBytes([{ d: 'á' }])).toBe(JSON.stringify([{ d: 'a' }]).length + 1);
  });

  it('hashes the bytes as lower-case hexadecimal', async () => {
    expect(await sha256Hex(new TextEncoder().encode('abc'))).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad');
  });
});
