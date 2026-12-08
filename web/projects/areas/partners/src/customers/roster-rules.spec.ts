import type { CustomerBatchMember, CustomerBatchResponse } from '@bba/api';
import { MAX_ROWS, ROSTER_TEMPLATE, batchState, batchToken, readRosterCsv, rowErrors } from './roster-rules';

// Invented rows only: never an associate's name or code (BR-CLI-014).
const HEADER = 'codigo_empleado,nombre,tipo_documento,documento,verificado,limite_credito,dias_credito';

describe('readRosterCsv (UC-CLI-010 step 1)', () => {
  it('reads the template: a verified person by CUI with credit', () => {
    const read = readRosterCsv(ROSTER_TEMPLATE);
    expect(read.kind).toBe('rows');
    if (read.kind !== 'rows') return;
    expect(read.rows).toHaveLength(1);
    expect(read.rows[0].line).toBe(2);
    expect(read.rows[0].issues).toEqual([]);
    expect(read.rows[0].request).toEqual({
      employeeCode: 'E-0001',
      legalName: 'Nombre Apellido Ejemplo',
      idKind: 'CUI',
      nit: '0000000000101',
      fiscalVerified: true,
      creditLimit: 150000,
      creditDays: 30
    });
  });

  it('finds the columns by name, in any order and with accents or spaces in the header; NIT and cash by default', () => {
    const read = readRosterCsv('Nombre;Código empleado;Documento\nPersona Uno;E-1;1234567\n');
    expect(read.kind).toBe('rows');
    if (read.kind !== 'rows') return;
    expect(read.rows[0].request).toEqual({
      employeeCode: 'E-1',
      legalName: 'Persona Uno',
      idKind: 'NIT',
      nit: '1234567',
      fiscalVerified: false
    });
  });

  it('marks a missing cell and a bad amount on its row', () => {
    const read = readRosterCsv(`${HEADER}\nE-1,,CUI,9900000000001,SI,abc,3x\n`);
    if (read.kind !== 'rows') throw new Error(read.kind);
    expect(read.rows[0].issues).toEqual([
      { column: 'nombre', code: 'REQUIRED' },
      { column: 'limite_credito', code: 'INVALID_FORMAT' },
      { column: 'dias_credito', code: 'INVALID_FORMAT' }
    ]);
  });

  it('refuses an empty file, a missing column and too many rows', () => {
    expect(readRosterCsv('').kind).toBe('empty');
    expect(readRosterCsv(`${HEADER}\n`).kind).toBe('empty');
    expect(readRosterCsv('nombre,documento\nPersona,1\n')).toEqual({ kind: 'missing', columns: ['codigo_empleado'] });
    const many = Array.from({ length: MAX_ROWS + 1 }, (_, i) => `E-${i},Persona ${i},${1000000 + i}`).join('\n');
    expect(readRosterCsv(`codigo_empleado,nombre,documento\n${many}`)).toEqual({ kind: 'tooMany', rows: MAX_ROWS + 1 });
  });
});

describe('rowErrors (UC-CLI-010 E2, E3)', () => {
  it("groups the server's field errors by row and leaves the body's out", () => {
    const byRow = rowErrors([
      { field: 'rows[0].legalName', code: 'REQUIRED' },
      { field: 'rows[3].nit', code: 'NOT_UNIQUE' },
      { field: 'rows[3].employeeCode', code: 'NOT_UNIQUE' },
      { field: 'sourceLabel', code: 'REQUIRED' }
    ]);
    expect([...byRow.keys()]).toEqual([0, 3]);
    expect(byRow.get(3)).toEqual([
      { field: 'nit', code: 'NOT_UNIQUE' },
      { field: 'employeeCode', code: 'NOT_UNIQUE' }
    ]);
  });
});

describe('the batch (UC-CLI-016)', () => {
  it("token: the sum of the members' versions, quoted", () => {
    expect(batchToken([{ version: 1 }, { version: 2 }, { version: 4 }] as CustomerBatchMember[])).toBe('"7"');
  });

  it('state: what waits, validation first', () => {
    const batch = (atValidation: number, atApproval: number) => ({ atValidation, atApproval }) as CustomerBatchResponse;
    expect(batchState(batch(1, 2))).toBe('VALIDATION');
    expect(batchState(batch(0, 2))).toBe('APPROVAL');
    expect(batchState(batch(0, 0))).toBe('DONE');
  });
});
