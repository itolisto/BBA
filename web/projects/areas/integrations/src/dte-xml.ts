import type { DteLineRequest, DteRowRequest } from '@bba/api';
import { XmlError, allNamed, childrenNamed, firstNamed, parseXmlDocument, plainDecimal } from '@bba/ui';
import { type DteField, type Header, type PreviewRow, type RowIssue, cleanName, normaliseNit, readRows, rowRequest } from './dte-csv';

/**
 * UC-INT-002 as revised by slice 17-rest: a FEL DTE's XML read in the browser, one DTE per file, into the same preview row as a CSV
 * row (its fields checked by `readRows`, so a row the API would refuse is marked the same way) plus the receiver's NIT and the
 * lines. Its tags are named once, in [FEL_TAGS], and matched by local name (any prefix); the names wait for a real XML (B-004),
 * and confirming them changes only that table. Amounts become cents and quantities thousandths from their decimal text, rounded
 * half up, never through a float. Pure functions.
 */

/** The FEL tags and attributes read (V231 `parseXml70`, L22098); a value is an attribute of its element or a child's text. */
export const FEL_TAGS = {
  root: 'GTDocumento',
  general: 'DatosGenerales',
  type: 'Tipo',
  issued: 'FechaHoraEmision',
  currency: 'CodigoMoneda',
  issuer: 'Emisor',
  issuerNit: 'NITEmisor',
  issuerName: 'NombreEmisor',
  receiver: 'Receptor',
  receiverId: 'IDReceptor',
  item: 'Item',
  kind: 'BienOServicio',
  quantity: 'Cantidad',
  unit: 'UnidadMedida',
  description: 'Descripcion',
  lineTotal: 'Total',
  tax: 'Impuesto',
  taxName: 'NombreCorto',
  taxAmount: 'MontoImpuesto',
  grandTotal: 'GranTotal',
  authorization: 'NumeroAutorizacion',
  series: 'Serie',
  number: 'Numero'
} as const;

/** The tax names that are the DTE's IVA and its IDP (compared upper-cased); any other tax is the line's `otherTax`. */
const VAT_NAMES = new Set(['IVA']);
const IDP_NAMES = new Set(['IDP', 'PETROLEO']);

/** The limits of decision 7 (2026-12-10). */
export const MAX_XML_FILES = 200;
export const MAX_XML_BYTES = 2 * 1024 * 1024;
export const MAX_XML_LINES = 200;
export const MAX_LOAD_LINES = 2000;
/** The lines' totals may differ from the DTE's total by at most one cent (BR-INT-009). */
export const LINES_TOLERANCE = 1;
const DESCRIPTION_LENGTH = 500;
const UNIT_LENGTH = 40;
const MAX_QUANTITY = 999_999_999_999;
const MAX_LINE_TOTAL = 1_000_000_000_000;

/** What is wrong with an XML file as a whole, beside the fields' own issues (`RowIssue`). */
export type XmlIssue =
  'XML_DECLARATIONS' | 'XML_NOT_FEL' | 'XML_RECEIVER' | 'XML_NO_LINES' | 'XML_LINE' | 'XML_TOO_MANY_LINES' | 'XML_LINES_MISMATCH';

export const XML_ISSUES: readonly XmlIssue[] = [
  'XML_DECLARATIONS',
  'XML_NOT_FEL',
  'XML_RECEIVER',
  'XML_NO_LINES',
  'XML_LINE',
  'XML_TOO_MANY_LINES',
  'XML_LINES_MISMATCH'
];

/** A preview row read from an XML file: its file's name, the receiver's NIT (null when the XML names no receiver) and its lines. */
export interface XmlPreviewRow extends Omit<PreviewRow, 'issues'> {
  readonly file: string;
  readonly receiverNit: string | null;
  readonly lines: readonly DteLineRequest[];
  readonly issues: readonly (RowIssue | XmlIssue)[];
}

/** An amount's cents from its decimal text (`1120.50`, `12.857142`), rounded half up; undefined when it is not a number. */
export function xmlCents(text: string): number | undefined {
  return scaled(text, 2);
}

/** A quantity's thousandths from its decimal text, rounded half up; undefined when it is not a number. */
export function xmlThousandths(text: string): number | undefined {
  return scaled(text, 3);
}

function scaled(text: string, places: number): number | undefined {
  const plain = plainDecimal(text.trim(), places);
  if (plain === undefined) return undefined;
  const [whole, fraction = ''] = plain.replace('-', '').split('.');
  const value = Number(whole) * 10 ** places + Number(fraction.padEnd(places, '0'));
  if (!Number.isSafeInteger(value)) return undefined;
  return plain.startsWith('-') && value !== 0 ? -value : value;
}

/** A FEL value: the attribute [name] of [element], else the text of its first child named so, trimmed; '' when neither. */
function valueOf(element: Element | null, name: string): string {
  if (!element) return '';
  const attribute = element.getAttribute(name);
  if (attribute !== null) return attribute.trim();
  return (childrenNamed(element, name)[0]?.textContent ?? '').trim();
}

/** The fields `readRows` checks, at fixed columns, so an XML row is checked exactly as a CSV row is. */
const XML_FIELDS: readonly DteField[] = [
  'issuerNit',
  'issuerName',
  'dteType',
  'series',
  'number',
  'authorization',
  'issueDate',
  'satStatus',
  'currency',
  'total',
  'vat',
  'idp'
];
const XML_HEADER: Header = { index: -1, columns: new Map(XML_FIELDS.map((field, column) => [field, { column, name: field }])) };

/** A line as the API takes it, or null when its quantity, its total, its description or a tax is not one (`XML_LINE`). */
function lineOf(item: Element): DteLineRequest | null {
  const kind = valueOf(item, FEL_TAGS.kind).toUpperCase();
  const quantity = xmlThousandths(valueOf(item, FEL_TAGS.quantity));
  const total = xmlCents(valueOf(item, FEL_TAGS.lineTotal));
  const description = cleanName(valueOf(item, FEL_TAGS.description)).slice(0, DESCRIPTION_LENGTH);
  const unit = cleanName(valueOf(item, FEL_TAGS.unit)).replace(/\t/g, ' ').slice(0, UNIT_LENGTH);
  if (kind !== 'B' && kind !== 'S') return null;
  if (quantity === undefined || quantity < 1 || quantity > MAX_QUANTITY) return null;
  if (total === undefined || total < 0 || total > MAX_LINE_TOTAL) return null;
  if (description === '') return null;
  let vat = 0;
  let idp = 0;
  let otherTax = 0;
  for (const tax of allNamed(item, FEL_TAGS.tax)) {
    const amount = xmlCents(valueOf(tax, FEL_TAGS.taxAmount));
    if (amount === undefined || amount < 0) return null;
    const name = valueOf(tax, FEL_TAGS.taxName).toUpperCase();
    if (VAT_NAMES.has(name)) vat += amount;
    else if (IDP_NAMES.has(name)) idp += amount;
    else otherTax += amount;
  }
  if (vat > total || idp > total || otherTax > total) return null;
  return { description, ...(unit ? { unit } : {}), kind, quantity, total, vat, idp, otherTax };
}

/** A row that is only its file's problem: shown marked, never sent. */
function refused(file: string, position: number, issue: XmlIssue): XmlPreviewRow {
  return {
    row: position,
    file,
    issuerNit: '',
    issuerName: '',
    dteType: '',
    series: '',
    number: '',
    authorization: null,
    issueDate: null,
    satStatus: null,
    currency: 'GTQ',
    total: null,
    vat: null,
    idp: null,
    receiverNit: null,
    lines: [],
    issues: [issue]
  };
}

/**
 * One FEL XML file as a preview row ([position] from 1, the file's place in the load): a `DOCTYPE` or `ENTITY` refused
 * (`XML_DECLARATIONS`, "XML con declaraciones no admitidas."), a root other than `GTDocumento` refused (`XML_NOT_FEL`); otherwise
 * its fields as a CSV row's (state `VIGENTE`: a certified DTE's XML), its IVA and IDP the sums of its lines', and its lines, marked
 * when there are none, more than 200, one that is not a line, or when they do not add to the total within one cent. A receiver
 * that is not a NIT (`CF`, a CUI, a foreign id) is marked `XML_RECEIVER`: such a DTE was not issued to the company, and the API
 * takes only a NIT to check (Claude's choice 2026-12-10; a NIT other than the company's is sent and flagged by the analysis).
 */
export function readDteXml(text: string, file: string, position: number, today: string): XmlPreviewRow {
  let document: Document;
  try {
    document = parseXmlDocument(text);
  } catch (error) {
    return refused(file, position, error instanceof XmlError && error.problem === 'DOCTYPE' ? 'XML_DECLARATIONS' : 'XML_NOT_FEL');
  }
  if (document.documentElement.localName !== FEL_TAGS.root) return refused(file, position, 'XML_NOT_FEL');
  const general = firstNamed(document, FEL_TAGS.general);
  const issuer = firstNamed(document, FEL_TAGS.issuer);
  const authorization = firstNamed(document, FEL_TAGS.authorization);
  const items = allNamed(document, FEL_TAGS.item);
  const lines = items.map(lineOf);
  const good = lines.filter((line): line is DteLineRequest => line !== null);
  const vat = good.reduce((sum, line) => sum + (line.vat ?? 0), 0);
  const idp = good.reduce((sum, line) => sum + (line.idp ?? 0), 0);
  const totalText = (firstNamed(document, FEL_TAGS.grandTotal)?.textContent ?? '').trim();
  const total = xmlCents(totalText);
  const cells: Record<DteField, string> = {
    issuerNit: valueOf(issuer, FEL_TAGS.issuerNit),
    issuerName: valueOf(issuer, FEL_TAGS.issuerName),
    dteType: valueOf(general, FEL_TAGS.type),
    series: authorization?.getAttribute(FEL_TAGS.series)?.trim() ?? '',
    number: authorization?.getAttribute(FEL_TAGS.number)?.trim() ?? '',
    authorization: (authorization?.textContent ?? '').trim(),
    issueDate: valueOf(general, FEL_TAGS.issued),
    satStatus: 'Vigente',
    currency: valueOf(general, FEL_TAGS.currency),
    total: total === undefined ? totalText : centsText(total),
    vat: good.length === items.length ? centsText(vat) : '',
    idp: good.length === items.length && idp > 0 ? centsText(idp) : ''
  };
  const [checked] = readRows([[], XML_FIELDS.map((field) => cells[field])], { ...XML_HEADER, index: 0 }, '.', today);
  const issues: (RowIssue | XmlIssue)[] = [...checked.issues];
  if (items.length === 0) issues.push('XML_NO_LINES');
  else if (items.length > MAX_XML_LINES) issues.push('XML_TOO_MANY_LINES');
  else if (good.length < items.length) issues.push('XML_LINE');
  else if (checked.total !== null && Math.abs(good.reduce((sum, line) => sum + line.total, 0) - checked.total) > LINES_TOLERANCE)
    issues.push('XML_LINES_MISMATCH');
  const receiverId = valueOf(firstNamed(document, FEL_TAGS.receiver), FEL_TAGS.receiverId);
  const receiverNit = receiverId === '' ? null : normaliseNit(receiverId);
  if (receiverId !== '' && receiverNit === null) issues.push('XML_RECEIVER');
  return { ...checked, row: position, file, receiverNit, lines: good, issues };
}

/** Cents as the decimal text `readRows` reads with `.` as the separator. */
function centsText(cents: number): string {
  return `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
}

/** An XML row as the API takes it: the row's fields, its receiver's NIT when it has one, and its lines. */
export function xmlRowRequest(row: XmlPreviewRow): DteRowRequest {
  return {
    ...rowRequest({ ...row, issues: [] }),
    ...(row.receiverNit ? { receiverNit: row.receiverNit } : {}),
    lines: row.lines.map((line) => ({ ...line }))
  };
}

/** The lines a load carries (E2: at most 2 000). */
export function lineCountOf(rows: readonly Pick<XmlPreviewRow, 'lines'>[]): number {
  return rows.reduce((sum, row) => sum + row.lines.length, 0);
}

/** The batch's file name for an XML load (UC-INT-002 as revised): the first file's, followed by "+ N más". */
export function xmlLoadName(names: readonly string[]): string {
  return names.length > 1 ? `${names[0]} + ${names.length - 1} más` : (names[0] ?? 'DTE.xml');
}

/** True for a name that ends like an XML file. */
export function isXmlName(name: string): boolean {
  return name.toLowerCase().endsWith('.xml');
}
