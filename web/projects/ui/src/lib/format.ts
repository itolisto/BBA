/**
 * The one place numbers are formatted for the screen (design-system skill: no `toFixed`, no browser-locale pipes). es-GT always.
 * formatMoney (integer cents) and formatQuantity (integer thousandths, ADR-0005) arrive with the first screen that shows them.
 */
const COUNT = new Intl.NumberFormat('es-GT', { maximumFractionDigits: 0 });

/** A whole number of things, such as the accounts in a drawer: "1,250". */
export function formatCount(value: number): string {
  return COUNT.format(value);
}
