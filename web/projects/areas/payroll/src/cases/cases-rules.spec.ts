import { describe, expect, it } from 'vitest';
import { CASE_OUTCOMES, CASE_STAGES, CASE_STAGE_TONE, caseActions, noteValid, stageOf, stagesFor } from './cases-rules';

const holds =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('the held cases on screen (UC-PRL-075..080, BR-PRL-052)', () => {
  it('has the four stages in order, each with a tone, and the four outcomes of the accountant', () => {
    expect([...CASE_STAGES]).toEqual(['MARCADA', 'CONTABILIDAD', 'GERENCIA', 'RESUELTA']);
    for (const stage of CASE_STAGES) expect(CASE_STAGE_TONE[stage]).toBeTruthy();
    expect([...CASE_OUTCOMES]).toEqual(['CONFIRMAR', 'RETIRAR_ALTA', 'RETIRAR_BAJA', 'SUELDO_ANTERIOR']);
  });

  it('asks a note of 3 to 400 characters that is not only a refusal', () => {
    expect(noteValid('Sueldo en duda')).toBe(true);
    expect(noteValid('no')).toBe(false);
    expect(noteValid('  N/A ')).toBe(false);
    expect(noteValid('ab')).toBe(false);
    expect(noteValid('x'.repeat(401))).toBe(false);
  });

  it('offers the accountant the answer, Gerencia the release and the question, and the mark back while it is reviewed', () => {
    const marked = { stage: 'MARCADA', runStatus: 'VALIDADA', markedBy: 'm' };
    expect(caseActions(marked, holds('payroll.approve'), 'g')).toEqual(['remove']);
    expect(caseActions({ ...marked, runStatus: 'APROBADA' }, holds('payroll.approve'), 'g')).toEqual([]);
    expect(caseActions({ stage: 'CONTABILIDAD', runStatus: 'APROBADA', markedBy: 'm' }, holds('payroll.review'), 'q')).toEqual(['answer']);
    expect(caseActions({ stage: 'CONTABILIDAD', runStatus: 'APROBADA', markedBy: 'm' }, holds('payroll.approve'), 'g')).toEqual([]);
    const answered = { stage: 'GERENCIA', runStatus: 'APROBADA', markedBy: 'm', answeredBy: 'q' };
    expect(caseActions(answered, holds('payroll.approve'), 'g')).toEqual(['release', 'ask']);
    expect(caseActions(answered, holds('payroll.approve'), 'q')).toEqual([]);
    expect(caseActions({ ...answered, stage: 'RESUELTA' }, holds('payroll.approve'), 'g')).toEqual([]);
  });

  it('finds the stages waiting for a person by their permissions, and reads the stage of the URL', () => {
    expect(stagesFor(holds('payroll.review'))).toEqual(['CONTABILIDAD']);
    expect(stagesFor(holds('payroll.review', 'payroll.approve'))).toEqual(['CONTABILIDAD', 'GERENCIA']);
    expect(stagesFor(holds('payroll.read'))).toEqual([]);
    expect([stageOf('GERENCIA'), stageOf('x'), stageOf(null)]).toEqual(['GERENCIA', null, null]);
  });
});
