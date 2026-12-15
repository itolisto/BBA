import { allNamed, childrenNamed, firstNamed, parseXmlDocument } from './xml';

/**
 * An XLSX workbook read in the browser into the rows of its first sheet, as text (the user's decision 2 of 2026-12-10: an in-house
 * reader, no dependency). The file is a ZIP: its central directory is read, each part it needs is inflated with the browser's own
 * `DecompressionStream('deflate-raw')`, and its XML parsed with `parseXmlDocument` (no document type, no entity). A cell becomes the
 * text the import's readers take: a shared or inline string as written, a number as its plain decimal text (never through a float's
 * printing), a date cell (a date number format) as `YYYY-MM-DD`, a boolean as `TRUE` or `FALSE`. A legacy XLS (a compound file) is
 * refused by its signature. Pure functions; nothing is uploaded.
 */

export type XlsxProblem = 'XLS' | 'NOT_XLSX' | 'UNSUPPORTED' | 'TOO_LARGE' | 'NO_SHEET';

/** Why a workbook was refused: a legacy XLS, not a ZIP, a ZIP feature not read (ZIP64, encryption, a method other than deflate), too large, no sheet. */
export class XlsxError extends Error {
  constructor(readonly problem: XlsxProblem) {
    super(problem);
  }
}

/** The bytes the parts of one workbook may inflate to, together: well above a SAT export of 2 000 rows, far below a ZIP bomb's. */
export const MAX_XLSX_INFLATED = 64 * 1024 * 1024;
/** Rows and columns read from the sheet: an import takes 2 000 rows; the rest of a larger sheet is never read. */
export const MAX_XLSX_ROWS = 10_000;
export const MAX_XLSX_COLUMNS = 200;

const XLS_SIGNATURE = [0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1];
const EOCD = 0x06054b50;
const CENTRAL = 0x02014b50;
const LOCAL = 0x04034b50;

/** True when [bytes] start like a legacy Excel file (a compound document), which this reader does not read. */
export function isXls(bytes: Uint8Array): boolean {
  return bytes.length >= XLS_SIGNATURE.length && XLS_SIGNATURE.every((byte, index) => bytes[index] === byte);
}

interface ZipEntry {
  readonly name: string;
  readonly method: number;
  readonly flags: number;
  readonly compressedSize: number;
  readonly size: number;
  readonly offset: number;
}

/** The entries of a ZIP's central directory, by name. */
export function zipEntries(bytes: Uint8Array): Map<string, ZipEntry> {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  // The end of central directory record: 22 bytes plus a comment of at most 65 535.
  let end = -1;
  for (let at = bytes.length - 22; at >= Math.max(0, bytes.length - 22 - 0xffff); at--) {
    if (view.getUint32(at, true) === EOCD) {
      end = at;
      break;
    }
  }
  if (end < 0) throw new XlsxError('NOT_XLSX');
  const count = view.getUint16(end + 10, true);
  const directory = view.getUint32(end + 16, true);
  if (count === 0xffff || directory === 0xffffffff) throw new XlsxError('UNSUPPORTED');
  const entries = new Map<string, ZipEntry>();
  let at = directory;
  const decoder = new TextDecoder('utf-8');
  for (let i = 0; i < count; i++) {
    if (at + 46 > bytes.length || view.getUint32(at, true) !== CENTRAL) throw new XlsxError('NOT_XLSX');
    const nameLength = view.getUint16(at + 28, true);
    const extraLength = view.getUint16(at + 30, true);
    const commentLength = view.getUint16(at + 32, true);
    const entry: ZipEntry = {
      flags: view.getUint16(at + 8, true),
      method: view.getUint16(at + 10, true),
      compressedSize: view.getUint32(at + 20, true),
      size: view.getUint32(at + 24, true),
      offset: view.getUint32(at + 42, true),
      name: decoder.decode(bytes.subarray(at + 46, at + 46 + nameLength))
    };
    entries.set(entry.name, entry);
    at += 46 + nameLength + extraLength + commentLength;
  }
  return entries;
}

/** The inflated bytes of one ZIP entry; [budget] holds what the workbook may still inflate to and is lowered by this entry. */
async function inflate(bytes: Uint8Array, entry: ZipEntry, budget: { left: number }): Promise<Uint8Array> {
  if ((entry.flags & 0x1) !== 0 || entry.compressedSize === 0xffffffff || entry.size === 0xffffffff) throw new XlsxError('UNSUPPORTED');
  if (entry.size > budget.left) throw new XlsxError('TOO_LARGE');
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (entry.offset + 30 > bytes.length || view.getUint32(entry.offset, true) !== LOCAL) throw new XlsxError('NOT_XLSX');
  const start = entry.offset + 30 + view.getUint16(entry.offset + 26, true) + view.getUint16(entry.offset + 28, true);
  if (start + entry.compressedSize > bytes.length) throw new XlsxError('NOT_XLSX');
  const data = bytes.slice(start, start + entry.compressedSize);
  let out: Uint8Array;
  if (entry.method === 0) {
    out = data;
  } else if (entry.method === 8) {
    // Inflated chunk by chunk, stopping past the budget whatever the entry declared (a ZIP bomb lies about its size).
    const stream = new ReadableStream<BufferSource>({
      start(controller) {
        controller.enqueue(data);
        controller.close();
      }
    }).pipeThrough(new DecompressionStream('deflate-raw'));
    const reader = stream.getReader();
    const chunks: Uint8Array[] = [];
    let total = 0;
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        total += value.length;
        if (total > budget.left) {
          await reader.cancel();
          throw new XlsxError('TOO_LARGE');
        }
        chunks.push(value);
      }
    } catch (error) {
      if (error instanceof XlsxError) throw error;
      throw new XlsxError('NOT_XLSX');
    }
    out = new Uint8Array(total);
    let offset = 0;
    for (const chunk of chunks) {
      out.set(chunk, offset);
      offset += chunk.length;
    }
  } else {
    throw new XlsxError('UNSUPPORTED');
  }
  if (out.length > budget.left) throw new XlsxError('TOO_LARGE');
  budget.left -= out.length;
  return out;
}

async function partText(bytes: Uint8Array, entries: Map<string, ZipEntry>, name: string, budget: { left: number }): Promise<string | null> {
  const entry = entries.get(name);
  return entry ? new TextDecoder('utf-8').decode(await inflate(bytes, entry, budget)) : null;
}

/** A part's path resolved against the folder of the part that names it (`worksheets/sheet1.xml` from `xl/workbook.xml`). */
function resolvePart(base: string, target: string): string {
  if (target.startsWith('/')) return target.slice(1);
  const parts = base.split('/').slice(0, -1);
  for (const segment of target.split('/')) {
    if (segment === '..') parts.pop();
    else if (segment !== '.' && segment !== '') parts.push(segment);
  }
  return parts.join('/');
}

/** The built-in number formats that are dates (ECMA-376, 18.8.30). */
const BUILT_IN_DATES = new Set([14, 15, 16, 17, 18, 19, 20, 21, 22, 27, 30, 36, 45, 46, 47, 50, 57]);

/** Whether a custom number format's code is a date's: a day, month or year outside quotes and brackets, and not a duration. */
export function isDateFormat(code: string): boolean {
  const bare = code
    .replace(/"[^"]*"/g, '')
    .replace(/\[[^\]]*\]/g, '')
    .replace(/\\./g, '');
  return /[dmy]/i.test(bare) && !/^[hms:.\s0]*$/i.test(bare);
}

/** The styles' indexes (`s` of a cell) whose number format is a date's. */
function dateStyles(styles: Document | null): Set<number> {
  const dates = new Set<number>();
  if (!styles) return dates;
  const custom = new Map<number, string>();
  for (const format of allNamed(styles, 'numFmt')) {
    custom.set(Number(format.getAttribute('numFmtId')), format.getAttribute('formatCode') ?? '');
  }
  const xfs = firstNamed(styles, 'cellXfs');
  if (!xfs) return dates;
  childrenNamed(xfs, 'xf').forEach((xf, index) => {
    const id = Number(xf.getAttribute('numFmtId') ?? '0');
    const code = custom.get(id);
    if (code !== undefined ? isDateFormat(code) : BUILT_IN_DATES.has(id)) dates.add(index);
  });
  return dates;
}

/**
 * The plain decimal text of a number cell's value (`1120.5`, `-3`, `0.000125` from `1.25E-4`), rounded half up to [places]
 * decimals and without trailing zeros, with no floating point; undefined when the text is not a number.
 */
export function plainDecimal(raw: string, places = 9): string | undefined {
  const match = /^(-?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/.exec(raw.trim());
  if (!match) return undefined;
  const [, sign, whole, fraction = '', exponent = '0'] = match;
  let digits = whole + fraction;
  let point = whole.length + Number(exponent);
  if (point < 0) {
    digits = '0'.repeat(-point) + digits;
    point = 0;
  }
  if (point > digits.length) digits = digits.padEnd(point, '0');
  let integer = BigInt(digits.slice(0, point) || '0');
  let decimals = digits.slice(point);
  if (decimals.length > places) {
    const roundUp = decimals[places] >= '5';
    let kept = BigInt(decimals.slice(0, places) || '0');
    if (roundUp) {
      kept += 1n;
      if (kept.toString().length > places) {
        kept = 0n;
        integer += 1n;
      }
    }
    decimals = places === 0 ? '' : kept.toString().padStart(places, '0');
  }
  decimals = decimals.replace(/0+$/, '');
  const text = decimals === '' ? integer.toString() : `${integer.toString()}.${decimals}`;
  return sign === '-' && /[1-9]/.test(text) ? `-${text}` : text;
}

/** The ISO date of an Excel date serial (whole days; the time of day dropped), in the 1900 or the 1904 system. */
export function serialToIsoDate(serial: number, date1904: boolean): string | undefined {
  if (!Number.isFinite(serial) || serial < (date1904 ? 0 : 1)) return undefined;
  const days = Math.floor(serial);
  // 1900 system: serial 1 is 1900-01-01 and Excel counts a 29 February 1900 that never was (serial 60), so from 61 on day 0 is 1899-12-30.
  const epoch = date1904 ? Date.UTC(1904, 0, 1) : days < 60 ? Date.UTC(1899, 11, 31) : Date.UTC(1899, 11, 30);
  const date = new Date(epoch + days * 86_400_000);
  return date.toISOString().slice(0, 10);
}

/** The zero-based column of a cell reference (`B3` → 1); -1 when it has none. */
export function columnOf(reference: string): number {
  const letters = /^([A-Z]+)\d*$/.exec(reference.toUpperCase())?.[1];
  if (!letters) return -1;
  let column = 0;
  for (const letter of letters) column = column * 26 + (letter.charCodeAt(0) - 64);
  return column - 1;
}

/** The text of a shared or inline string item: its runs' text in order, the phonetic runs left out. */
function stringItemText(item: Element): string {
  return allNamed(item, 't')
    .filter((t) => t.parentElement?.localName !== 'rPh')
    .map((t) => t.textContent ?? '')
    .join('');
}

/**
 * A sheet of a workbook (the first, or the one asked for by name): its rows as text (see the file's note), a missing row or cell as empty, and which cells were
 * numbers (`numeric[row][column]`), whose text uses `.` as its decimal point whatever the file's locale (see [sheetRows]).
 */
export interface XlsxSheet {
  readonly rows: readonly (readonly string[])[];
  readonly numeric: readonly (readonly boolean[])[];
}

/**
 * The rows of [sheet] as a reader of decimal text with [separator] takes them: a number cell's `.` turned into [separator] (`1120.5`
 * → `1120,5`), every other cell as written, so a text-typed amount still follows the separator the person chose.
 */
export function sheetRows(sheet: XlsxSheet, separator: '.' | ','): string[][] {
  return sheet.rows.map((row, r) => row.map((cell, c) => (separator === ',' && sheet.numeric[r]?.[c] ? cell.replace('.', ',') : cell)));
}

/**
 * The first sheet of a workbook (see [XlsxSheet]), or the sheet named [sheetName] (case-sensitive; `NO_SHEET` when the workbook has
 * none of that name): at most [MAX_XLSX_ROWS] rows, its parts inflating to at most [maxInflated] bytes.
 */
export async function readXlsx(bytes: Uint8Array, maxInflated = MAX_XLSX_INFLATED, sheetName?: string): Promise<XlsxSheet> {
  if (isXls(bytes)) throw new XlsxError('XLS');
  const entries = zipEntries(bytes);
  const budget = { left: maxInflated };
  const workbookText = await partText(bytes, entries, 'xl/workbook.xml', budget);
  if (workbookText === null) throw new XlsxError('NOT_XLSX');
  const workbook = parseXmlDocument(workbookText);
  const date1904 = ['1', 'true'].includes(firstNamed(workbook, 'workbookPr')?.getAttribute('date1904') ?? '');
  const sheet =
    sheetName === undefined
      ? firstNamed(workbook, 'sheet')
      : allNamed(workbook, 'sheet').find((item) => item.getAttribute('name') === sheetName);
  if (!sheet) throw new XlsxError('NO_SHEET');
  const relationId =
    sheet.getAttributeNS('http://schemas.openxmlformats.org/officeDocument/2006/relationships', 'id') ?? sheet.getAttribute('r:id');
  const relsText = await partText(bytes, entries, 'xl/_rels/workbook.xml.rels', budget);
  const target = relsText
    ? allNamed(parseXmlDocument(relsText), 'Relationship')
        .find((relation) => relation.getAttribute('Id') === relationId)
        ?.getAttribute('Target')
    : null;
  const sheetPath = target ? resolvePart('xl/workbook.xml', target) : 'xl/worksheets/sheet1.xml';
  const sheetText = await partText(bytes, entries, sheetPath, budget);
  if (sheetText === null) throw new XlsxError('NO_SHEET');
  const sharedText = await partText(bytes, entries, 'xl/sharedStrings.xml', budget);
  const shared = sharedText ? childrenNamed(parseXmlDocument(sharedText).documentElement, 'si').map(stringItemText) : [];
  const stylesText = await partText(bytes, entries, 'xl/styles.xml', budget);
  const dates = dateStyles(stylesText ? parseXmlDocument(stylesText) : null);

  const rows: string[][] = [];
  const numeric: boolean[][] = [];
  for (const row of allNamed(parseXmlDocument(sheetText), 'row')) {
    const number = Number(row.getAttribute('r') ?? rows.length + 1);
    if (!Number.isInteger(number) || number < 1 || number > MAX_XLSX_ROWS) break;
    while (rows.length < number - 1) {
      rows.push([]);
      numeric.push([]);
    }
    const cells: string[] = [];
    const numbers: boolean[] = [];
    for (const cell of childrenNamed(row, 'c')) {
      const column = cell.hasAttribute('r') ? columnOf(cell.getAttribute('r') ?? '') : cells.length;
      if (column < 0 || column >= MAX_XLSX_COLUMNS) continue;
      while (cells.length < column) {
        cells.push('');
        numbers.push(false);
      }
      const read = cellText(cell, shared, dates, date1904);
      cells[column] = read.text;
      numbers[column] = read.number;
    }
    rows[number - 1] = cells;
    numeric[number - 1] = numbers;
  }
  return { rows, numeric };
}

function cellText(
  cell: Element,
  shared: readonly string[],
  dates: ReadonlySet<number>,
  date1904: boolean
): { text: string; number: boolean } {
  const type = cell.getAttribute('t') ?? 'n';
  const value = childrenNamed(cell, 'v')[0]?.textContent ?? '';
  const text = (content: string) => ({ text: content, number: false });
  switch (type) {
    case 's':
      return text(shared[Number(value)] ?? '');
    case 'inlineStr': {
      const item = childrenNamed(cell, 'is')[0];
      return text(item ? stringItemText(item) : '');
    }
    case 'str':
    case 'e':
      return text(value);
    case 'b':
      return text(value === '1' ? 'TRUE' : 'FALSE');
    default: {
      if (value === '') return text('');
      if (dates.has(Number(cell.getAttribute('s') ?? '0'))) {
        const iso = serialToIsoDate(Number(value), date1904);
        if (iso) return text(iso);
      }
      const plain = plainDecimal(value);
      return plain === undefined ? text(value) : { text: plain, number: true };
    }
  }
}
