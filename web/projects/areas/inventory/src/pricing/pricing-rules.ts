import type { AbstractControl, ValidationErrors } from '@angular/forms';
import type { PriceTier } from '@bba/api';

/** A reason of a price change: 5 to 200 characters after trimming, on one line (BR-INV-025, UC-INV-024 E2, UC-INV-025 E2). */
export const REASON_MIN = 5;
export const REASON_MAX = 200;

/** A reason of 5 to 200 characters after trimming (BR-INV-025); the input is one line, so no line break reaches the API. */
export function reasonLength(control: AbstractControl<string>): ValidationErrors | null {
  const length = control.value.trim().length;
  if (length === 0) return null;
  return length < REASON_MIN || length > REASON_MAX
    ? { server: { key: 'inventory.pricing.dialog.reasonLength', params: { min: REASON_MIN, max: REASON_MAX } } }
    : null;
}

/**
 * Whether the user may change a product's prices (UC-INV-024, UC-INV-025): `sale_price.update`, and for a good also
 * `stock_cost.read`, since its price is checked against the cost (BR-INV-026, user decision 2026-12-07). A service has no cost.
 */
export function mayPrice(kind: string, canSet: boolean, costs: boolean): boolean {
  return canSet && (costs || kind === 'SERVICIO');
}

/** The highest price a branch may get, in cents (UC-INV-024 E2). */
export const MAX_UNIT_PRICE = 99_999_999_999;

/** The associate rate's range in basis points (BR-SAL-024, UC-INV-028 E3). */
export const MAX_ASSOCIATE_BP = 5000;

/** The history's filter by branch: every row (null), the base and tier changes (`BASE`) or one branch's id (UC-INV-026). */
export const BASE_SCOPE = 'BASE';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Whether [text] is an id the API accepts in a filter (a malformed one answers `QUERY_PARAM_INVALID`). */
export function isId(text: string | null | undefined): text is string {
  return !!text && UUID.test(text);
}

/** The history's branch filter from the URL: `BASE`, an id, or null for every row. */
export function scopeOf(text: string | null | undefined): string | null {
  return text === BASE_SCOPE || isId(text) ? text! : null;
}

/** A real `YYYY-MM-DD` day from the URL, or null (the API refuses any other text). */
export function isoDay(text: string | null | undefined): string | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text ?? '');
  if (!match) return null;
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])];
  if (month < 1 || month > 12 || day < 1) return null;
  return day <= new Date(Date.UTC(year, month, 0)).getUTCDate() ? text! : null;
}

/**
 * A percentage typed by a person ("7.5", "7,5", "7.50 %", "12") as basis points (750), or null when it is not a number with at
 * most two decimals. Integer arithmetic on the digits: no floating point (ADR-0005).
 */
export function parsePercent(text: string): number | null {
  const clean = text.trim().replace(/\s*%$/, '').replace(',', '.');
  const match = /^(\d{1,3})(?:\.(\d{1,2}))?$/.exec(clean);
  if (!match) return null;
  const fraction = (match[2] ?? '').padEnd(2, '0');
  return Number(match[1]) * 100 + Number(fraction);
}

/** Basis points as the percentage a person reads and types back: 750 → "7.5", 500 → "5", 1579 → "15.79", -250 → "-2.5". */
export function percentText(bp: number): string {
  const sign = bp < 0 ? '-' : '';
  const abs = Math.abs(Math.trunc(bp));
  const whole = Math.floor(abs / 100);
  const fraction = String(abs % 100)
    .padStart(2, '0')
    .replace(/0+$/, '');
  return `${sign}${whole}${fraction === '' ? '' : `.${fraction}`}`;
}

/** Basis points shown as a percentage: "7.5 %"; null reads "—". */
export function formatPercent(bp: number | null | undefined): string {
  return bp === null || bp === undefined ? '—' : `${percentText(bp)} %`;
}

/** One branch of an `INV_PRICE_BELOW_COST` refusal (BR-INV-026); the cost and the net are null without `stock_cost.read`. */
export interface BelowCostRow {
  readonly branch: string;
  readonly unitPrice: number | null;
  readonly averageCost: number | null;
  readonly netPrice: number | null;
}

const centsOrNull = (value: unknown): number | null => (typeof value === 'number' && Number.isFinite(value) ? value : null);

/** The branches of an `INV_PRICE_BELOW_COST` refusal's `params.branches`, read defensively (ERROR_CODES.md). */
export function belowCostRows(params: Readonly<Record<string, unknown>>): BelowCostRow[] {
  const branches = params['branches'];
  if (!Array.isArray(branches)) return [];
  return branches
    .filter((row): row is Record<string, unknown> => typeof row === 'object' && row !== null)
    .map((row) => ({
      branch: typeof row['branch'] === 'string' ? row['branch'] : String(row['branch'] ?? ''),
      unitPrice: centsOrNull(row['unitPrice']),
      averageCost: centsOrNull(row['averageCost']),
      netPrice: centsOrNull(row['netPrice'])
    }));
}

/** The highest margin a price may be asked for, in basis points (BR-INV-040: 0 to 9 999). */
export const MAX_MARGIN_BP = 9999;

/**
 * BR-INV-040's price for a margin on a cost, as the server computes it: ceil(cost × (10 000 + IVA) ÷ (10 000 − margin)), in
 * integer cents (ADR-0005). The screen shows it before saving; the server's answer is the price saved. Null without an IVA rate,
 * a cost or a margin in range.
 */
export function marginPrice(cost: number | null | undefined, marginBp: number | null, vatBp: number | null | undefined): number | null {
  if (cost === null || cost === undefined || cost < 1 || marginBp === null || vatBp === null || vatBp === undefined) return null;
  if (marginBp < 0 || marginBp > MAX_MARGIN_BP) return null;
  const numerator = cost * (10000 + vatBp);
  const denominator = 10000 - marginBp;
  return Math.floor((numerator + denominator - 1) / denominator);
}

/** A margin light's tone (BR-INV-027): red is danger, yellow a warning, green a success. */
export function lightTone(light: string | null | undefined): 'danger' | 'warning' | 'success' | 'neutral' {
  return light === 'RED' ? 'danger' : light === 'YELLOW' ? 'warning' : light === 'GREEN' ? 'success' : 'neutral';
}

/** A history row's prices in ascending quantity, the base (from 0) first. */
export function sortedTiers(tiers: readonly PriceTier[]): PriceTier[] {
  return [...tiers].sort((a, b) => a.fromQuantity - b.fromQuantity);
}

/** a ÷ b rounded half up, for non-negative integers (BR-SAL-005's rounding of a price net of IVA). */
function halfUp(a: number, b: number): number {
  return Math.floor((2 * a + b) / (2 * b));
}

/** A price with IVA, in cents, net of IVA at a rate in basis points: round half up(price × 10 000 ÷ (10 000 + rate)), as the API's. */
export function netOfVat(price: number, vatBp: number): number {
  return halfUp(price * 10000, 10000 + vatBp);
}

export interface BreakEven {
  /** Cents: the price net of IVA. */
  readonly netPrice: number;
  /** Cents per unit: the net price less the variable cost; at or below 0 nothing covers the fixed costs. */
  readonly contribution: number;
  /** Units to sell to cover the fixed costs, ceil(fixed ÷ contribution); null when the contribution is 0 or less. */
  readonly units: number | null;
  /** Cents: the sales, with IVA, at those units (units × price); null without units. */
  readonly sales: number | null;
}

/**
 * The break-even sheet ("Cédula de fijación", N-3d, web only: nothing stored): from the period's fixed costs, the variable cost per
 * unit and a price with IVA, all in integer cents, the contribution per unit and the units that cover the fixed costs (V231
 * L25280-25288, L25363-25364). Null for an input not given or out of range.
 */
export function breakEven(fixed: number | null, variable: number | null, price: number | null, vatBp: number | null): BreakEven | null {
  if (fixed === null || variable === null || price === null || vatBp === null) return null;
  if (fixed < 0 || variable < 0 || price <= 0 || vatBp < 0) return null;
  const netPrice = netOfVat(price, vatBp);
  const contribution = netPrice - variable;
  if (contribution <= 0) return { netPrice, contribution, units: null, sales: null };
  const units = Math.ceil(fixed / contribution);
  return { netPrice, contribution, units, sales: units * price };
}

/** BR-REP-025: the net sales that would have covered [cost] at a target margin, ceil(cost × 10 000 ÷ (10 000 − target)); null without one. */
export function targetNet(cost: number, targetBp: number | null): number | null {
  if (targetBp === null || targetBp < 0 || targetBp >= 10000 || cost < 0) return null;
  const rest = 10000 - targetBp;
  return Math.floor((cost * 10000 + rest - 1) / rest);
}

/** The tone of a class of BR-REP-026 on screen. */
export function abcTone(abc: string): 'success' | 'info' | 'neutral' | 'warning' | 'danger' {
  switch (abc) {
    case 'A':
      return 'success';
    case 'B':
      return 'info';
    case 'SIN_COSTO':
      return 'warning';
    case 'PERDIDA':
      return 'danger';
    default:
      return 'neutral';
  }
}
