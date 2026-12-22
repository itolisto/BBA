/** The account-code prefix each named row of the income statement takes (BR-FIN-017); a group not listed takes what no other claims. */
const PREFIXES: Readonly<Record<string, string>> = {
  GOODS_SALES: '41101',
  SERVICE_INCOME: '41102',
  PRODUCT_COSTS: '51101',
  SERVICE_COSTS: '51102',
  OPERATING_612: '612'
};

interface Coded {
  readonly code: string;
}
interface Grouped<R extends Coded> {
  readonly rows: readonly R[];
  readonly groups?: readonly { readonly key: string }[] | null;
}

/** The accounts of the section that belong to the named row [key] (REP-04: each named row is followed by its own accounts). */
export function rowsOfGroup<R extends Coded>(section: Grouped<R>, key: string): R[] {
  const prefix = PREFIXES[key];
  if (prefix) return section.rows.filter((row) => row.code.startsWith(prefix));
  const claimed = new Set((section.groups ?? []).map((group) => PREFIXES[group.key]).filter((value): value is string => !!value));
  return section.rows.filter((row) => ![...claimed].some((own) => row.code.startsWith(own)));
}

/** The accounts of a section that has no named row to sit under: all of them when the section has no named rows. */
export function looseRows<R extends Coded>(section: Grouped<R>): R[] {
  return (section.groups ?? []).length === 0 ? [...section.rows] : [];
}
