/**
 * Text typed in an amount field, as integer cents (ADR-0005): no float anywhere, so `0.29` is 29 and never 28.999…
 * Accepts digits with an optional thousands comma and up to two decimals after a point (`125`, `125.5`, `1,234.56`, `.5`).
 * Anything else (a minus sign, letters, three decimals, a comma in the wrong place) is not an amount: `null`.
 * An empty text is `0`'s absence, `undefined`, which the field treats as "nothing typed".
 * With [allowNegative] (an amount that may be below zero, such as a budget cell, BR-REP-014) one leading minus sign is read: `-1,234.50`.
 */
export function parseMoney(text: string, allowNegative = false): number | null | undefined {
  let value = text.trim().replace(/^Q\s*/i, '');
  let negative = false;
  if (allowNegative && value.startsWith('-')) {
    negative = true;
    value = value.slice(1).trim();
  }
  if (value === '') return negative ? null : undefined;
  const match = /^(\d{1,3}(?:,\d{3})+|\d+)?(?:\.(\d{1,2}))?$/.exec(value);
  if (!match || (match[1] === undefined && match[2] === undefined)) return null;
  const whole = Number((match[1] ?? '0').replace(/,/g, ''));
  const fraction = Number((match[2] ?? '0').padEnd(2, '0'));
  const cents = whole * 100 + fraction;
  if (!Number.isSafeInteger(cents)) return null;
  return negative && cents !== 0 ? -cents : cents;
}
