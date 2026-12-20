import { inflateRawSync } from 'node:zlib';

/** One cell of a sheet as the file holds it: its text, and whether it is a number cell. */
export interface SheetCell {
  readonly text: string;
  readonly numeric: boolean;
}

/** The parts of a ZIP by name, as text (the central directory is read, so a stored or a deflated part both work). */
export function zipParts(bytes: Buffer): Map<string, string> {
  let end = bytes.length - 22;
  while (end >= 0 && bytes.readUInt32LE(end) !== 0x06054b50) end--;
  if (end < 0) throw new Error('not a ZIP file');
  const count = bytes.readUInt16LE(end + 10);
  let at = bytes.readUInt32LE(end + 16);
  const parts = new Map<string, string>();
  for (let item = 0; item < count; item++) {
    const method = bytes.readUInt16LE(at + 10);
    const size = bytes.readUInt32LE(at + 20);
    const nameLength = bytes.readUInt16LE(at + 28);
    const extraLength = bytes.readUInt16LE(at + 30);
    const commentLength = bytes.readUInt16LE(at + 32);
    const local = bytes.readUInt32LE(at + 42);
    const name = bytes.subarray(at + 46, at + 46 + nameLength).toString('utf8');
    const start = local + 30 + bytes.readUInt16LE(local + 26) + bytes.readUInt16LE(local + 28);
    const data = bytes.subarray(start, start + size);
    parts.set(name, (method === 8 ? inflateRawSync(data) : data).toString('utf8'));
    at += 46 + nameLength + extraLength + commentLength;
  }
  return parts;
}

const unescape = (text: string): string =>
  text
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&amp;/g, '&');

/** The cells of the workbook's only sheet by reference (`B7`): numbers as their text (`1234.56`), inline strings as written. */
export function sheetCells(bytes: Buffer): Map<string, SheetCell> {
  const xml = zipParts(bytes).get('xl/worksheets/sheet1.xml');
  if (!xml) throw new Error('no sheet1.xml');
  const cells = new Map<string, SheetCell>();
  for (const match of xml.matchAll(/<c r="([A-Z]+\d+)"([^>]*)>(.*?)<\/c>/gs)) {
    const [, reference, attributes, inner] = match;
    const value = /<v>([^<]*)<\/v>/.exec(inner)?.[1] ?? /<t[^>]*>([^<]*)<\/t>/.exec(inner)?.[1] ?? '';
    cells.set(reference, { text: unescape(value), numeric: !/t="/.test(attributes) });
  }
  return cells;
}
