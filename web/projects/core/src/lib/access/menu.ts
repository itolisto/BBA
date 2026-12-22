/**
 * One entry of the side menu. Each area declares its own entries in `<area>.menu.ts` (data only, alias `@bba/<area>/menu`), so a
 * new screen never edits a shell file (web/CLAUDE.md, "Workspace layout"). The shell shows an entry only when the user has its
 * permission.
 */
export interface MenuEntry {
  /** Stable id, also used by the e2e tests. */
  readonly id: string;
  /** Translation key of the label. */
  readonly label: string;
  /** Material Symbols name (design-system skill, components.md "Icons"). */
  readonly icon: string;
  /** The path only; a query the entry opens the screen with goes in [query]. */
  readonly route: string;
  /**
   * The query string the entry opens its route with (`{ tipo: 'regions' }`), for two entries of one screen that differ only in it
   * ("Resultado por región" and "Resultado por línea de negocio"). Among such entries the one whose query the URL matches is active.
   */
  readonly query?: Readonly<Record<string, string>>;
  readonly permission: string;
  /**
   * More paths that belong to this entry for the rail's current-page mark when no entry of their own lists them and a shorter route
   * would otherwise claim them (`/ventas/estado-de-cuenta`, a page of "Cuentas por cobrar", sits under "Facturas de venta"'s `/ventas`).
   * Never a link: the entry still opens [route].
   */
  readonly alsoRoutes?: readonly string[];
  /**
   * The rail group this entry sits in when the shell's rail catalogue (`web/src/app/shell/rail.ts`) does not list its id yet: a screen
   * V231 has no slot for names its group here, so shipping it never edits a shell file. An id the catalogue lists (every V231 entry,
   * built or "Próximamente") is placed there and this field is ignored.
   */
  readonly group?: RailGroupId;
  /** More permissions the entry needs besides [permission], all of them (the counter: `sale.create` with `cash.operate`). */
  readonly alsoRequires?: readonly string[];
  /**
   * Other permissions that open the entry instead of [permission], any one of them (slice 20c: "Asistencia y novedades" for human
   * resources, `payroll.attendance`, or the operations head, `payroll.validate`). `alsoRequires` still applies to all.
   */
  readonly anyOf?: readonly string[];
  /**
   * Words a person may type to find the entry besides its label (UX-3, SHELL-02): the page's own title when it differs from the label,
   * the tabs and sections it holds, acronyms (FEL, IVA, POS) and common synonyms. A translation key (the shell's, `web.menu.keywords.*`)
   * whose text lists the terms separated by commas. Never shown: only the rail's search reads it, ignoring case and accents.
   */
  readonly keywords?: string;
}

/** The ids of the rail's 17 groups (V270's menu in V270's order, ADR-0028, and V338's "Atención al asociado" after Nóminas, amendment 1): the one list `MenuEntry.group` and the shell's catalogue are typed with. */
export const RAIL_GROUP_IDS = [
  'dashboards',
  'finance',
  'budgets',
  'payables',
  'purchases',
  'sales',
  'receivables',
  'treasury',
  'inventory',
  'pricing',
  'assets',
  'payroll',
  'associates',
  'integrations',
  'reports',
  'audit',
  'settings'
] as const;
export type RailGroupId = (typeof RAIL_GROUP_IDS)[number];

/** An area's entries and the translation namespace that holds their labels (the shell loads it at start, so the menu has its texts). */
export interface MenuGroup {
  readonly id: string;
  readonly namespace: string;
  readonly entries: readonly MenuEntry[];
}

/** A rail entry the user may open. */
export interface RailLink {
  readonly kind: 'link';
  readonly id: string;
  readonly label: string;
  readonly icon: string;
  readonly route: string;
  readonly query?: Readonly<Record<string, string>>;
  /** More paths that mark this entry as the current page (`MenuEntry.alsoRoutes`). */
  readonly alsoRoutes?: readonly string[];
  /** Translation keys of more words the search matches besides the label: the entry's `keywords`, and the area's own label when the rail shows its own. Each text lists terms separated by commas. */
  readonly keywords?: readonly string[];
  /** A count shown beside the entry (UX-4: the work waiting on "Por atender"); absent or 0 shows nothing. */
  readonly badge?: number;
}

/** A rail entry for a screen that is not built yet: shown greyed out with "Próximamente", never a link. */
export interface RailSoon {
  readonly kind: 'soon';
  readonly id: string;
  readonly label: string;
  readonly icon: string;
}

/** A heading inside a group's panel (ADR-0028: "Preparación" and "Después de la aprobación" in Presupuestos); never an entry. */
export interface RailHeading {
  readonly kind: 'heading';
  readonly id: string;
  /** Translation key of the heading's text. */
  readonly label: string;
}

/**
 * A disclosure entry of a group's panel (ADR-0028 amendment 1, V338's "Proceso de grabación de nóminas"): it has no screen of its
 * own, and its entries open in a second panel beside the first. One level only: a submenu never holds a submenu.
 */
export interface RailSubmenu {
  readonly kind: 'submenu';
  readonly id: string;
  /** Translation key of the trigger's text. */
  readonly label: string;
  readonly icon: string;
  /** Translation key of the second panel's title. */
  readonly title: string;
  /** Translation key of the second panel's back control (without the "‹"). */
  readonly back: string;
  readonly entries: readonly (RailLink | RailSoon)[];
}

/** One group of the rail (ADR-0028): its header in the rail and its entries in the side panel the header opens. */
export interface RailGroup {
  readonly id: RailGroupId;
  readonly label: string;
  readonly icon: string;
  readonly entries: readonly (RailLink | RailSoon | RailHeading | RailSubmenu)[];
}
