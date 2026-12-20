import type { LoanProductResponse, LoanSimulationRequest, RatesResponse } from '@bba/api';
import { parseMoney } from '@bba/ui';
import { parsePercent } from '../members/member-rules';

/** The four products, in the order the products endpoint lists them (UC-ASO-032, BR-ASO-011). */
export const LOAN_PRODUCTS = ['FINANCIAMIENTO', 'EXTRAFINANCIAMIENTO', 'BONO14', 'AGUINALDO'] as const;
export type LoanProduct = (typeof LOAN_PRODUCTS)[number];

/** The four methods an instalment product takes, then the single payment's (V338's `modeName`; UC-ASO-030). */
export const INSTALMENT_METHODS = ['ANTICIPADA', 'VENCIDA', 'CAPITAL_UNIFORME', 'PLAN_VARIABLE'] as const;
export type LoanMethod = (typeof INSTALMENT_METHODS)[number] | 'UNICO';

/** The rate policies (BR-ASO-012). */
export const LOAN_POLICIES = ['TARIFARIO', 'VEHICULO', 'LIBRE'] as const;
export type LoanPolicy = (typeof LOAN_POLICIES)[number];

/** The single payments' day bases (UC-ASO-030). */
export const DAY_BASES = ['365', '360'] as const;

/** The cap of a vehicle note (UC-ASO-030). */
export const VEHICLE_NOTE_MAX = 300;

/** Amounts, in cents, where a band ends (BR-ASO-011): up to Q100,000.00, then up to Q101,000.00, then above. */
export const BAND_TOP_CENTS = 10_000_000;
export const MIDDLE_BAND_TOP_CENTS = 10_100_000;

export type LoanBand = 'HASTA_100K' | 'TRAMO_100K_101K' | 'MAYOR_101K' | 'VEHICULO';

/** The terms of the glossary, in V338's order; their texts are `association.simulator.glossary.<id>.term` and `.meaning`. */
export const GLOSSARY_TERMS = ['capital', 'interest', 'annuity', 'ordinary', 'advance', 'pv', 'fv', 'variable', 'single'] as const;

export const isSinglePayment = (product: LoanProductResponse | undefined): boolean => product?.repayment === 'SINGLE_PAYMENT';

/** The product of [code] in [products], or undefined while they load. */
export const productOf = (products: readonly LoanProductResponse[], code: string | null): LoanProductResponse | undefined =>
  products.find((product) => product.product === code);

/** The term bounds in months of an instalment product, or null for a single payment or an unknown one. */
export function termRange(product: LoanProductResponse | undefined): { readonly min: number; readonly max: number } | null {
  if (!product || product.minTermMonths == null || product.maxTermMonths == null) return null;
  return { min: product.minTermMonths, max: product.maxTermMonths };
}

/** The months a single payment may be disbursed in, as the product states them; empty for an instalment product. */
export const seasonOf = (product: LoanProductResponse | undefined): readonly number[] => product?.seasonMonths ?? [];

/**
 * The band the amount falls in under the policy (BR-ASO-011, BR-ASO-012): `VEHICULO` is the vehicle band whatever the amount,
 * `LIBRE` has none, `TARIFARIO` follows the amount. The server decides; this only chooses which rate to show beforehand.
 */
export function bandOf(policy: LoanPolicy, amount: number | null): LoanBand | null {
  if (policy === 'LIBRE') return null;
  if (policy === 'VEHICULO') return 'VEHICULO';
  if (amount === null || amount <= 0) return null;
  if (amount <= BAND_TOP_CENTS) return 'HASTA_100K';
  return amount <= MIDDLE_BAND_TOP_CENTS ? 'TRAMO_100K_101K' : 'MAYOR_101K';
}

/** What the rate hint under the form says (UC-ASO-030, step 4): the rate in force, none yet, or a free rate. */
export type RateHint =
  | { readonly kind: 'FREE'; readonly bps: number | null }
  | { readonly kind: 'RATE'; readonly band: LoanBand; readonly bps: number }
  | { readonly kind: 'UNDEFINED'; readonly band: LoanBand }
  | { readonly kind: 'NONE' };

/** The hint for [band] in the rates read at the disbursement date: `NONE` while the amount or the rates are not known. */
export function rateHint(policy: LoanPolicy, band: LoanBand | null, rates: RatesResponse | null, freeBps: number | null): RateHint {
  if (policy === 'LIBRE') return { kind: 'FREE', bps: freeBps };
  if (!band || !rates) return { kind: 'NONE' };
  const found = rates.bands.find((item) => item.band === band);
  if (!found) return { kind: 'NONE' };
  return found.rateBps == null ? { kind: 'UNDEFINED', band } : { kind: 'RATE', band, bps: found.rateBps };
}

const ISO = /^(\d{4})-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/;

/** An ISO date within the years the server accepts (2000 to 2100). */
export function isSimulationDate(text: string): boolean {
  const match = ISO.exec(text);
  if (!match) return false;
  const year = Number(match[1]);
  return year >= 2000 && year <= 2100;
}

/** A whole number of months from [text]: digits only (no sign, no decimals); otherwise null. Empty text is undefined. */
export function parseTerm(text: string): number | null | undefined {
  const value = text.trim();
  if (value === '') return undefined;
  return /^\d{1,3}$/.test(value) ? Number(value) : null;
}

/** What the form holds, as typed. */
export interface SimulatorValues {
  readonly product: string | null;
  readonly amount: number | null;
  readonly disbursedOn: string;
  readonly term: string;
  readonly method: string | null;
  readonly fee: number | null;
  readonly policy: string | null;
  readonly vehicleNote: string;
  readonly freeRate: string;
  readonly maturity: string;
  readonly dayBase: string | null;
}

/** The form's fields a refusal names, with the `ui.validation` key that tells why. */
export type RequestErrors = Partial<Record<keyof SimulatorValues, 'required' | 'pattern' | 'min' | 'max'>>;

export type BuiltRequest =
  { readonly ok: true; readonly body: LoanSimulationRequest } | { readonly ok: false; readonly errors: RequestErrors };

/**
 * The simulation's body from the form (UC-ASO-030): only the fields the product, the method and the policy take (the server refuses
 * the others), money in cents, a rate in basis points. [overrides] are the instalments the user changed (BR-ASO-013), for an
 * instalment product only. The bounds of the term and of the season stay the server's (`ASO_TERM_OUT_OF_RANGE`,
 * `ASO_SEASON_INVALID`); this checks the shape so that nothing malformed is sent.
 */
export function buildRequest(
  values: SimulatorValues,
  products: readonly LoanProductResponse[],
  overrides: ReadonlyMap<number, number> = new Map()
): BuiltRequest {
  const errors: { -readonly [K in keyof RequestErrors]: RequestErrors[K] } = {};
  const product = productOf(products, values.product);
  const policy = (LOAN_POLICIES as readonly string[]).includes(values.policy ?? '') ? (values.policy as LoanPolicy) : null;
  if (!product) errors.product = 'required';
  if (!policy) errors.policy = 'required';
  if (values.amount === null || values.amount <= 0) errors.amount = 'required';
  if (values.disbursedOn === '') errors.disbursedOn = 'required';
  else if (!isSimulationDate(values.disbursedOn)) errors.disbursedOn = 'pattern';

  const single = isSinglePayment(product);
  const method = values.method;
  let termMonths: number | undefined;
  if (product && !single) {
    const term = parseTerm(values.term);
    if (term === undefined) errors.term = 'required';
    else if (term === null || term < 1) errors.term = 'pattern';
    else termMonths = term;
    if (!method || !(INSTALMENT_METHODS as readonly string[]).includes(method)) errors.method = 'required';
    if (method === 'PLAN_VARIABLE' && (values.fee === null || values.fee <= 0)) errors.fee = 'required';
  }
  if (product && single) {
    if (values.maturity !== '' && !ISO.test(values.maturity)) errors.maturity = 'pattern';
    if (values.dayBase !== null && !(DAY_BASES as readonly string[]).includes(values.dayBase)) errors.dayBase = 'pattern';
  }
  let freeRateBps: number | undefined;
  if (policy === 'VEHICULO' && values.vehicleNote.trim() === '') errors.vehicleNote = 'required';
  if (policy === 'LIBRE') {
    const rate = parsePercent(values.freeRate);
    if (rate === undefined) errors.freeRate = 'required';
    else if (rate === null || rate > 10_000) errors.freeRate = 'pattern';
    else freeRateBps = rate;
  }
  if (Object.keys(errors).length > 0 || !product || !policy || values.amount === null) return { ok: false, errors };

  const body: LoanSimulationRequest = {
    product: product.product,
    amount: values.amount,
    disbursedOn: values.disbursedOn,
    policy,
    ...(policy === 'VEHICULO' ? { vehicleNote: values.vehicleNote.trim().slice(0, VEHICLE_NOTE_MAX) } : {}),
    ...(policy === 'LIBRE' ? { freeRateBps } : {})
  };
  if (single) {
    return {
      ok: true,
      body: {
        ...body,
        method: 'UNICO',
        ...(values.maturity !== '' ? { maturity: values.maturity } : {}),
        // The contract's enum is the integers 360 and 365; the generator types them as their texts.
        dayBase: (values.dayBase === '360' ? 360 : 365) as unknown as '360' | '365'
      }
    };
  }
  const custom = [...overrides.entries()]
    .filter(([number]) => termMonths !== undefined && number >= 1 && number < termMonths)
    .sort(([a], [b]) => a - b)
    .map(([number, payment]) => ({ number, payment }));
  return {
    ok: true,
    body: {
      ...body,
      termMonths,
      method: method as LoanSimulationRequest['method'],
      ...(method === 'PLAN_VARIABLE' ? { fee: values.fee! } : {}),
      ...(custom.length > 0 ? { customInstalments: custom } : {})
    }
  };
}

/** Whether [text] is an amount a payment cell takes: parsed to cents, above zero. */
export function parsePayment(text: string): number | null {
  const cents = parseMoney(text);
  return typeof cents === 'number' && cents > 0 ? cents : null;
}

/** `{month, day}` of a default maturity as `DD/MM`, the way a day is shown (es-GT). */
export function dayMonthText(maturity: { readonly month: number; readonly day: number } | null | undefined): string {
  return maturity ? `${String(maturity.day).padStart(2, '0')}/${String(maturity.month).padStart(2, '0')}` : '';
}

/** A body as one comparable text, whatever the order of its keys: whether the plan on screen still answers the form. */
export function canonical(body: LoanSimulationRequest): string {
  return JSON.stringify(Object.entries(body).sort(([a], [b]) => a.localeCompare(b)));
}
