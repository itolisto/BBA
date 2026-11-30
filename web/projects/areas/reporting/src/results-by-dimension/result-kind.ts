/** The kinds of dimension a result can be read by (UC-REP-002), in the API's form and the order the picker offers them. */
export const RESULT_KINDS = ['regions', 'branches', 'cost-centers', 'business-lines', 'projects'] as const;

export type ResultKind = (typeof RESULT_KINDS)[number];

/** The kind the screen opens with when the URL names none ("Resultado por región", UC-REP-002 step 1). */
export const DEFAULT_KIND: ResultKind = 'regions';

/** The kind of the URL (`?tipo=business-lines`), or the default when it is missing or not one the API takes. */
export function resultKind(tipo: string | undefined): ResultKind {
  return (RESULT_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as ResultKind) : DEFAULT_KIND;
}
