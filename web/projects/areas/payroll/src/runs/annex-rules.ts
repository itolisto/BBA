import type { PersonnelAnnexRecord, PersonnelAnnexResponse } from '@bba/api';
import { employeesText } from '../changes/changes-rules';

/**
 * A run's personnel annex on screen (V338 HR-4; UC-PRL-126, BR-PRL-081): pure helpers the view and its spec share. The annex is the
 * stored row of the run's latest submission, never a rebuild: the page only reads and arranges it.
 */

/** The kinds of run that freeze an annex: the ordinary run and the advance (UC-PRL-126). */
const ANNEX_KINDS: ReadonlySet<string> = new Set(['ORDINARIA', 'ANTICIPO']);

/** Whether a run's page offers the annex: a run of those kinds that is past its draft (a draft shows none, UC-PRL-126 E2). */
export function showsAnnex(run: { kind: string; status: string }): boolean {
  return ANNEX_KINDS.has(run.kind) && run.status !== 'BORRADOR' && run.status !== 'DESCARTADA';
}

/** A person's name in the annex: the file's given names and surnames, else the employee partner's name, else a dash. */
export function recordName(record: Pick<PersonnelAnnexRecord, 'givenNames' | 'surnames' | 'name'>): string {
  const own = [record.givenNames, record.surnames].filter((part): part is string => !!part && part.trim() !== '');
  return own.length > 0 ? own.join(' ') : (record.name ?? '—');
}

/** The name the directory knows for a user id in the answer, or a dash (it knows none for a user it cannot name). */
export function actorName(actors: Readonly<Record<string, string | null>>, id: string | null | undefined): string {
  return (id ? actors[id] : null) || '—';
}

/** A declaration's answer as the key of its words: "Sí", "No" or never declared. */
export function answerKey(answer: boolean | null | undefined): 'yes' | 'no' | 'none' {
  if (answer === true) return 'yes';
  return answer === false ? 'no' : 'none';
}

/** The four signature blocks of the paper, in order: preparer, reviewer, approver and the Board (always empty) (UC-PRL-126). */
export interface SignatureBlock {
  readonly key: 'prepared' | 'reviewed' | 'approved' | 'board';
  /** Who signed so far, or null when the block waits for its person. */
  readonly name: string | null;
}

export function signatureBlocks(annex: Pick<PersonnelAnnexResponse, 'signers' | 'actors'>): SignatureBlock[] {
  const name = (id: string | null | undefined) => (id ? actorName(annex.actors, id) : null);
  return [
    { key: 'prepared', name: name(annex.signers.preparedBy) },
    { key: 'reviewed', name: name(annex.signers.reviewedBy) },
    { key: 'approved', name: name(annex.signers.approvedBy) },
    { key: 'board', name: null }
  ];
}

/**
 * The detail `PRL_ANNEX_CHANGED` adds to its text (UC-PRL-048 E7, UC-PRL-022 E14): the employees whose records or pay changes differ
 * (`params.employees`, at most 10), or that the run has no annex (`NO_ANNEX`), or that only a declaration differs.
 */
export function annexRefusalDetail(params: Readonly<Record<string, unknown>>, t: (key: string, params?: Record<string, unknown>) => string): string {
  if (params['reason'] === 'NO_ANNEX') return t('payroll.annex.refusal.noAnnex');
  const employees = employeesText(params['employees']);
  return employees ? t('payroll.annex.refusal.employees', { employees }) : t('payroll.annex.refusal.declaration');
}

/** The error codes the run's steps raise when the annex is not the one frozen. */
export const ANNEX_CHANGED = 'PRL_ANNEX_CHANGED';

/** What the run page keeps of an annex refusal, to offer the way out (UC-PRL-023's return, then a new submission). */
export interface AnnexRefusal {
  readonly reason: string;
  readonly employees: string;
  /** The key of the notice's text under `payroll.annex.changed`: it names the employees when the API did. */
  readonly key: 'NO_ANNEX' | 'CHANGED' | 'CHANGED_EMPLOYEES';
}

export function annexRefusalOf(code: string, params: Readonly<Record<string, unknown>>): AnnexRefusal | null {
  if (code !== ANNEX_CHANGED) return null;
  const employees = employeesText(params['employees']);
  if (params['reason'] === 'NO_ANNEX') return { reason: 'NO_ANNEX', employees, key: 'NO_ANNEX' };
  return { reason: 'CHANGED', employees, key: employees ? 'CHANGED_EMPLOYEES' : 'CHANGED' };
}
