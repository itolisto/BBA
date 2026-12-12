import { describe, expect, it } from 'vitest';
import {
  type DraftNoteLine,
  creditNoteBody,
  creditNoteListQuery,
  creditNoteVoidOf,
  creditableKind,
  noteLineComplete,
  noteLinesReady,
  typedQuantity
} from './credit-note-rules';

const ID = '0b6d3c55-6f7e-4f0a-9d3c-1c2b3a4d5e6f';
const all = () => true;

const line = (over: Partial<DraftNoteLine> = {}): DraftNoteLine => ({
  invoiceLineNo: 1,
  kind: 'DEVOLUCION',
  included: true,
  quantityText: '4',
  amount: null,
  description: '',
  ...over
});

describe('creditNoteListQuery (UC-PAY-051)', () => {
  it('reads the URL, dropping what the API would refuse', () => {
    expect(creditNoteListQuery({}, 50)).toEqual({ sort: '-noteDate', page: 1, size: 50 });
    expect(
      creditNoteListQuery(
        { estado: 'ANULADA,NADA', factura: ID, desde: '2026-12-01', hasta: '2026-11-01', q: ' NCC ', orden: 'total', pagina: '2' },
        20
      )
    ).toEqual({ status: ['ANULADA'], invoiceId: ID, from: '2026-12-01', q: 'NCC', sort: 'total', page: 2, size: 20 });
    expect(creditNoteListQuery({ factura: '1', orden: 'reason' }, 50)).toEqual({ sort: '-noteDate', page: 1, size: 50 });
  });
});

describe('the lines of a credit note (UC-PAY-050)', () => {
  it('returns goods and lowers expenses, nothing else', () => {
    expect(creditableKind({ kind: 'INVENTARIO' })).toBe('DEVOLUCION');
    expect(creditableKind({ kind: 'GASTO' })).toBe('IMPORTE');
    expect(creditableKind({ kind: 'ACTIVO_FIJO' })).toBeNull();
    expect(creditableKind({ kind: 'IMPORTACION' })).toBeNull();
  });

  it('types a quantity in thousandths and an amount in cents', () => {
    expect(typedQuantity(line({ quantityText: '4' }))).toBe(4000);
    expect(typedQuantity(line({ quantityText: '0' }))).toBeNull();
    expect(typedQuantity(line({ quantityText: 'x' }))).toBeNull();
    expect(noteLineComplete(line())).toBe(true);
    expect(noteLineComplete(line({ quantityText: '' }))).toBe(false);
    expect(noteLineComplete(line({ kind: 'IMPORTE', quantityText: '', amount: 5600 }))).toBe(true);
    expect(noteLineComplete(line({ kind: 'IMPORTE', quantityText: '', amount: null }))).toBe(false);
    expect(noteLineComplete(line({ included: false, quantityText: '' }))).toBe(true);
  });

  it('is ready with one included line, every included line complete', () => {
    expect(noteLinesReady([])).toBe(false);
    expect(noteLinesReady([line({ included: false })])).toBe(false);
    expect(noteLinesReady([line(), line({ invoiceLineNo: 2, included: false, quantityText: '' })])).toBe(true);
    expect(noteLinesReady([line(), line({ invoiceLineNo: 2, quantityText: '' })])).toBe(false);
  });

  it('builds the body with the included lines, trimmed texts and no empty optional', () => {
    expect(
      creditNoteBody({
        invoiceId: ID,
        dteSeries: ' A1 ',
        dteNumber: ' 123 ',
        dteAuthorization: ' ',
        noteDate: '2026-12-10',
        reason: ' Devolución ',
        lines: [
          line({ quantityText: '2.5' }),
          line({ invoiceLineNo: 2, kind: 'IMPORTE', quantityText: '', amount: 5600, description: ' Rebaja ' }),
          line({ invoiceLineNo: 3, included: false })
        ]
      })
    ).toEqual({
      invoiceId: ID,
      dteSeries: 'A1',
      dteNumber: '123',
      noteDate: '2026-12-10',
      reason: 'Devolución',
      lines: [
        { kind: 'DEVOLUCION', invoiceLineNo: 1, quantity: 2500 },
        { kind: 'IMPORTE', invoiceLineNo: 2, amount: 5600, description: 'Rebaja' }
      ]
    });
  });
});

describe('creditNoteVoidOf (UC-PAY-053)', () => {
  const note = (status: 'CONTABILIZADA' | 'ANULADA') => ({ status, recordedBy: { id: 'u1', name: 'Ana' } });

  it('offers the void on a posted note, barred for who recorded it', () => {
    expect(creditNoteVoidOf(note('CONTABILIZADA'), 'u2', all)).toEqual({ show: true, barred: false });
    expect(creditNoteVoidOf(note('CONTABILIZADA'), 'u1', all)).toEqual({ show: true, barred: true });
    expect(creditNoteVoidOf(note('CONTABILIZADA'), 'u2', (code) => code === 'supplier_invoice.read')).toEqual({ show: false });
    expect(creditNoteVoidOf(note('ANULADA'), 'u2', all)).toEqual({ show: false });
  });
});
