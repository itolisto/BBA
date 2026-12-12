import type {
  SupplierCreditNoteResponse,
  SupplierPaymentLineRequest,
  SupplierPaymentOffsetRequest,
  SupplierRegularisationResponse
} from '@bba/api';

/**
 * Slice 14d-2 (BR-PAY-051, BR-PAY-052; UC-PAY-008 as revised): the notes a supplier payment may spend. A posted `CARGO` regularisation
 * note or a credit note's debit balance is an offset (`COMPENSACION`: the supplier owes the company, the bank pays less); a posted
 * `ABONO` note is paid by a `REGULARIZACION` line (the company owes the supplier, counted in the total). Both need an invoice line
 * in the same payment (UC-PAY-008 E22). The API decides again on every figure.
 */
export const MAX_PAYMENT_OFFSETS = 20;

/** What a note offers the payment: where it came from, how it is spent and up to how much. */
export interface NoteSource {
  readonly id: string;
  readonly type: 'REGULARISATION' | 'CREDIT_NOTE';
  /** `OFFSET`: spent as an offset line (lowers the bank amount); `PAYMENT`: an `ABONO` note paid by a line (raises it). */
  readonly use: 'OFFSET' | 'PAYMENT';
  readonly number: string;
  readonly noteDate: string;
  /** Cents the payment may name: a regularisation's `open`, a credit note's debit balance (the API caps it again, E21). */
  readonly open: number;
}

/** A source the user picked and the amount typed for it (cents, or null while empty). */
export interface NoteDraft {
  readonly source: NoteSource;
  readonly amount: number | null;
}

/** The posted notes with an open amount, as sources: regularisation notes (`offsettable`) and credit notes with a debit balance. */
export function noteSourcesOf(
  regularisations: readonly Pick<SupplierRegularisationResponse, 'id' | 'kind' | 'number' | 'noteDate' | 'open'>[],
  creditNotes: readonly Pick<SupplierCreditNoteResponse, 'id' | 'number' | 'noteDate' | 'debitAmount' | 'status'>[]
): NoteSource[] {
  const fromRegularisations = regularisations
    .filter((note) => note.open > 0)
    .map<NoteSource>((note) => ({
      id: note.id,
      type: 'REGULARISATION',
      use: note.kind === 'CARGO' ? 'OFFSET' : 'PAYMENT',
      number: note.number,
      noteDate: note.noteDate,
      open: note.open
    }));
  const fromCreditNotes = creditNotes
    .filter((note) => note.status === 'CONTABILIZADA' && note.debitAmount > 0)
    .map<NoteSource>((note) => ({
      id: note.id,
      type: 'CREDIT_NOTE',
      use: 'OFFSET',
      number: note.number,
      noteDate: note.noteDate,
      open: note.debitAmount
    }));
  return [...fromRegularisations, ...fromCreditNotes];
}

/** What the picked notes add to and take from the bank amount; only the ones with an amount count. */
export function noteTotals(drafts: readonly NoteDraft[]): { offsets: number; regularisations: number; count: number; offsetCount: number } {
  let offsets = 0;
  let regularisations = 0;
  let count = 0;
  let offsetCount = 0;
  for (const draft of drafts) {
    if (draft.amount === null || draft.amount < 1) continue;
    count++;
    if (draft.source.use === 'OFFSET') {
      offsets += draft.amount;
      offsetCount++;
    } else regularisations += draft.amount;
  }
  return { offsets, regularisations, count, offsetCount };
}

/** The part of UC-PAY-008's body the notes make: `offsets[]` and the `REGULARIZACION` lines, in the order picked. */
export function notesBody(drafts: readonly NoteDraft[]): { offsets: SupplierPaymentOffsetRequest[]; lines: SupplierPaymentLineRequest[] } {
  const offsets: SupplierPaymentOffsetRequest[] = [];
  const lines: SupplierPaymentLineRequest[] = [];
  for (const { source, amount } of drafts) {
    if (amount === null || amount < 1) continue;
    if (source.use === 'PAYMENT') lines.push({ kind: 'REGULARIZACION', regularisationId: source.id, amount });
    else offsets.push(source.type === 'REGULARISATION' ? { regularisationId: source.id, amount } : { creditNoteId: source.id, amount });
  }
  return { offsets, lines };
}

export type NotesFault = 'NEEDS_INVOICE' | 'TOO_MANY_OFFSETS' | 'ABOVE_OPEN';

/** Why the picked notes cannot be sent (E20 to E22); null when they can. `invoiceLines` is how many invoices the payment pays. */
export function notesFault(drafts: readonly NoteDraft[], invoiceLines: number): NotesFault | null {
  const totals = noteTotals(drafts);
  if (totals.count === 0) return null;
  if (invoiceLines < 1) return 'NEEDS_INVOICE';
  if (totals.offsetCount > MAX_PAYMENT_OFFSETS) return 'TOO_MANY_OFFSETS';
  if (drafts.some((draft) => draft.amount !== null && draft.amount > draft.source.open)) return 'ABOVE_OPEN';
  return null;
}

/** The params of `PAY_OFFSET_ABOVE_OPEN` as its text shows them: the note's number for its id, the cents as money. */
export function offsetAboveOpenParams(
  params: Record<string, unknown>,
  numberOf: (id: string) => string | undefined,
  money: (cents: number) => string
): Record<string, unknown> {
  const shaped = { ...params };
  const source = shaped['source'];
  if (typeof source === 'string') shaped['source'] = numberOf(source) ?? source;
  for (const name of ['open', 'amount']) {
    if (typeof shaped[name] === 'number') shaped[name] = money(shaped[name] as number);
  }
  return shaped;
}
