import { describe, expect, it } from 'vitest';
import { actorName, annexRefusalOf, answerKey, recordName, showsAnnex, signatureBlocks } from './annex-rules';

describe('which runs show the annex', () => {
  it('shows it for an ordinary run or an advance past its draft', () => {
    expect(showsAnnex({ kind: 'ORDINARIA', status: 'EN_REVISION' })).toBe(true);
    expect(showsAnnex({ kind: 'ANTICIPO', status: 'APROBADA' })).toBe(true);
    expect(showsAnnex({ kind: 'ORDINARIA', status: 'PAGADA' })).toBe(true);
  });

  it('leaves it out for a draft, a discarded run and the other kinds', () => {
    expect(showsAnnex({ kind: 'ORDINARIA', status: 'BORRADOR' })).toBe(false);
    expect(showsAnnex({ kind: 'ORDINARIA', status: 'DESCARTADA' })).toBe(false);
    expect(showsAnnex({ kind: 'AGUINALDO', status: 'EN_REVISION' })).toBe(false);
    expect(showsAnnex({ kind: 'COMPLEMENTARIA', status: 'APROBADA' })).toBe(false);
  });
});

describe('names in the annex', () => {
  it('uses the file names, then the partner name, then a dash', () => {
    expect(recordName({ givenNames: 'Persona', surnames: 'Sintetica Uno', name: 'Otro' })).toBe('Persona Sintetica Uno');
    expect(recordName({ givenNames: null, surnames: 'Sintetica', name: 'Otro' })).toBe('Sintetica');
    expect(recordName({ givenNames: null, surnames: null, name: 'Persona Sintetica' })).toBe('Persona Sintetica');
    expect(recordName({ givenNames: ' ', surnames: null, name: null })).toBe('—');
  });

  it('reads an actor from the directory of the answer', () => {
    expect(actorName({ u1: 'Preparador' }, 'u1')).toBe('Preparador');
    expect(actorName({ u1: null }, 'u1')).toBe('—');
    expect(actorName({}, null)).toBe('—');
  });

  it('reads a declaration answer as yes, no or never declared', () => {
    expect(answerKey(true)).toBe('yes');
    expect(answerKey(false)).toBe('no');
    expect(answerKey(null)).toBe('none');
    expect(answerKey(undefined)).toBe('none');
  });
});

describe('the signature blocks', () => {
  it('names the preparer and leaves the reviewer, the approver and the Board empty until each acts', () => {
    const blocks = signatureBlocks({ signers: { preparedBy: 'u1', reviewedBy: null, approvedBy: null }, actors: { u1: 'Preparador' } });
    expect(blocks.map((block) => block.key)).toEqual(['prepared', 'reviewed', 'approved', 'board']);
    expect(blocks.map((block) => block.name)).toEqual(['Preparador', null, null, null]);
  });

  it('names who reviewed and who approved', () => {
    const blocks = signatureBlocks({
      signers: { preparedBy: 'u1', reviewedBy: 'u2', approvedBy: 'u3' },
      actors: { u1: 'A', u2: 'B', u3: 'C' }
    });
    expect(blocks.map((block) => block.name)).toEqual(['A', 'B', 'C', null]);
  });
});

describe('the refusal when the annex is not the one frozen', () => {
  it('keeps the reason and the employees only for that error code', () => {
    expect(annexRefusalOf('PRL_ANNEX_CHANGED', { reason: 'CHANGED', employees: ['EM-1'] })).toEqual({
      reason: 'CHANGED',
      employees: 'EM-1',
      key: 'CHANGED_EMPLOYEES'
    });
    expect(annexRefusalOf('PRL_ANNEX_CHANGED', { reason: 'CHANGED', employees: [] })?.key).toBe('CHANGED');
    expect(annexRefusalOf('PRL_ANNEX_CHANGED', { reason: 'NO_ANNEX' })?.key).toBe('NO_ANNEX');
    expect(annexRefusalOf('PRL_CHANGES_PENDING', {})).toBeNull();
  });
});
