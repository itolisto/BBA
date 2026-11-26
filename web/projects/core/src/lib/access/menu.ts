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
  readonly route: string;
  readonly permission: string;
  /** More permissions the entry needs besides [permission], all of them (the counter: `sale.create` with `cash.operate`). */
  readonly alsoRequires?: readonly string[];
}

/** An area's group of entries: the group heading and the entries under it, in order. */
export interface MenuGroup {
  readonly id: string;
  /** The translation namespace that holds the labels; the shell loads it at start so the menu has its texts. */
  readonly namespace: string;
  readonly label: string;
  readonly entries: readonly MenuEntry[];
}
