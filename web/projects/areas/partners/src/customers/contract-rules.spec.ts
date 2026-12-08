import type { ApiError } from '@bba/core';
import { cleanupRefusals } from './cleanup-rules';
import { type ContractDraft, contractIssues, draftOf, requestOf } from './contract-rules';

const draft = (fields: Partial<ContractDraft> = {}): ContractDraft => ({
  reference: 'CT-01',
  businessLineId: null,
  unit: 'Vehículo P-001',
  validFrom: '',
  validTo: '',
  ...fields
});

describe('contractIssues (UC-CLI-015 E2, browser side)', () => {
  it('passes a complete set', () => {
    expect(contractIssues([draft(), draft({ reference: 'CT-02' })])).toEqual([[], []]);
  });

  it('asks a reference and a unit', () => {
    expect(contractIssues([draft({ reference: '  ', unit: '' })])).toEqual([['referenceRequired', 'unitRequired']]);
  });

  it('refuses a reference repeated with another case, on the later row', () => {
    expect(contractIssues([draft({ reference: 'CT-01' }), draft({ reference: ' ct-01 ' })])).toEqual([[], ['referenceRepeated']]);
  });

  it('refuses an end before the start, and accepts the same day', () => {
    expect(contractIssues([draft({ validFrom: '2026-12-08', validTo: '2026-12-07' })])).toEqual([['datesOrder']]);
    expect(contractIssues([draft({ validFrom: '2026-12-08', validTo: '2026-12-08' })])).toEqual([[]]);
  });
});

describe('draftOf and requestOf', () => {
  it('round-trips a stored contract, trimming the texts and sending empty dates as null', () => {
    const stored = {
      id: 'c1',
      reference: 'CT-01',
      businessLine: { id: 'bl', code: '07', name: 'Seguridad', active: true },
      unit: 'Vehículo',
      validFrom: '2026-01-01',
      validTo: null,
      version: 1
    };
    const edited = { ...draftOf(stored), unit: ' Vehículo P-002 ' };
    expect(requestOf(edited)).toEqual({
      reference: 'CT-01',
      businessLineId: 'bl',
      unit: 'Vehículo P-002',
      validFrom: '2026-01-01',
      validTo: null
    });
  });
});

describe('cleanupRefusals (UC-CLI-014 E3)', () => {
  const error = (code: string, params: Record<string, unknown>): ApiError => ({ code, params, fieldErrors: [] }) as unknown as ApiError;

  it('maps the refused customers by code', () => {
    const refused = cleanupRefusals(
      error('CLI_CLEANUP_REFUSED', {
        customers: [
          { code: 'CLI-2026-000007', reason: 'HAS_BALANCE' },
          { code: 'CLI-2026-000009', reason: 'STATUS' }
        ]
      })
    );
    expect([...refused]).toEqual([
      ['CLI-2026-000007', 'HAS_BALANCE'],
      ['CLI-2026-000009', 'STATUS']
    ]);
  });

  it('is empty for any other error', () => {
    expect(cleanupRefusals(error('VERSION_CONFLICT', {})).size).toBe(0);
  });
});
