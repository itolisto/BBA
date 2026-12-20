import type { LoanProductResponse, RatesResponse } from '@bba/api';
import {
  type SimulatorValues,
  bandOf,
  buildRequest,
  canonical,
  dayMonthText,
  isSimulationDate,
  parsePayment,
  parseTerm,
  rateHint,
  termRange
} from './loan-rules';

// The products as UC-ASO-032 lists them.
const PRODUCTS: LoanProductResponse[] = [
  {
    product: 'FINANCIAMIENTO',
    repayment: 'INSTALMENTS',
    minTermMonths: 13,
    maxTermMonths: 60,
    methods: ['ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE']
  },
  {
    product: 'EXTRAFINANCIAMIENTO',
    repayment: 'INSTALMENTS',
    minTermMonths: 1,
    maxTermMonths: 12,
    methods: ['ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE']
  },
  {
    product: 'BONO14',
    repayment: 'SINGLE_PAYMENT',
    methods: ['UNICO'],
    seasonMonths: [12, 1, 2, 3, 4, 5, 6],
    defaultMaturity: { month: 7, day: 14 },
    dayBases: [365, 360]
  },
  {
    product: 'AGUINALDO',
    repayment: 'SINGLE_PAYMENT',
    methods: ['UNICO'],
    seasonMonths: [7, 8, 9, 10, 11],
    defaultMaturity: { month: 12, day: 15 },
    dayBases: [365, 360]
  }
] as LoanProductResponse[];

const base: SimulatorValues = {
  product: 'FINANCIAMIENTO',
  amount: 1_000_000,
  disbursedOn: '2026-06-01',
  term: '24',
  method: 'VENCIDA',
  fee: null,
  policy: 'TARIFARIO',
  vehicleNote: '',
  freeRate: '',
  maturity: '',
  dayBase: '365'
};

describe('term ranges per product', () => {
  it('reads the bounds of an instalment product and none for a single payment', () => {
    expect(termRange(PRODUCTS[0])).toEqual({ min: 13, max: 60 });
    expect(termRange(PRODUCTS[1])).toEqual({ min: 1, max: 12 });
    expect(termRange(PRODUCTS[2])).toBeNull();
    expect(termRange(undefined)).toBeNull();
  });
});

describe('parsing what is typed', () => {
  it('reads a term as whole months only', () => {
    expect(parseTerm('24')).toBe(24);
    expect(parseTerm(' 6 ')).toBe(6);
    expect(parseTerm('')).toBeUndefined();
    expect(parseTerm('2.5')).toBeNull();
    expect(parseTerm('-3')).toBeNull();
    expect(parseTerm('abc')).toBeNull();
  });

  it('reads a payment as cents above zero, with no float step', () => {
    expect(parsePayment('1,234.56')).toBe(123_456);
    expect(parsePayment('0.29')).toBe(29);
    expect(parsePayment('0')).toBeNull();
    expect(parsePayment('')).toBeNull();
    expect(parsePayment('-5')).toBeNull();
  });

  it('accepts a date only inside the years the server takes', () => {
    expect(isSimulationDate('2026-06-01')).toBe(true);
    expect(isSimulationDate('1999-12-31')).toBe(false);
    expect(isSimulationDate('2101-01-01')).toBe(false);
    expect(isSimulationDate('2026-13-01')).toBe(false);
    expect(isSimulationDate('')).toBe(false);
  });

  it('shows a default maturity as day and month', () => {
    expect(dayMonthText({ month: 7, day: 14 })).toBe('14/07');
    expect(dayMonthText(null)).toBe('');
  });
});

describe('the band and the rate hint', () => {
  it('follows the amount at the edges of the bands, the vehicle band and none for a free rate', () => {
    expect(bandOf('TARIFARIO', 10_000_000)).toBe('HASTA_100K');
    expect(bandOf('TARIFARIO', 10_000_001)).toBe('TRAMO_100K_101K');
    expect(bandOf('TARIFARIO', 10_100_000)).toBe('TRAMO_100K_101K');
    expect(bandOf('TARIFARIO', 10_100_001)).toBe('MAYOR_101K');
    expect(bandOf('VEHICULO', 100)).toBe('VEHICULO');
    expect(bandOf('LIBRE', 100)).toBeNull();
    expect(bandOf('TARIFARIO', null)).toBeNull();
  });

  const rates = {
    date: '2026-06-01',
    history: [],
    bands: [
      { band: 'HASTA_100K', rateBps: 1450, formalisable: true },
      { band: 'TRAMO_100K_101K', rateBps: null, formalisable: false }
    ]
  } as unknown as RatesResponse;

  it('says the rate in force, none yet, or a free rate', () => {
    expect(rateHint('TARIFARIO', 'HASTA_100K', rates, null)).toEqual({ kind: 'RATE', band: 'HASTA_100K', bps: 1450 });
    expect(rateHint('TARIFARIO', 'TRAMO_100K_101K', rates, null)).toEqual({ kind: 'UNDEFINED', band: 'TRAMO_100K_101K' });
    expect(rateHint('LIBRE', null, rates, 1200)).toEqual({ kind: 'FREE', bps: 1200 });
    expect(rateHint('TARIFARIO', 'MAYOR_101K', rates, null)).toEqual({ kind: 'NONE' });
    expect(rateHint('TARIFARIO', 'HASTA_100K', null, null)).toEqual({ kind: 'NONE' });
  });
});

describe('the request from the form', () => {
  it('builds an instalment plan with only the fields its product and method take', () => {
    const built = buildRequest(base, PRODUCTS);
    expect(built).toEqual({
      ok: true,
      body: {
        product: 'FINANCIAMIENTO',
        amount: 1_000_000,
        disbursedOn: '2026-06-01',
        policy: 'TARIFARIO',
        termMonths: 24,
        method: 'VENCIDA'
      }
    });
  });

  it('adds the fee of a payment plan and the overrides, sorted and only below the last instalment', () => {
    const built = buildRequest(
      { ...base, method: 'PLAN_VARIABLE', fee: 50_000, term: '3' },
      PRODUCTS,
      new Map([
        [2, 60_000],
        [1, 55_000],
        [3, 99_000]
      ])
    );
    expect(built.ok && built.body.fee).toBe(50_000);
    expect(built.ok && built.body.customInstalments).toEqual([
      { number: 1, payment: 55_000 },
      { number: 2, payment: 60_000 }
    ]);
  });

  it('asks for the fee of a payment plan, the note of a vehicle loan and the rate of a free one', () => {
    expect(buildRequest({ ...base, method: 'PLAN_VARIABLE' }, PRODUCTS)).toEqual({ ok: false, errors: { fee: 'required' } });
    expect(buildRequest({ ...base, policy: 'VEHICULO', vehicleNote: '  ' }, PRODUCTS)).toEqual({
      ok: false,
      errors: { vehicleNote: 'required' }
    });
    expect(buildRequest({ ...base, policy: 'LIBRE' }, PRODUCTS)).toEqual({ ok: false, errors: { freeRate: 'required' } });
    expect(buildRequest({ ...base, policy: 'LIBRE', freeRate: '120' }, PRODUCTS)).toEqual({ ok: false, errors: { freeRate: 'pattern' } });
  });

  it('converts a free rate to basis points and sends a trimmed vehicle note', () => {
    const free = buildRequest({ ...base, policy: 'LIBRE', freeRate: '12,5' }, PRODUCTS);
    expect(free.ok && free.body.freeRateBps).toBe(1250);
    const vehicle = buildRequest({ ...base, policy: 'VEHICULO', vehicleNote: ' Pickup 2026 ' }, PRODUCTS);
    expect(vehicle.ok && vehicle.body.vehicleNote).toBe('Pickup 2026');
    expect(vehicle.ok && 'freeRateBps' in vehicle.body).toBe(false);
  });

  it('builds a single payment with the unique method, the day base and no term, fee or overrides', () => {
    const built = buildRequest(
      {
        ...base,
        product: 'BONO14',
        disbursedOn: '2026-12-10',
        dayBase: '360',
        maturity: '2027-07-14',
        method: 'VENCIDA',
        fee: 5,
        term: '12'
      },
      PRODUCTS,
      new Map([[1, 100]])
    );
    expect(built).toEqual({
      ok: true,
      body: {
        product: 'BONO14',
        amount: 1_000_000,
        disbursedOn: '2026-12-10',
        policy: 'TARIFARIO',
        method: 'UNICO',
        maturity: '2027-07-14',
        dayBase: 360
      }
    });
    const defaults = buildRequest({ ...base, product: 'AGUINALDO', disbursedOn: '2026-08-01', maturity: '' }, PRODUCTS);
    expect(defaults.ok && defaults.body.maturity).toBeUndefined();
    expect(defaults.ok && defaults.body.dayBase).toBe(365);
  });

  it('refuses an amount of zero, a missing date and a term that is not whole months', () => {
    expect(buildRequest({ ...base, amount: null, disbursedOn: '', term: '2.5' }, PRODUCTS)).toEqual({
      ok: false,
      errors: { amount: 'required', disbursedOn: 'required', term: 'pattern' }
    });
    expect(buildRequest({ ...base, amount: 0 }, PRODUCTS)).toEqual({ ok: false, errors: { amount: 'required' } });
  });
});

describe('the plan on screen against the form', () => {
  it('compares bodies whatever the order of their keys', () => {
    const a = buildRequest(base, PRODUCTS);
    const b = buildRequest({ ...base, amount: 1_000_001 }, PRODUCTS);
    if (!a.ok || !b.ok) throw new Error('built');
    expect(canonical(a.body)).toBe(canonical({ ...a.body, method: a.body.method }));
    expect(canonical({ method: 'VENCIDA', product: 'FINANCIAMIENTO' } as never)).toBe(
      canonical({ product: 'FINANCIAMIENTO', method: 'VENCIDA' } as never)
    );
    expect(canonical(a.body)).not.toBe(canonical(b.body));
  });
});
