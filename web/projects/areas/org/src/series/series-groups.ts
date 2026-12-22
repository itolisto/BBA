/**
 * Series de numeración, grouped by the module that takes the number (UC-NUM-001, UX-65): the codes of the catalogue (BR-NUM-001) and the
 * heading each sits under. A type the list does not name falls into "Otros", so a new type is never lost from the page.
 */
export const SERIES_GROUPS: readonly { readonly id: string; readonly types: readonly string[] }[] = [
  { id: 'entries', types: ['AJ', 'AP', 'BAJ', 'CI', 'CO', 'DEP', 'DI', 'EG', 'IN', 'PL', 'RV', 'TB', 'VE'] },
  { id: 'purchasing', types: ['AEM', 'ANT', 'CMP', 'GAS', 'IMP', 'NCC', 'OC', 'PAG', 'PRV', 'PSA', 'RAN', 'REG', 'SAT'] },
  { id: 'sales', types: ['CAJ', 'CLI', 'COT', 'FM', 'NCV', 'NDV', 'NRC', 'REC', 'RF', 'VTA'] },
  { id: 'inventory', types: ['AJI', 'INI', 'MP', 'TRA'] },
  { id: 'assets', types: ['AF', 'MAF'] },
  { id: 'payroll', types: ['EMP', 'EXP', 'FI', 'LOT', 'MOV', 'NOM', 'PCS'] },
  { id: 'association', types: ['AH', 'ASO', 'CB', 'CT', 'DS', 'EX', 'PG', 'PR', 'RH', 'SC', 'SD'] }
];

export interface SeriesRow {
  readonly type: string;
  readonly lastNumber?: string | null;
  readonly lastValue: number;
}

export interface SeriesSection<T extends SeriesRow = SeriesRow> {
  readonly id: string;
  readonly rows: readonly T[];
}

const strip = (text: string): string =>
  text
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();

/**
 * The rows under their module's heading, in the order of [SERIES_GROUPS]; [name] gives a type's Spanish name, which the search matches
 * together with the code and the last number (accents and case ignored). A heading with no row left is dropped.
 */
export function groupSeries<T extends SeriesRow>(rows: readonly T[], query: string, name: (type: string) => string): SeriesSection<T>[] {
  const needle = strip(query.trim());
  const matches = (row: T) => needle === '' || strip(`${row.type} ${name(row.type)} ${row.lastNumber ?? ''}`).includes(needle);
  const known = new Set(SERIES_GROUPS.flatMap((group) => group.types));
  const sections = [
    ...SERIES_GROUPS.map((group) => ({ id: group.id, rows: rows.filter((row) => group.types.includes(row.type)) })),
    { id: 'other', rows: rows.filter((row) => !known.has(row.type)) }
  ];
  return sections.map((section) => ({ id: section.id, rows: section.rows.filter(matches) })).filter((section) => section.rows.length > 0);
}
