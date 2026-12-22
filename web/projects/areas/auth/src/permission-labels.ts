import { ACTIONS, RESOURCES } from './permission-groups';

/**
 * The verbs whose label already holds its object ("Solicitar y autorizar movimientos", "Ver cuentas bancarias", "Firmar por la
 * Presidencia"): "verb + resource" would read twice, so the resource follows in brackets.
 */
const COMPLETE_ACTIONS: ReadonlySet<string> = new Set([
  'move',
  'bank_read',
  'employee',
  'attendance',
  'payment_control',
  'lookup',
  'sign_presidency',
  'sign_treasury',
  'sign_vice_presidency'
]);

const KNOWN_RESOURCES: ReadonlySet<string> = new Set(RESOURCES);
const KNOWN_ACTIONS: ReadonlySet<string> = new Set(ACTIONS);

/** A noun label in the middle of a sentence: its first letter in lower case, unless the first word is an acronym ("DTE recibidos (SAT)"). */
export function lowerFirst(label: string): string {
  const first = label.split(/[\s(]/, 1)[0];
  return first.length > 1 && first === first.toUpperCase() ? label : label.charAt(0).toLowerCase() + label.slice(1);
}

/** What translating a permission needs: the two label lookups, so the unit test can run without the translate service. */
export interface LabelLookup {
  readonly resource: (code: string) => string;
  readonly action: (code: string) => string;
}

/**
 * A permission as people read it, "Verbo + recurso" ("Aprobar ajustes de inventario", UX-6, AUTH-02): the verb first, the resource's
 * name in lower case after it. A verb that already holds its object takes the resource in brackets. Returns `null` when either part
 * has no label, and the screen shows the code on a page that may show codes, or the group's own words elsewhere.
 */
export function permissionPhrase(code: string, lookup: LabelLookup): string | null {
  const dot = code.indexOf('.');
  if (dot < 0) return null;
  const resource = code.slice(0, dot);
  const action = code.slice(dot + 1);
  if (!KNOWN_RESOURCES.has(resource) || !KNOWN_ACTIONS.has(action)) return null;
  const noun = lowerFirst(lookup.resource(resource));
  return COMPLETE_ACTIONS.has(action) ? `${lookup.action(action)} (${noun})` : `${lookup.action(action)} ${noun}`;
}
