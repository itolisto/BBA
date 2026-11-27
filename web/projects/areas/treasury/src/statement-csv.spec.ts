import {
  type StatementFormat,
  applyFormat,
  cleanText,
  columnsOf,
  decimalToCents,
  MAX_REQUEST_BYTES,
  requestBytes,
  decodeBytes,
  detectDelimiter,
  formatComplete,
  formatRequest,
  guessFormat,
  importable,
  lineRequest,
  parseCsv,
  parseDateText,
  totalsOf
} from './statement-csv';

const unnamed = (n: number) => `Columna ${n}`;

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

describe('parseDateText', () => {
  it('reads each date format into ISO', () => {
    expect(parseDateText('03/11/2026', 'DD/MM/YYYY')).toBe('2026-11-03');
    expect(parseDateText('3/1/2026', 'D/M/YYYY')).toBe('2026-01-03');
    expect(parseDateText('2026-11-30', 'YYYY-MM-DD')).toBe('2026-11-30');
    expect(parseDateText('30-11-2026', 'DD-MM-YYYY')).toBe('2026-11-30');
    expect(parseDateText('11/30/2026', 'MM/DD/YYYY')).toBe('2026-11-30');
    expect(parseDateText('03/11/2026 14:22', 'DD/MM/YYYY')).toBe('2026-11-03');
  });

  it('refuses dates that do not exist or do not fit the format', () => {
    expect(parseDateText('31/11/2026', 'DD/MM/YYYY')).toBeNull();
    expect(parseDateText('29/02/2026', 'DD/MM/YYYY')).toBeNull();
    expect(parseDateText('2026-11-03', 'DD/MM/YYYY')).toBeNull();
    expect(parseDateText('13/13/2026', 'MM/DD/YYYY')).toBeNull();
    expect(parseDateText('', 'DD/MM/YYYY')).toBeNull();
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

  it('cleans control characters but the tab', () => {
    expect(cleanText(' CHEQUE\u0007  PAGADO\t1 ')).toBe('CHEQUE PAGADO\t1');
  });
});

const DEBIT_CREDIT: StatementFormat = {
  dateColumn: 1,
  descriptionColumn: 2,
  referenceColumn: 3,
  debitColumn: 4,
  creditColumn: 5,
  balanceColumn: 6,
  dateFormat: 'DD/MM/YYYY',
  decimalSeparator: '.',
  skipRows: 1,
  headerRow: true
};

const ROWS = [
  ['BANCO INDUSTRIAL - ESTADO DE CUENTA'],
  ['Fecha', 'Descripción', 'Referencia', 'Débito', 'Crédito', 'Saldo'],
  ['03/11/2026', 'DEPOSITO EFECTIVO', '778812', '', '5,000.00', '25,000.00'],
  ['05/11/2026', 'CHEQUE PAGADO', '000123', '8,496.00', '', '16,504.00'],
  ['31/10/2026', 'COMISION', '', '45.00', '', '16,459.00'],
  ['xx', 'TOTAL', '', '', '', ''],
  ['06/11/2026', 'SIN MONTO', '', '', '', '16,459.00']
];

describe('applyFormat (UC-TRE-009 step 1: the preview)', () => {
  it('maps debit and credit columns into signed cents, with the balance and the header names', () => {
    const preview = applyFormat(ROWS, DEBIT_CREDIT, 2026, 11, unnamed);
    expect(preview.columns).toEqual(['Fecha', 'Descripción', 'Referencia', 'Débito', 'Crédito', 'Saldo']);
    expect(preview.lines[0]).toEqual({
      row: 3,
      date: '2026-11-03',
      description: 'DEPOSITO EFECTIVO',
      reference: '778812',
      amount: 500000,
      balance: 2500000,
      issues: []
    });
    expect(preview.lines[1].amount).toBe(-849600);
    expect(preview.lines[2].issues).toEqual(['OUTSIDE_MONTH']);
    expect(preview.lines[3].issues).toContain('DATE');
    expect(preview.lines[4].issues).toEqual(['ZERO']);
    expect(importable(preview.lines).map((line) => line.row)).toEqual([3, 4]);
    expect(totalsOf(importable(preview.lines))).toEqual({ count: 2, total: -349600 });
  });

  it('reads one signed column, negated when the bank writes debits positive', () => {
    const format: StatementFormat = {
      dateColumn: 1,
      amountColumn: 2,
      dateFormat: 'YYYY-MM-DD',
      decimalSeparator: ',',
      debitPositive: true
    };
    const preview = applyFormat(
      [
        ['2026-11-02', '1.250,00'],
        ['2026-11-03', '-300,5']
      ],
      format,
      2026,
      11,
      unnamed
    );
    expect(preview.lines.map((line) => line.amount)).toEqual([-125000, 30050]);
    expect(preview.columns).toEqual(['Columna 1', 'Columna 2']);
  });

  it('marks what the API refuses: amounts that are not one, texts over their limit', () => {
    const format: StatementFormat = {
      dateColumn: 1,
      descriptionColumn: 2,
      referenceColumn: 3,
      amountColumn: 4,
      dateFormat: 'DD/MM/YYYY',
      decimalSeparator: '.'
    };
    const preview = applyFormat([['01/11/2026', 'x'.repeat(201), 'r'.repeat(41), 'diez']], format, 2026, 11, unnamed);
    expect(preview.lines[0].issues).toEqual(['AMOUNT', 'DESCRIPTION_LONG', 'REFERENCE_LONG']);
  });
});

describe('the request', () => {
  it('sends a line without its empty texts and balance', () => {
    expect(lineRequest({ date: '2026-11-05', description: '', reference: '000123', amount: -849600, balance: null })).toEqual({
      date: '2026-11-05',
      reference: '000123',
      amount: -849600
    });
  });

  it('sends only the mapping members that are set, never debit and credit beside a signed amount', () => {
    expect(formatRequest(DEBIT_CREDIT)).toEqual({ ...DEBIT_CREDIT });
    expect(
      formatRequest({ dateColumn: 1, amountColumn: 3, debitColumn: 4, creditColumn: 5, dateFormat: 'DD/MM/YYYY', decimalSeparator: '.' })
    ).toEqual({
      dateColumn: 1,
      amountColumn: 3,
      debitPositive: false,
      dateFormat: 'DD/MM/YYYY',
      decimalSeparator: '.',
      skipRows: 0,
      headerRow: false
    });
  });

  it('knows a complete mapping', () => {
    expect(formatComplete({ dateColumn: 1, dateFormat: 'DD/MM/YYYY', decimalSeparator: '.', amountColumn: 2 })).toBe(true);
    expect(formatComplete({ dateColumn: 1, dateFormat: 'DD/MM/YYYY', decimalSeparator: '.', debitColumn: 2 })).toBe(false);
  });
});

describe('guessFormat and columnsOf', () => {
  it('proposes the columns from the header names', () => {
    expect(guessFormat(['Fecha', 'Descripción', 'No. Documento', 'Débito', 'Crédito', 'Saldo'])).toEqual({
      dateColumn: 1,
      descriptionColumn: 2,
      referenceColumn: 3,
      debitColumn: 4,
      creditColumn: 5,
      balanceColumn: 6
    });
    expect(guessFormat(['Fecha', 'Concepto', 'Monto'])).toEqual({ dateColumn: 1, descriptionColumn: 2, amountColumn: 3 });
  });

  it('names the columns of a file without a header', () => {
    expect(
      columnsOf(
        [
          ['a', 'b'],
          ['c', 'd', 'e']
        ],
        0,
        false,
        unnamed
      )
    ).toEqual(['Columna 1', 'Columna 2', 'Columna 3']);
  });
});

describe('requestBytes (UC-TRE-009, security review INFO-6: the request under the 1 MB body limit)', () => {
  const line = (description: string) => ({
    date: '2026-11-30',
    description,
    reference: 'R'.repeat(40),
    amount: -1_000_000_000_000,
    balance: -1_000_000_000_000
  });

  it('fits 3 000 lines of a typical export and refuses 3 000 at the maximums with accented text', () => {
    expect(requestBytes(Array.from({ length: 3000 }, () => line('TRANSFERENCIA RECIBIDA 0001234')))).toBeLessThan(MAX_REQUEST_BYTES);
    expect(requestBytes(Array.from({ length: 3000 }, () => line('á'.repeat(200))))).toBeGreaterThan(MAX_REQUEST_BYTES);
    expect(requestBytes(Array.from({ length: 1700 }, () => line('á'.repeat(200))))).toBeLessThan(MAX_REQUEST_BYTES);
  });

  it('counts UTF-8 bytes, not characters', () => {
    expect(requestBytes([{ d: 'á' }])).toBe(JSON.stringify([{ d: 'a' }]).length + 1);
  });
});
