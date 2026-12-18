import type { ApiError } from '@bba/core';
import { SEGMENT_STATUSES, SEGMENT_TONE, cellText, refusalParams } from './budget-segment-rules';

const failure = (params: Record<string, unknown>): ApiError => ({
  status: 422,
  code: 'REP_BUDGET_BELOW_FLOOR',
  params,
  fieldErrors: [],
  traceId: null
});

describe('budget segment rules', () => {
  it('gives every status a tone: the one in approval waits, the approved one is a success', () => {
    for (const status of SEGMENT_STATUSES) expect(SEGMENT_TONE[status]).toBeDefined();
    expect(SEGMENT_TONE.EN_APROBACION).toBe('warning');
    expect(SEGMENT_TONE.APROBADA).toBe('success');
  });

  it('writes a cell as its account and its two dimensions, "Sin asignar" for an empty one', () => {
    expect(cellText({ code: '6110101', name: 'Sueldos' }, { code: '03' }, null, 'Sin asignar')).toBe('6110101 Sueldos · 03 · Sin asignar');
  });

  it('shapes a refusal for its text: money in quetzales, the month by name, the cell named', () => {
    const params = refusalParams(
      failure({ accountId: 'a', costCenterId: null, businessLineId: 'b', month: 3, amount: 150000, floor: 250000 }),
      (month) => `mes ${month}`,
      (account, center, line) => (account === 'a' && center === null && line === 'b' ? '6110101 Sueldos' : null)
    );
    expect(params['month']).toBe('mes 3');
    expect(params['cell']).toBe('6110101 Sueldos');
    expect(String(params['amount'])).toContain('1,500.00');
    expect(String(params['floor'])).toContain('2,500.00');
  });

  it('says "—" for a cell the page does not know', () => {
    expect(refusalParams(failure({ accountId: 'x' }), String, () => null)['cell']).toBe('—');
    expect(refusalParams(failure({}), String, () => null)['cell']).toBe('—');
  });
});
