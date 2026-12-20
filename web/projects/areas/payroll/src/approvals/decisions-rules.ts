import type { DecisionBoardRow, DecisionItemRequest } from '@bba/api';

/**
 * Gerencia's board and its batch (V338 HR-4; UC-PRL-124, UC-PRL-125, BR-PRL-080): pure rules the board and its spec share. The server
 * decides every answer (BR-APR-002 for the proposer's own requests, BR-PRL-079 for the notes, the salary typed back); this only tells
 * the person what the batch will say before it is sent, and builds its body.
 */
export const DECISION_TYPES = ['PAY_CHANGE', 'FILE_CHANGE', 'STAFF_DOCUMENT'] as const;
export type DecisionType = (typeof DECISION_TYPES)[number];

export const DECISIONS = ['AUTORIZAR', 'DEVOLVER', 'CERRAR'] as const;
export type Decision = (typeof DECISIONS)[number];

/** The note's limits (UC-PRL-125, stage 1): 3 characters or more where one is required (BR-PRL-079), 300 at most, on one line. */
export const NOTE_LIMITS = { min: 3, max: 300 } as const;
/** The salary typed back, in cents (UC-PRL-125: 1 to 100 000 000). */
export const SALARY_LIMITS = { min: 1, max: 100_000_000 } as const;
/** A batch is 1 to 100 items (UC-PRL-125). */
export const BATCH_MAX = 100;

/** The row's identity on the board: a type and an id (two items of one batch may not repeat it). */
export function rowKey(row: Pick<DecisionBoardRow, 'type' | 'id'>): string {
  return `${row.type}:${row.id}`;
}

/** What the person chooses for a request of [type] (UC-PRL-125's matrix): a staff document is authorised or returned, never closed. */
export function decisionsOf(type: string): readonly Decision[] {
  return type === 'STAFF_DOCUMENT' ? ['AUTORIZAR', 'DEVOLVER'] : DECISIONS;
}

/** Whether a decision of a [type] may carry a note: an authorisation of a staff document takes none. */
export function noteAllowed(type: string, decision: Decision): boolean {
  return decision !== 'AUTORIZAR' || type !== 'STAFF_DOCUMENT';
}

/** Whether a decision requires its note: every one but an authorisation (BR-PRL-079). */
export function noteRequired(decision: Decision): boolean {
  return decision !== 'AUTORIZAR';
}

/** What a row holds before "Guardar decisiones": the choice, the note and the salary typed back. */
export interface DraftValues {
  readonly decision: Decision | null;
  readonly note: string;
  readonly salary: number | null;
}

/** Why a row cannot be saved yet: the field that says it is the one named. */
export type Problem = 'NOTE_REQUIRED' | 'NOTE_TOO_LONG' | 'NOTE_MULTILINE' | 'SALARY_REQUIRED' | 'SALARY_OUT_OF_RANGE';

/** The problem of a row's draft (the server checks all of it again, UC-PRL-125 stage 1); null while it is a choice that can be sent. */
export function problemOf(row: Pick<DecisionBoardRow, 'type' | 'salaryTypedBack'>, draft: DraftValues): Problem | null {
  const decision = draft.decision;
  if (!decision) return null;
  const note = draft.note.trim();
  if (noteAllowed(row.type, decision) && note !== '') {
    if (note.length > NOTE_LIMITS.max) return 'NOTE_TOO_LONG';
    if (/[\r\n]/.test(note)) return 'NOTE_MULTILINE';
  }
  if (noteRequired(decision) && note.length < NOTE_LIMITS.min) return 'NOTE_REQUIRED';
  if (decision === 'AUTORIZAR' && row.type === 'PAY_CHANGE' && row.salaryTypedBack) {
    if (draft.salary === null || !Number.isInteger(draft.salary)) return 'SALARY_REQUIRED';
    if (draft.salary < SALARY_LIMITS.min || draft.salary > SALARY_LIMITS.max) return 'SALARY_OUT_OF_RANGE';
  }
  return null;
}

/** A row the board lists with its draft, in the board's order. */
export interface Choice {
  readonly row: DecisionBoardRow;
  readonly draft: DraftValues;
}

/** The rows that hold a choice and that the person may decide (the proposer's own are never decidable). */
export function chosenOf(choices: readonly Choice[]): Choice[] {
  return choices.filter((choice) => choice.draft.decision !== null && choice.row.decidable);
}

/** How many rows hold a choice, how many of them cannot be sent yet, and whether the batch is over its limit. */
export function batchStanding(choices: readonly Choice[]): { count: number; problems: number; tooMany: boolean } {
  const chosen = chosenOf(choices);
  return {
    count: chosen.length,
    problems: chosen.filter((choice) => problemOf(choice.row, choice.draft) !== null).length,
    tooMany: chosen.length > BATCH_MAX
  };
}

/**
 * The body of UC-PRL-125 for the rows with a choice, in the board's order (the server sorts them and names an item by the request's
 * index): the `version` of each row as the board showed it, the note where one is required or the person wrote one the kind takes,
 * the salary only on the authorisation of a pay change that asks for it.
 */
export function buildBatch(choices: readonly Choice[]): DecisionItemRequest[] {
  return chosenOf(choices).map(({ row, draft }) => {
    const decision = draft.decision as Decision;
    const note = draft.note.trim();
    const item: DecisionItemRequest = { type: row.type, id: row.id, version: row.version, decision };
    if (noteAllowed(row.type, decision) && (noteRequired(decision) || note !== '')) item.note = note;
    if (decision === 'AUTORIZAR' && row.type === 'PAY_CHANGE' && row.salaryTypedBack) item.salary = draft.salary;
    return item;
  });
}

/** What a refusal names (UC-PRL-125's `params.item`, `type` and `id`): the batch's index and the request. */
export interface ItemRefusal {
  readonly item: number | null;
  readonly type: string | null;
  readonly id: string | null;
}

export function refusalOf(params: Readonly<Record<string, unknown>>): ItemRefusal {
  const item = Number(params['item']);
  return {
    item: params['item'] !== null && params['item'] !== undefined && Number.isInteger(item) && item >= 0 ? item : null,
    type: typeof params['type'] === 'string' ? params['type'] : null,
    id: typeof params['id'] === 'string' ? params['id'] : null
  };
}

/** Where a field error of a batch lands: `items[2].note` is the request's index 2 and the field `note`; null for any other path. */
export function fieldPathOf(path: string): { item: number; field: string } | null {
  const match = /^items\[(\d+)]\.(\w+)$/.exec(path);
  return match ? { item: Number(match[1]), field: match[2] } : null;
}

/**
 * The refusals that say the board is out of date: the request moved (`VERSION_CONFLICT`), is no longer pending, its facts changed, or
 * it is gone. The board reads again after one and keeps the other rows' choices (UC-PRL-125 E4, E5, TC-PRL-125-22).
 */
const STALE_CODES: ReadonlySet<string> = new Set([
  'VERSION_CONFLICT',
  'PRL_CHANGE_STATUS_INVALID',
  'PRL_FILE_CHANGE_STATUS_INVALID',
  'PRL_DOCUMENT_STATUS_INVALID',
  'PRL_REQUEST_STALE',
  'RESOURCE_NOT_FOUND'
]);

export function staleRefusal(code: string): boolean {
  return STALE_CODES.has(code);
}

/**
 * The key of the sentence an item's result reads, from the status its own use case gives; the bank details of an authorised file
 * change apart (`bankVerified`: `false` says they could not be verified).
 */
export function resultKey(item: { status: string; bankVerified?: boolean | null }): string {
  if (item.status === 'AUTORIZADA' && item.bankVerified === true) return 'AUTORIZADA_BANK_VERIFIED';
  if (item.status === 'AUTORIZADA' && item.bankVerified === false) return 'AUTORIZADA_BANK_UNVERIFIED';
  return item.status;
}

/** One entry of `decided` in UC-PRL-125's answer. */
export interface DecidedItem {
  readonly type: string;
  readonly id: string;
  readonly decision: string;
  readonly status: string;
  readonly version: number;
  readonly effectiveFrom?: string | null;
  readonly bankVerified?: boolean | null;
}

/** The answer of the batch, read defensively (the generated type of the answer is an open object). */
export function decidedOf(answer: unknown): DecidedItem[] {
  const list = (answer as { decided?: unknown } | null)?.decided;
  if (!Array.isArray(list)) return [];
  return list.filter((entry): entry is DecidedItem => !!entry && typeof entry === 'object' && 'id' in entry && 'status' in entry);
}

/** What the choices become when the board is read again. */
export interface Reconciled {
  /** The keys whose choice stays. */
  readonly keep: ReadonlySet<string>;
  /** The keys whose row has another version than the one chosen on: the choice is dropped. */
  readonly changed: readonly string[];
  /** The keys whose row is no longer on the board (when all of it was read): the choice is dropped. */
  readonly gone: readonly string[];
}

/**
 * Compares the choices (key and the version chosen on) with the board just read. A choice whose row has another version is dropped
 * (the person decided on what they saw and must review it again); one whose row is gone is dropped when [complete] (no filter and one
 * page: the whole board was read); every other choice stays, those of rows on pages not read now included.
 */
export function reconcile(
  held: ReadonlyMap<string, number>,
  rows: readonly Pick<DecisionBoardRow, 'type' | 'id' | 'version'>[],
  complete: boolean
): Reconciled {
  const now = new Map(rows.map((row) => [rowKey(row), row.version]));
  const keep = new Set<string>();
  const changed: string[] = [];
  const gone: string[] = [];
  for (const [key, version] of held) {
    const current = now.get(key);
    if (current === undefined) {
      if (complete) gone.push(key);
      else keep.add(key);
    } else if (current !== version) changed.push(key);
    else keep.add(key);
  }
  return { keep, changed, gone };
}

/** The sorts the board takes (UC-PRL-124): the three fields, `-` for descending; the default is the oldest first. */
export const BOARD_SORTS = ['proposedAt', '-proposedAt', 'type', '-type', 'employeeCode', '-employeeCode'] as const;
export const DEFAULT_SORT = 'proposedAt';
export const PAGE_SIZE = 50;

/** [value] when the board takes it, else the default sort. */
export function validSort(value: string | null | undefined): string {
  return (BOARD_SORTS as readonly string[]).includes(value ?? '') ? (value as string) : DEFAULT_SORT;
}
