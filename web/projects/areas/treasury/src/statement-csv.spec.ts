import {
  type StatementFormat,
  applyFormat,
  cleanText,
  columnsOf,
  MAX_REQUEST_BYTES,
  formatComplete,
  formatRequest,
  guessFormat,
  importable,
  lineRequest,
  parseDateText,
  totalsOf
} from './statement-csv';
import { requestBytes } from '@bba/ui';

const unnamed = (n: number) => `Columna ${n}`;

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

describe('cleanText', () => {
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
});
