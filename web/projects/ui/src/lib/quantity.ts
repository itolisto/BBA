/** The largest quantity a line or a movement accepts, in thousandths (UseCase-INV.md, "Quantities"). */
export const MAX_QUANTITY = 999_999_999_999;

/**
 * A quantity typed by a person ("12", "12.5", "0.250") as integer thousandths (ADR-0005), or null when it is not a non-negative
 * number with at most three decimals. Text arithmetic only, no float: "0.1" is exactly 100. Promoted from the inventory area when
 * the purchase order needed it too (web/CLAUDE.md, "Workspace layout").
 */
export function parseQuantity(text: string): number | null {
  const match = /^(\d{1,12})(?:\.(\d{1,3}))?$/.exec(text.trim().replace(/,/g, ''));
  if (!match) return null;
  return Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0'));
}

/** Thousandths as text a person can edit again ("12.5", "1250"): no grouping, only the decimals it has. */
export function quantityText(thousandths: number): string {
  const whole = Math.floor(thousandths / 1000);
  const fraction = String(thousandths % 1000)
    .padStart(3, '0')
    .replace(/0+$/, '');
  return fraction ? `${whole}.${fraction}` : String(whole);
}
