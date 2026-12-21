import {
  type HashedTerms,
  type QuoteValues,
  canonicalTerms,
  daysBetween,
  detailText,
  documentKindOf,
  documentMatchesLoan,
  freeSeats,
  loanActions,
  progressOf,
  quotePatch,
  routeOf,
  termsHashOf,
  toneOfStatus
} from './request-rules';

const everything = () => true;
const nothing = () => false;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

const TERMS: HashedTerms = {
  amount: 1_000_000,
  band: 'HASTA_100K',
  dayBase: null,
  disbursedOn: '2027-01-15',
  fee: null,
  maturityOn: null,
  memberId: '00000000-0000-0000-0000-000000000001',
  method: 'VENCIDA',
  customInstalments: [
    { number: 3, payment: 50_000 },
    { number: 2, payment: 60_000 }
  ],
  policy: 'TARIFARIO',
  product: 'FINANCIAMIENTO',
  rateBps: 1450,
  termMonths: 24
};

describe('status tone and routes', () => {
  it('gives each status its tone and an unknown one neutral', () => {
    expect(toneOfStatus('RECHAZADO')).toBe('danger');
    expect(toneOfStatus('AUTORIZADO')).toBe('success');
    expect(toneOfStatus('OTRO')).toBe('neutral');
  });

  it('reads the route live while in approval and the stored one afterwards', () => {
    expect(routeOf({ status: 'EN_APROBACION', route: 'JUNTA', approvalRoute: null })).toBe('JUNTA');
    expect(routeOf({ status: 'APROBADO', route: null, approvalRoute: 'GERENCIA' })).toBe('GERENCIA');
    expect(routeOf({ status: 'COTIZACION', route: null, approvalRoute: null })).toBeNull();
  });

  it('reads a document kind from its route segment', () => {
    expect(documentKindOf('pagare')).toBe('PAGARE');
    expect(documentKindOf('CONTRATO')).toBe('CONTRATO');
    expect(documentKindOf('sobre')).toBeNull();
    expect(documentKindOf(null)).toBeNull();
  });
});

describe('loanActions (status and permission to actions)', () => {
  it('offers a quote its edit, discard and receive to who holds the permissions', () => {
    expect([...loanActions({ status: 'COTIZACION' }, everything)].sort()).toEqual(['DISCARD', 'EDIT', 'PLAN_XLSX', 'RECEIVE']);
    const operator = loanActions({ status: 'COTIZACION' }, only('association_loan.read', 'association_loan.create'));
    expect(operator.has('EDIT')).toBe(true);
    expect(operator.has('RECEIVE')).toBe(false);
    const analyst = loanActions({ status: 'COTIZACION' }, only('association_loan.read', 'association_loan.analyze'));
    expect(analyst.has('RECEIVE')).toBe(true);
    expect(analyst.has('EDIT')).toBe(false);
  });

  it('prints nothing of a quote and the request from the approval on', () => {
    expect(loanActions({ status: 'COTIZACION' }, everything).has('PRINT_SOLICITUD')).toBe(false);
    expect(loanActions({ status: 'EN_APROBACION' }, everything).has('PRINT_SOLICITUD')).toBe(true);
    expect(loanActions({ status: 'EN_APROBACION' }, everything).has('PRINT_CONTRATO')).toBe(false);
  });

  it('issues the pagaré once, then files the signed one once', () => {
    expect(loanActions({ status: 'APROBADO' }, everything).has('ISSUE_PROMISSORY')).toBe(true);
    const issued = loanActions({ status: 'APROBADO', promissory: { number: 'PG-2026-000001' } }, everything);
    expect(issued.has('ISSUE_PROMISSORY')).toBe(false);
    expect(issued.has('FILE_SIGNED')).toBe(true);
    expect(issued.has('PRINT_PAGARE')).toBe(true);
    const filed = loanActions({ status: 'EN_LIBERACION', promissory: {}, signedPromissory: {} }, everything);
    expect(filed.has('FILE_SIGNED')).toBe(false);
  });

  it('prints neither the contract nor the pagaré of a loan rejected, and nothing of a quote discarded', () => {
    const rejected = loanActions({ status: 'RECHAZADO', promissory: {} }, everything);
    expect(rejected.has('PRINT_CONTRATO')).toBe(false);
    expect(rejected.has('PRINT_PAGARE')).toBe(false);
    expect(rejected.has('PRINT_SOLICITUD')).toBe(false);
    expect([...loanActions({ status: 'DESCARTADO' }, everything)]).toEqual(['PLAN_XLSX']);
  });

  it('offers nothing but what the read permission allows to a reader with no codes', () => {
    expect([...loanActions({ status: 'APROBADO', promissory: {} }, nothing)]).toEqual([]);
  });
});

describe('the terms hash (UC-ASO-048)', () => {
  it('writes the canonical text with the keys in order and the overrides by number', () => {
    expect(canonicalTerms(TERMS)).toBe(
      '{"amount":1000000,"band":"HASTA_100K","dayBase":null,"disbursedOn":"2027-01-15","fee":null,"maturityOn":null,' +
        '"memberId":"00000000-0000-0000-0000-000000000001","method":"VENCIDA","overrides":[{"number":2,"payment":60000},' +
        '{"number":3,"payment":50000}],"policy":"TARIFARIO","product":"FINANCIAMIENTO","rateBps":1450,"termMonths":24}'
    );
  });

  it('hashes it as the lowercase hexadecimal SHA-256, and a changed term changes it', async () => {
    // SHA-256 of the canonical text above, computed apart (Python's hashlib).
    const expected = '3e43e70b9eae6273a038987371d9ab38d3cf413bb029fc667f1468f59a3d1842';
    expect(await termsHashOf(TERMS)).toBe(expected);
    expect(await termsHashOf({ ...TERMS, rateBps: 1500 })).not.toBe(expected);
  });

  it('accepts a document whose hash is the loan’s and refuses another', async () => {
    const hash = await termsHashOf(TERMS);
    expect(await documentMatchesLoan({ termsHash: hash }, TERMS)).toBe(true);
    expect(await documentMatchesLoan({ termsHash: hash }, { ...TERMS, amount: 1_000_001 })).toBe(false);
  });

  it('writes a single payment with its maturity and day base', () => {
    const single: HashedTerms = {
      ...TERMS,
      product: 'BONO14',
      method: 'UNICO',
      termMonths: null,
      customInstalments: [],
      maturityOn: '2027-07-14',
      dayBase: 365
    };
    const text = canonicalTerms(single);
    expect(text).toContain('"dayBase":365');
    expect(text).toContain('"maturityOn":"2027-07-14"');
    expect(text).toContain('"overrides":[]');
    expect(text).toContain('"termMonths":null');
  });
});

describe('quotePatch (UC-ASO-041)', () => {
  const BEFORE: QuoteValues = {
    amount: 1_000_000,
    disbursedOn: '2027-01-15',
    termMonths: 24,
    method: 'VENCIDA',
    fee: null,
    policy: 'TARIFARIO',
    vehicleNote: '',
    maturity: '',
    dayBase: null,
    purpose: 'Compra'
  };

  it('sends nothing when nothing changed, and only what changed otherwise', () => {
    expect(quotePatch(BEFORE, { ...BEFORE }, false)).toEqual({});
    expect(quotePatch(BEFORE, { ...BEFORE, amount: 1_010_000, termMonths: 36 }, false)).toEqual({ amount: 1_010_000, termMonths: 36 });
    expect(quotePatch(BEFORE, { ...BEFORE, purpose: ' Compra ' }, false)).toEqual({});
  });

  it('sends the fee with the variable plan only, and clears it when the method leaves it', () => {
    expect(quotePatch(BEFORE, { ...BEFORE, method: 'PLAN_VARIABLE', fee: 70_000 }, false)).toEqual({
      method: 'PLAN_VARIABLE',
      fee: 70_000
    });
    const variable = { ...BEFORE, method: 'PLAN_VARIABLE', fee: 70_000 };
    expect(quotePatch(variable, { ...variable, method: 'VENCIDA' }, false)).toEqual({ method: 'VENCIDA', fee: null });
  });

  it('keeps the vehicle note with the vehicle policy and clears it with the tariff', () => {
    expect(quotePatch(BEFORE, { ...BEFORE, policy: 'VEHICULO', vehicleNote: 'Placa de prueba' }, false)).toEqual({
      policy: 'VEHICULO',
      vehicleNote: 'Placa de prueba'
    });
    const vehicle = { ...BEFORE, policy: 'VEHICULO', vehicleNote: 'Placa de prueba' };
    expect(quotePatch(vehicle, { ...vehicle, policy: 'TARIFARIO' }, false)).toEqual({ policy: 'TARIFARIO', vehicleNote: null });
  });

  it('takes the maturity and day base of a single payment and never its term', () => {
    const single = { ...BEFORE, termMonths: null, method: 'UNICO', maturity: '2027-07-14', dayBase: 365 };
    expect(quotePatch(single, { ...single, maturity: '2027-06-30', dayBase: 360, termMonths: 5 }, true)).toEqual({
      maturity: '2027-06-30',
      dayBase: 360
    });
  });
});

describe('small helpers', () => {
  it('counts whole days between two dates', () => {
    expect(daysBetween('2027-01-01', '2027-01-31')).toBe(30);
    expect(daysBetween('2027-06-01', '2027-07-14')).toBe(43);
  });

  it('shows a detail’s scalar values and leaves nested ones out', () => {
    expect(detailText({ folio: 'SC-2026-000001', amount: 100, nested: { a: 1 }, none: null })).toBe('folio: SC-2026-000001 · amount: 100');
    expect(detailText(null)).toBe('');
  });
});

describe('progressOf (the four stages)', () => {
  const states = (loan: Parameters<typeof progressOf>[0]) => progressOf(loan).map((item) => item.state);

  it('marks the stages before the status done and the stage it is in current', () => {
    expect(states({ status: 'COTIZACION' })).toEqual(['current', 'pending', 'pending', 'pending']);
    expect(states({ status: 'EN_APROBACION' })).toEqual(['done', 'current', 'pending', 'pending']);
    expect(states({ status: 'APROBADO' })).toEqual(['done', 'done', 'current', 'pending']);
    expect(states({ status: 'EN_LIBERACION' })).toEqual(['done', 'done', 'current', 'pending']);
    expect(states({ status: 'AUTORIZADO' })).toEqual(['done', 'done', 'done', 'current']);
    expect(states({ status: 'VIGENTE' })).toEqual(['done', 'done', 'done', 'done']);
  });

  it('ends a rejected loan at the stage that refused it', () => {
    expect(states({ status: 'RECHAZADO', analysisResult: 'DESFAVORABLE' })).toEqual(['rejected', 'pending', 'pending', 'pending']);
    expect(states({ status: 'RECHAZADO', analysisResult: 'FAVORABLE' })).toEqual(['done', 'rejected', 'pending', 'pending']);
    expect(states({ status: 'RECHAZADO', analysisResult: 'FAVORABLE', approvedBy: 'someone' })).toEqual([
      'done',
      'done',
      'rejected',
      'pending'
    ]);
  });

  it('gives a discarded quote no progress', () => {
    expect(states({ status: 'DESCARTADO' })).toEqual(['pending', 'pending', 'pending', 'pending']);
  });
});

describe('the decision and the signatures on a loan (UC-ASO-045, UC-ASO-050, UC-ASO-051)', () => {
  it('offers the credit decision by the route: the Junta decides above the limit', () => {
    const manager = only('association_credit.approve');
    const board = only('association_credit.approve', 'association_credit.approve_unlimited');
    const unlimited = only('association_credit.approve_unlimited');
    expect(loanActions({ status: 'EN_APROBACION', route: 'GERENCIA' }, manager).has('APPROVE_CREDIT')).toBe(true);
    expect(loanActions({ status: 'EN_APROBACION', route: 'JUNTA' }, manager).has('APPROVE_CREDIT')).toBe(false);
    expect(loanActions({ status: 'EN_APROBACION', route: 'JUNTA' }, board).has('REJECT_CREDIT')).toBe(true);
    // The Junta may approve below the limit too (provisional, UC-ASO-045).
    expect(loanActions({ status: 'EN_APROBACION', route: 'GERENCIA' }, unlimited).has('APPROVE_CREDIT')).toBe(true);
    expect(loanActions({ status: 'EN_APROBACION', route: 'GERENCIA' }, only('association_loan.read')).has('APPROVE_CREDIT')).toBe(false);
    expect(loanActions({ status: 'APROBADO' }, everything).has('APPROVE_CREDIT')).toBe(false);
  });

  it('offers the signature for a seat not signed yet, and the rejection to any seat holder, only in release', () => {
    const president = only('association_release.sign_presidency');
    expect(loanActions({ status: 'EN_LIBERACION', signatures: [] }, president).has('SIGN_RELEASE')).toBe(true);
    expect(loanActions({ status: 'EN_LIBERACION', signatures: [{ seat: 'PRESIDENCIA' }] }, president).has('SIGN_RELEASE')).toBe(false);
    expect(loanActions({ status: 'EN_LIBERACION', signatures: [{ seat: 'PRESIDENCIA' }] }, president).has('REJECT_RELEASE')).toBe(true);
    expect(loanActions({ status: 'EN_LIBERACION', signatures: [] }, only('association_loan.read')).has('REJECT_RELEASE')).toBe(false);
    expect(loanActions({ status: 'AUTORIZADO' }, everything).has('SIGN_RELEASE')).toBe(false);
  });

  it('lists the seats a person holds that have not signed, in the seats order', () => {
    const admin = everything;
    expect(freeSeats([], admin)).toEqual(['PRESIDENCIA', 'VICEPRESIDENCIA', 'TESORERIA']);
    expect(freeSeats([{ seat: 'PRESIDENCIA' }], admin)).toEqual(['VICEPRESIDENCIA', 'TESORERIA']);
    expect(freeSeats(null, only('association_release.sign_treasury'))).toEqual(['TESORERIA']);
    expect(freeSeats([], nothing)).toEqual([]);
  });
});
