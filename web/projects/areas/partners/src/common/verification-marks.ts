/**
 * A verification mark and the fields whose change clears it on the API (BR-SUP-009 for suppliers, BR-CLI-011 for customers):
 * the mark clears unless the same change marks it again, and marking it again is a sensitive change (it restarts approval).
 */
export interface MarkRule {
  readonly mark: string;
  readonly clearedBy: readonly string[];
}

/**
 * The marks [diff] clears: a mark that is on in [stored] while the change touches a field it verified. The dialogs switch such a
 * mark off when the change first touches one of its fields, so the form shows what will be saved.
 */
export function clearedMarks(
  rules: readonly MarkRule[],
  diff: Readonly<Record<string, unknown>>,
  stored: Readonly<Record<string, unknown>>
): string[] {
  return rules.filter((rule) => stored[rule.mark] === true && rule.clearedBy.some((field) => field in diff)).map((rule) => rule.mark);
}

/**
 * [diff] (the fields that differ from the stored partner) with each mark the change clears sent as `true` when the form holds it
 * on: the person marked it again in the same change. Without it the API would clear the mark, since an unchanged mark is not sent.
 */
export function withMarksAgain(
  rules: readonly MarkRule[],
  diff: Readonly<Record<string, unknown>>,
  stored: Readonly<Record<string, unknown>>,
  form: Readonly<Record<string, unknown>>
): Record<string, unknown> {
  const out: Record<string, unknown> = { ...diff };
  for (const mark of clearedMarks(rules, diff, stored)) if (form[mark] === true) out[mark] = true;
  return out;
}
