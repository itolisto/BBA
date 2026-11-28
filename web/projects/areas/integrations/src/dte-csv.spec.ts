import catalogue from '../i18n/es.json';
import {
  DTE_HEADER_ALIASES,
  type Header,
  REQUIRED_FIELDS,
  ROW_ISSUES,
  cleanFileName,
  cleanName,
  dteDateOf,
  dteTypeOf,
  fieldOfHeader,
  findHeader,
  isHeaderProblem,
  normaliseNit,
  readRows,
  rowRequest,
  satStatusOf,
  sendable,
  splitDteFile,
  tooLarge,
  totalsOf
} from './dte-csv';

const TODAY = '2026-11-28';

/** The use case's fixture shape (TC-INT-002-01): aliases, another column order, a title row above the header. */
const FILE = [
  ['SAT - Consulta de DTE recibidos'],
  ['Vigencia', 'Número de documento', 'Serie', 'NIT del emisor', 'Nombre del emisor', 'Tipo', 'Fecha de emisión', 'Total', 'IVA', 'Moneda'],
  ['Vigente', '1001', 'A1', '1234567-k', 'Papelería El Estudiante', 'Factura', '03/11/2026', 'Q1,120.00', '120.00', 'GTQ'],
  ['Anulado', '1002', 'A1', '45871236', 'La Económica', 'FACT', '2026-11-05T10:20:00', '560.00', '60.00', ''],
  ['VIGENTE', '1003', 'B-2', '000045871236', 'La Económica', 'Factura pequeño contribuyente', '05/11/2026', '', '', 'GTQ'],
  ['Vigente', '1004', 'B 2', 'XX', '', 'Recibo por donación', '31/02/2026', '12.505', '13.00', 'USDX']
];

function header(rows: readonly (readonly string[])[]): Header {
  const found = findHeader(rows);
  if (isHeaderProblem(found)) throw new Error(found.kind);
  return found;
}

describe('the header aliases (UseCase-INT.md, "How the file travels")', () => {
  it('matches a whole name without accents, case or surrounding spaces, never a part of it', () => {
    expect(fieldOfHeader('  número DEL dte ')).toBe('number');
    expect(fieldOfHeader('Razon social')).toBe('issuerName');
    expect(fieldOfHeader('NIT')).toBe('issuerNit');
    expect(fieldOfHeader('NIT receptor')).toBeNull();
    expect(fieldOfHeader('Total IVA')).toBeNull();
    expect(fieldOfHeader('Monto IVA')).toBe('vat');
    expect(fieldOfHeader('Monto')).toBe('total');
  });

  it('names every required field and no alias twice', () => {
    const all = Object.values(DTE_HEADER_ALIASES).flat();
    expect(new Set(all.map((alias) => alias.toLowerCase())).size).toBe(all.length);
    for (const field of REQUIRED_FIELDS) expect(DTE_HEADER_ALIASES[field].length).toBeGreaterThan(0);
  });
});

describe('findHeader', () => {
  it('takes the first of the first 30 rows that names a NIT and a total, columns by name', () => {
    const found = header(FILE);
    expect(found.index).toBe(1);
    expect(found.columns.get('issuerNit')).toEqual({ column: 3, name: 'NIT del emisor' });
    expect(found.columns.get('satStatus')?.column).toBe(0);
    expect(found.columns.has('authorization')).toBe(false);
  });

  it('stops on no header, a field named twice and a required field missing, with the names found', () => {
    expect(findHeader([['a', 'b'], ['c']])).toEqual({ kind: 'NOT_FOUND' });
    const late = [...Array.from({ length: 30 }, () => ['x']), FILE[1]];
    expect(findHeader(late)).toEqual({ kind: 'NOT_FOUND' });
    expect(findHeader([['NIT', 'NIT emisor', 'Total']])).toMatchObject({
      kind: 'DUPLICATE',
      field: 'issuerNit',
      names: ['NIT', 'NIT emisor']
    });
    expect(findHeader([['NIT', 'Total', 'Serie']])).toEqual({
      kind: 'MISSING',
      fields: ['issuerName', 'dteType', 'number', 'issueDate', 'satStatus'],
      found: ['NIT', 'Total', 'Serie']
    });
  });
});

describe('splitDteFile', () => {
  it('takes the separator that finds the header, a title row above it', () => {
    const text = 'Consulta de DTE recibidos - prueba\nNIT,Total,"Nombre emisor"\n1234567K,"1,120.00",X\n';
    expect(splitDteFile(text)).toEqual([
      ['Consulta de DTE recibidos - prueba'],
      ['NIT', 'Total', 'Nombre emisor'],
      ['1234567K', '1,120.00', 'X']
    ]);
    expect(splitDteFile('NIT;Total\n1;2')).toEqual([
      ['NIT', 'Total'],
      ['1', '2']
    ]);
  });
});

describe('the values', () => {
  it('normalises the NIT as BR-SUP-007', () => {
    expect(normaliseNit('1234567-k')).toBe('1234567K');
    expect(normaliseNit('01234567K')).toBe('1234567K');
    expect(normaliseNit('12K4')).toBeNull();
    expect(normaliseNit('---')).toBeNull();
    expect(normaliseNit('0')).toBeNull();
  });

  it('reads the type by code or Spanish name, the state and the date', () => {
    expect(dteTypeOf('Factura cambiaria')).toBe('FCAM');
    expect(dteTypeOf('Nota de Crédito')).toBe('NCRE');
    expect(dteTypeOf('fact')).toBe('FACT');
    expect(dteTypeOf('rdon')).toBe('RDON');
  });

  it('maps the other SAT names to their codes, and keeps an unknown name as a code the API stores (P4)', () => {
    expect(dteTypeOf('Factura especial')).toBe('FESP');
    expect(dteTypeOf('Recibo por donación')).toBe('RDON');
    expect(dteTypeOf('Recibo')).toBe('RECI');
    expect(dteTypeOf('Nota de abono')).toBe('NABN');
    // An unknown name: its letters, upper-cased and cut at 10, which pass the API's `^[A-Z]{2,10}$`.
    expect(dteTypeOf('Factura cambiaria pequeño contribuyente')).toBe('FACTURACAM');
    expect(dteTypeOf('Factura de exportación')).toBe('FACTURADEE');
    expect(dteTypeOf('Constancia de exención de IVA')).toMatch(/^[A-Z]{2,10}$/);
    // Never a known code by the fallback: "F.A.C.T." stays as it is and the reader marks it.
    expect(dteTypeOf('F.A.C.T.')).toBe('F.A.C.T.');
    expect(dteTypeOf('Fact 1')).toBe('FACT 1');
    expect(dteTypeOf('1')).toBe('1');
    expect(dteTypeOf('')).toBe('');
  });

  it('cleans the C1 control characters the API refuses, as the C0 ones (security review I3)', () => {
    expect(cleanName('La\u0085Económica\u009f S.A.')).toBe('La Económica S.A.');
    expect(cleanName('A\u0000B\u007fC\tD')).toBe('A B C\tD');
    expect(cleanFileName('dte\u0080 nov\u009b.csv')).toBe('dte  nov .csv');
    expect(cleanFileName('\u0090\u0001')).toBe('archivo.csv');
    expect(cleanFileName('x'.repeat(250))).toHaveLength(200);
  });

  it('reads the state and the date', () => {
    expect(satStatusOf('Anulada')).toBe('ANULADO');
    expect(satStatusOf(' vigente ')).toBe('VIGENTE');
    expect(satStatusOf('Pendiente')).toBeNull();
    expect(dteDateOf('3/11/2026')).toBe('2026-11-03');
    expect(dteDateOf('2026-11-05 10:20:00')).toBe('2026-11-05');
    expect(dteDateOf('31/02/2026')).toBeNull();
  });
});

describe('readRows (UC-INT-002 step 1: the preview)', () => {
  const rows = readRows(FILE, header(FILE), '.', TODAY);

  it('converts a good row to the API shape, amounts in cents from their text', () => {
    expect(rows[0]).toMatchObject({
      row: 3,
      issuerNit: '1234567K',
      dteType: 'FACT',
      series: 'A1',
      number: '1001',
      issueDate: '2026-11-03',
      satStatus: 'VIGENTE',
      currency: 'GTQ',
      total: 112_000,
      vat: 12_000,
      idp: null,
      issues: []
    });
    expect(rows[1]).toMatchObject({ satStatus: 'ANULADO', issueDate: '2026-11-05', currency: 'GTQ', issues: [] });
  });

  it('marks what the API would refuse', () => {
    expect(rows[2].issues).toEqual(['TOTAL']);
    // "Recibo por donación" is RDON now (P4): stored, and shown by the analysis as a type it does not record.
    expect(rows[3].dteType).toBe('RDON');
    expect(rows[3].issues).toEqual(['NIT', 'NAME', 'SERIES', 'DATE', 'CURRENCY', 'TOTAL']);
  });

  it('marks dates outside 2026-01-01 to today, and taxes above the total', () => {
    const file = [
      ['NIT', 'Nombre emisor', 'Tipo', 'Serie', 'Número', 'Fecha', 'Estado', 'Total', 'IVA', 'IDP', 'UUID'],
      ['45871236', 'X', 'FACT', 'A', '1', '31/12/2025', 'Vigente', '10.00', '', '', ''],
      ['45871236', 'X', 'FACT', 'A', '2', '29/11/2026', 'Vigente', '10.00', '', '', 'abc'],
      ['45871236', 'X', 'FACT', 'A', '3', '28/11/2026', 'Vigente', '10.00', '6.00', '5.00', ''],
      ['45871236', 'X', 'FACT', 'A', '4', '28/11/2026', 'Vigente', '10.00', '11.00', '-1', 'A1B2C3D4-0000-4E5F-8A9B-0C1D2E3F4A5B']
    ];
    const read = readRows(file, header(file), '.', TODAY);
    expect(read.map((row) => row.issues)).toEqual([
      ['DATE_BEFORE'],
      ['AUTHORIZATION', 'DATE_AFTER'],
      ['TAXES_ABOVE_TOTAL'],
      ['VAT', 'IDP']
    ]);
  });

  it('sends a row whose name holds a C1 character, cleaned, and a type named in other words', () => {
    const file = [
      ['NIT', 'Nombre emisor', 'Tipo', 'Serie', 'Número', 'Fecha', 'Estado', 'Total'],
      ['45871236', 'La\u0085Económica', 'Factura especial', 'A', '1', '01/11/2026', 'Vigente', '10.00'],
      ['45871236', 'La Económica', 'Constancia de exención de IVA', 'A', '2', '01/11/2026', 'Vigente', '10.00']
    ];
    const read = readRows(file, header(file), '.', TODAY);
    expect(read.map((row) => row.issues)).toEqual([[], []]);
    expect(rowRequest(read[0])).toMatchObject({ issuerName: 'La Económica', dteType: 'FESP' });
    expect(read[1].dteType).toBe('CONSTANCIA');
  });

  it('reads a comma as the decimal separator when chosen', () => {
    const file = [
      ['NIT', 'Nombre emisor', 'Tipo', 'Serie', 'Número', 'Fecha', 'Estado', 'Total'],
      ['45871236', 'X', 'FACT', 'A', '1', '01/11/2026', 'Vigente', '1.120,50']
    ];
    expect(readRows(file, header(file), ',', TODAY)[0].total).toBe(112_050);
    expect(readRows(file, header(file), '.', TODAY)[0].issues).toEqual(['TOTAL']);
  });
});

describe('the request', () => {
  const rows = readRows(FILE, header(FILE), '.', TODAY);

  it('sends the rows with nothing wrong, the optional fields left out when empty', () => {
    const kept = sendable(rows);
    expect(kept).toHaveLength(2);
    expect(rowRequest(kept[1])).toEqual({
      issuerNit: '45871236',
      issuerName: 'La Económica',
      dteType: 'FACT',
      series: 'A1',
      number: '1002',
      issueDate: '2026-11-05',
      satStatus: 'ANULADO',
      currency: 'GTQ',
      total: 56_000,
      vat: 6_000
    });
    expect(totalsOf(kept)).toEqual({ count: 2, total: 168_000 });
  });

  it('refuses a request above 960 000 bytes (E5)', () => {
    const row = rowRequest(sendable(rows)[0]);
    expect(tooLarge(Array.from({ length: 2000 }, () => row))).toBe(false);
    expect(tooLarge(Array.from({ length: 2000 }, () => ({ ...row, issuerName: 'á'.repeat(200) })))).toBe(true);
  });
});

describe('the labels', () => {
  it('names every issue of the reader and every field', () => {
    const text = catalogue.integrations.import as { issue: Record<string, string>; field: Record<string, string> };
    for (const issue of ROW_ISSUES) expect(text.issue[issue], issue).toBeTruthy();
    for (const field of Object.keys(DTE_HEADER_ALIASES)) expect(text.field[field], field).toBeTruthy();
  });
});
