import type { ApiError } from '@bba/core';
import { cleanupRefusals } from './cleanup-rules';
import {
  type ContractDraft,
  type LineDraft,
  contractIssues,
  draftOf,
  lineIssues,
  lineRequestOf,
  parseThousandths,
  requestOf,
  thousandthsText
} from './contract-rules';

const draft = (fields: Partial<ContractDraft> = {}): ContractDraft => ({
  reference: 'CT-01',
  businessLineId: null,
  unit: 'Vehículo P-001',
  validFrom: '',
  validTo: '',
  frequency: null,
  branchId: null,
  projectId: null,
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

  it('asks a branch with a frequency, and a project of a contract with posts (20b, E6)', () => {
    expect(contractIssues([draft({ frequency: 'MENSUAL' })])).toEqual([['branchRequired']]);
    expect(contractIssues([draft({ reference: 'ct-01' })], new Set(['ct-01']))).toEqual([['projectRequired']]);
    expect(contractIssues([draft({ projectId: 'p' })], new Set(['ct-01']))).toEqual([[]]);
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
      version: 1,
      frequency: 'MENSUAL' as const,
      branch: { id: 'b', code: '0101', name: 'Zona 12', active: true },
      project: null,
      ended: false,
      lines: []
    };
    const edited = { ...draftOf(stored), unit: ' Vehículo P-002 ' };
    expect(requestOf(edited)).toEqual({
      reference: 'CT-01',
      businessLineId: 'bl',
      unit: 'Vehículo P-002',
      validFrom: '2026-01-01',
      validTo: null,
      frequency: 'MENSUAL',
      branchId: 'b',
      projectId: null
    });
  });
});

describe('a contract line (UC-CLI-023, browser side)', () => {
  const line = (fields: Partial<LineDraft> = {}): LineDraft => ({
    id: null,
    kind: 'PUESTO',
    productId: 'p',
    description: ' Garita ',
    schedule: '24x24',
    shiftHours: '24',
    monthlyHours: '360',
    quantity: '',
    validFrom: '',
    validTo: '',
    ...fields
  });

  it('reads hours and quantities as thousandths without floating point', () => {
    expect(parseThousandths('7.5')).toBe(7500);
    expect(parseThousandths('7,25')).toBe(7250);
    expect(parseThousandths('0.001')).toBe(1);
    expect(parseThousandths('1.2345')).toBeNull();
    expect(parseThousandths('')).toBeNull();
    expect(thousandthsText(7500)).toBe('7.5');
    expect(thousandthsText(360000)).toBe('360');
    expect(thousandthsText(null)).toBe('');
  });

  it("checks a post's service, schedule and hours, and a rental's quantity", () => {
    expect(lineIssues([line()])).toEqual([[]]);
    expect(lineIssues([line({ productId: null, schedule: ' ', shiftHours: '25', monthlyHours: '' })])).toEqual([
      ['productRequired', 'scheduleRequired', 'shiftHours', 'monthlyHours']
    ]);
    expect(lineIssues([line({ kind: 'RENTA', schedule: '', shiftHours: '', monthlyHours: '', quantity: '0' })])).toEqual([['quantity']]);
  });

  it("sends a post's fields for a post and the quantity for a rental", () => {
    expect(lineRequestOf(line())).toEqual({
      id: null,
      kind: 'PUESTO',
      productId: 'p',
      description: 'Garita',
      schedule: '24x24',
      shiftHours: 24000,
      monthlyHours: 360000,
      quantity: null,
      validFrom: null,
      validTo: null
    });
    expect(lineRequestOf(line({ kind: 'RENTA', quantity: '1' }))).toMatchObject({ schedule: null, shiftHours: null, quantity: 1000 });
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
