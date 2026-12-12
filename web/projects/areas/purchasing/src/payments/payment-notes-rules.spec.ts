import { describe, expect, it } from 'vitest';
import {
  type NoteDraft,
  type NoteSource,
  noteSourcesOf,
  noteTotals,
  notesBody,
  notesFault,
  offsetAboveOpenParams
} from './payment-notes-rules';

const source = (
  id: string,
  use: 'OFFSET' | 'PAYMENT',
  type: 'REGULARISATION' | 'CREDIT_NOTE' = 'REGULARISATION',
  open = 50000
): NoteSource => ({
  id,
  type,
  use,
  number: `N-${id}`,
  noteDate: '2026-12-01',
  open
});

describe('noteSourcesOf (BR-PAY-052)', () => {
  it('takes the CARGO notes and the credit notes with a debit balance as offsets, and the ABONO notes as payments', () => {
    const sources = noteSourcesOf(
      [
        { id: 'r1', kind: 'CARGO', number: 'REG-1', noteDate: '2026-12-01', open: 3000 },
        { id: 'r2', kind: 'ABONO', number: 'REG-2', noteDate: '2026-12-02', open: 4000 },
        { id: 'r3', kind: 'ABONO', number: 'REG-3', noteDate: '2026-12-03', open: 0 }
      ],
      [
        { id: 'c1', number: 'NCC-1', noteDate: '2026-12-04', debitAmount: 1500, status: 'CONTABILIZADA' },
        { id: 'c2', number: 'NCC-2', noteDate: '2026-12-05', debitAmount: 0, status: 'CONTABILIZADA' },
        { id: 'c3', number: 'NCC-3', noteDate: '2026-12-06', debitAmount: 900, status: 'ANULADA' }
      ]
    );
    expect(sources.map((s) => [s.id, s.type, s.use, s.open])).toEqual([
      ['r1', 'REGULARISATION', 'OFFSET', 3000],
      ['r2', 'REGULARISATION', 'PAYMENT', 4000],
      ['c1', 'CREDIT_NOTE', 'OFFSET', 1500]
    ]);
  });
});

describe('noteTotals and notesBody', () => {
  const drafts: NoteDraft[] = [
    { source: source('a', 'OFFSET'), amount: 1000 },
    { source: source('b', 'OFFSET', 'CREDIT_NOTE'), amount: 2500 },
    { source: source('c', 'PAYMENT'), amount: 4000 },
    { source: source('d', 'OFFSET'), amount: null }
  ];

  it('adds the offsets and the paid notes apart, leaving out an empty amount', () => {
    expect(noteTotals(drafts)).toEqual({ offsets: 3500, regularisations: 4000, count: 3, offsetCount: 2 });
  });

  it('builds the offsets and the REGULARIZACION lines', () => {
    expect(notesBody(drafts)).toEqual({
      offsets: [
        { regularisationId: 'a', amount: 1000 },
        { creditNoteId: 'b', amount: 2500 }
      ],
      lines: [{ kind: 'REGULARIZACION', regularisationId: 'c', amount: 4000 }]
    });
  });
});

describe('notesFault', () => {
  const one: NoteDraft[] = [{ source: source('a', 'OFFSET'), amount: 1000 }];

  it('needs an invoice line when a note is picked (E22)', () => {
    expect(notesFault(one, 0)).toBe('NEEDS_INVOICE');
    expect(notesFault(one, 1)).toBeNull();
    expect(notesFault([], 0)).toBeNull();
  });

  it('refuses an amount above what is open and more than 20 offsets', () => {
    expect(notesFault([{ source: source('a', 'OFFSET', 'REGULARISATION', 500), amount: 501 }], 1)).toBe('ABOVE_OPEN');
    const many = Array.from({ length: 21 }, (_, i) => ({ source: source(`n${i}`, 'OFFSET'), amount: 100 }));
    expect(notesFault(many, 1)).toBe('TOO_MANY_OFFSETS');
  });
});

describe('offsetAboveOpenParams (E21)', () => {
  it('names the note and writes the cents as money', () => {
    expect(
      offsetAboveOpenParams(
        { line: 1, source: 'r1', open: 1000, amount: 2000 },
        (id) => (id === 'r1' ? 'REG-1' : undefined),
        (c) => `Q ${c}`
      )
    ).toEqual({
      line: 1,
      source: 'REG-1',
      open: 'Q 1000',
      amount: 'Q 2000'
    });
  });
});
