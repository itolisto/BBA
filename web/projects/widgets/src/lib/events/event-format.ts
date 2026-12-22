import { formatAmount, formatDate, formatInstant, formatQuantity } from '@bba/ui';
import { type EventFieldDef, UUID_SHAPE, fieldDef } from './event-fields';

/**
 * The part of a translation service the formatter needs. `has` tells whether a key exists, so a code the catalogue lacks is shown as
 * stored and never goes through `text` (a raw-code fallback calls no translation, UX-6).
 */
export interface EventTranslator {
  has(key: string): boolean;
  text(key: string, params?: Record<string, unknown>): string;
}

export interface EventOptions {
  /** A screen's own wording: `widgets.event.context.<context>.<action>` wins over `widgets.event.action.<action>`. */
  readonly context?: string;
  /** A person's name from the id, when the caller has it (a members list, the response's `actor`); null when it does not. */
  readonly people?: (id: string) => string | null;
  /** A field the catalogue does not name: left out (`omit`, the default) or shown under its stored name (`raw`: the audit log). */
  readonly unknownFields?: 'omit' | 'raw';
}

/** An action's Spanish name, or the stored code when the catalogue lacks it (`known: false`). */
export interface EventLabel {
  readonly text: string;
  readonly known: boolean;
}

export interface EventRow {
  readonly field: string;
  readonly label: string;
  readonly value: string;
  /** False when the field's name is not in the catalogue (shown as stored, only with `unknownFields: 'raw'`). */
  readonly known: boolean;
}

export interface ChangeRow {
  readonly field: string;
  readonly label: string;
  readonly before: string;
  readonly after: string;
  readonly known: boolean;
}

export interface DescribedEvent {
  readonly label: string;
  readonly known: boolean;
  readonly rows: readonly EventRow[];
}

const EMPTY = '—';
const ISO_DAY = /^\d{4}-\d{2}-\d{2}$/;
const ISO_MONTH = /^\d{4}-\d{2}$/;
const ISO_INSTANT = /^\d{4}-\d{2}-\d{2}T/;

/** The action's Spanish name; a code the catalogue lacks is returned as stored, with no translation. */
export function eventLabel(t: EventTranslator, action: string, context?: string): EventLabel {
  const keys = [...(context ? [`widgets.event.context.${context}.${action}`] : []), `widgets.event.action.${action}`];
  const key = keys.find((candidate) => t.has(candidate));
  return key ? { text: t.text(key), known: true } : { text: action, known: false };
}

/** The Spanish name of a field (a screen's own wording first, `widgets.event.contextField.<context>.<field>`), or null when the catalogue lacks it. */
export function fieldLabel(t: EventTranslator, field: string, context?: string): string | null {
  const key = [...(context ? [`widgets.event.contextField.${context}.${field}`] : []), `widgets.event.field.${field}`].find((candidate) =>
    t.has(candidate)
  );
  return key ? t.text(key) : null;
}

const percent = (basisPoints: number): string => {
  const sign = basisPoints < 0 ? '-' : '';
  const absolute = Math.abs(basisPoints);
  return `${sign}${Math.floor(absolute / 100)}.${String(absolute % 100).padStart(2, '0')} %`;
};

function enumText(t: EventTranslator, field: string, def: EventFieldDef, value: string): string {
  const key = `widgets.event.enum.${def.group ?? field}.${value}`;
  return t.has(key) ? t.text(key) : value;
}

/** The person a payload field names: the caller's lookup by id, else the name the payload carries beside it (`<field>Name`). */
function personName(field: string, id: string, payload: Record<string, unknown>, options: EventOptions): string | null {
  const base = field.replace(/Ids?$/, '');
  for (const sibling of [`${field}Name`, `${base}Name`, base]) {
    const value = payload[sibling];
    if (typeof value === 'string' && value.trim() && !UUID_SHAPE.test(value) && sibling !== field) return value;
  }
  return options.people?.(id) ?? null;
}

/**
 * One value as a person reads it, or null when it must not be shown: an id nobody can name, a field kept hidden, an object (a payload
 * is never printed). `payload` is the object the value came from, for the person's name beside an id. A missing value is `''` and a
 * null one `—`.
 */
export function formatEventValue(
  t: EventTranslator,
  field: string,
  value: unknown,
  payload: Record<string, unknown> = {},
  options: EventOptions = {}
): string | null {
  if (value === undefined) return '';
  if (value === null) return EMPTY;
  // The fields an update changed: the names of the fields the catalogue knows, "Monto, Plazo".
  if (field === 'fields' && Array.isArray(value) && value.every((name) => typeof name === 'string')) {
    const names = (value as string[]).map((name) => fieldLabel(t, name, options.context)).filter((name): name is string => name !== null);
    return names.length > 0 ? names.join(', ') : null;
  }
  if (Array.isArray(value))
    return t.text(value.length === 1 ? 'widgets.event.value.item' : 'widgets.event.value.items', { count: value.length });
  if (typeof value === 'object') return null;
  const def = fieldDef(field);
  if (def.kind === 'hidden') return null;
  if (typeof value === 'string' && UUID_SHAPE.test(value) && def.kind !== 'code') {
    return def.kind === 'person' || options.people ? personName(field, value, payload, options) : null;
  }
  if (def.kind === 'person') return typeof value === 'string' ? value : null;
  if (typeof value === 'boolean') return t.text(value ? 'widgets.event.value.yes' : 'widgets.event.value.no');
  switch (def.kind) {
    case 'money':
      return typeof value === 'number' ? formatAmount(value) : String(value);
    case 'quantity':
      return typeof value === 'number' ? formatQuantity(value) : String(value);
    case 'percent':
      return typeof value === 'number' ? percent(value) : String(value);
    case 'date':
      return typeof value === 'string' && ISO_DAY.test(value) ? formatDate(value) : String(value);
    case 'instant':
      return typeof value === 'string' && (ISO_INSTANT.test(value) || ISO_DAY.test(value)) ? formatInstant(value) : String(value);
    case 'month':
      return typeof value === 'string' && ISO_MONTH.test(value) ? `${value.slice(5)}/${value.slice(0, 4)}` : String(value);
    case 'boolean':
      return value === 'true' || value === 'false'
        ? t.text(value === 'true' ? 'widgets.event.value.yes' : 'widgets.event.value.no')
        : String(value);
    case 'enum':
      return typeof value === 'string' ? enumText(t, field, def, value) : String(value);
    default:
      return String(value);
  }
}

/**
 * Whether a field's row stays: a key that has a sibling without its `Id` (`profileId` beside `profile`) is the id of what the sibling
 * already names, and an id is shown only through a person's name.
 */
function keeps(field: string, payload: Record<string, unknown>): boolean {
  return !(/Id$/.test(field) && field.slice(0, -2) in payload && fieldDef(field).kind !== 'person');
}

/** The rows of a payload, in its order: each field's Spanish name and formatted value; nothing for what cannot be shown. */
export function describePayload(
  t: EventTranslator,
  payload: Record<string, unknown> | null | undefined,
  options: EventOptions = {}
): EventRow[] {
  const rows: EventRow[] = [];
  const source = payload ?? {};
  for (const [field, value] of Object.entries(source)) {
    if (value === null || value === undefined || !keeps(field, source)) continue;
    const label = fieldLabel(t, field, options.context);
    if (label === null && options.unknownFields !== 'raw') continue;
    const text = formatEventValue(t, field, value, source, options);
    if (text === null) continue;
    rows.push({ field, label: label ?? field, value: text, known: label !== null });
  }
  return rows;
}

/** An event: its label and its payload's rows. */
export function describeEvent(
  t: EventTranslator,
  event: { readonly action: string; readonly payload?: Record<string, unknown> | null },
  options: EventOptions = {}
): DescribedEvent {
  const label = eventLabel(t, event.action, options.context);
  return { label: label.text, known: label.known, rows: describePayload(t, event.payload, options) };
}

const asObject = (value: unknown): Record<string, unknown> =>
  value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : {};

/**
 * The rows of "Campo, Antes, Después" (UC-AUD-002 step 5): every field of either side in the order they first appear, formatted by the
 * field's kind; a field with the same text on both sides is left out (an event may carry what names its record on both), and so is
 * one that cannot be shown on either side (an id).
 */
export function describeChange(t: EventTranslator, before: unknown, after: unknown, options: EventOptions = {}): ChangeRow[] {
  const b = asObject(before);
  const a = asObject(after);
  const rows: ChangeRow[] = [];
  for (const field of new Set([...Object.keys(b), ...Object.keys(a)])) {
    if (!keeps(field, { ...b, ...a })) continue;
    const label = fieldLabel(t, field, options.context);
    if (label === null && options.unknownFields !== 'raw') continue;
    const was = formatEventValue(t, field, b[field], b, options);
    const now = formatEventValue(t, field, a[field], a, options);
    if (was === null && now === null) continue;
    if (field in b && field in a && was === now) continue;
    rows.push({ field, label: label ?? field, before: was ?? EMPTY, after: now ?? EMPTY, known: label !== null });
  }
  return rows;
}
