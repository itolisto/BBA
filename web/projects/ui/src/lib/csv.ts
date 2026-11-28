/**
 * A CSV file read in the browser, for the imports that send rows as JSON (UC-TRE-009, the bank's statement; UC-INT-002, SAT's
 * received DTEs): its text from its bytes, its separator, its rows (RFC 4180), an amount's integer cents from its decimal text (no
 * floating point, ADR-0005), a request's size and the file's SHA-256. Pure functions; nothing is uploaded.
 */

export type CsvDelimiter = ',' | ';' | '\t';
export type DecimalSeparator = '.' | ',';

/** The text of a file's bytes: UTF-8 when it is valid UTF-8 (a BOM dropped), else Windows-1252, which banks' exports often are. */
export function decodeBytes(bytes: Uint8Array): string {
  let text: string;
  try {
    text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  } catch {
    text = new TextDecoder('windows-1252').decode(bytes);
  }
  return text.charCodeAt(0) === 0xfeff ? text.slice(1) : text;
}

/** The separator of a CSV: the one of `;`, tab and `,` that splits the first lines into the most columns, outside quotes. */
export function detectDelimiter(text: string): CsvDelimiter {
  const sample = text.split(/\r\n|\n|\r/).slice(0, 10);
  let best: CsvDelimiter = ',';
  let bestScore = -1;
  for (const candidate of [';', '\t', ','] as const) {
    const counts = sample.filter((line) => line.trim() !== '').map((line) => parseCsv(line, candidate)[0]?.length ?? 0);
    if (counts.length === 0) continue;
    // Columns found on most lines, preferring a separator that splits every line the same way.
    const min = Math.min(...counts);
    const score = min > 1 ? min * 10 + (counts.every((count) => count === counts[0]) ? 1 : 0) : 0;
    if (score > bestScore) {
      best = candidate;
      bestScore = score;
    }
  }
  return best;
}

/** The rows of a CSV text (RFC 4180: quoted cells, doubled quotes, line breaks inside quotes; CRLF, LF or CR). */
export function parseCsv(text: string, delimiter: CsvDelimiter): string[][] {
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let quoted = false;
  let i = 0;
  while (i < text.length) {
    const char = text[i];
    if (quoted) {
      if (char === '"') {
        if (text[i + 1] === '"') {
          cell += '"';
          i += 2;
          continue;
        }
        quoted = false;
      } else {
        cell += char;
      }
      i++;
      continue;
    }
    if (char === '"' && cell.trim() === '') {
      quoted = true;
      cell = '';
    } else if (char === delimiter) {
      row.push(cell);
      cell = '';
    } else if (char === '\r' || char === '\n') {
      row.push(cell);
      rows.push(row);
      row = [];
      cell = '';
      if (char === '\r' && text[i + 1] === '\n') i++;
    } else {
      cell += char;
    }
    i++;
  }
  if (cell !== '' || row.length > 0) {
    row.push(cell);
    rows.push(row);
  }
  // A blank line is not a row of the statement.
  return rows.filter((cells) => cells.some((value) => value.trim() !== ''));
}

/**
 * Integer cents from an amount as a bank writes it, with the given decimal separator: the other separator between groups of
 * exactly three digits, spaces and a currency mark ("Q", "GTQ", "$") are ignored; a sign before or after the digits, or parentheses,
 * make it negative; at most two decimals that are not zero. Answers null for an empty cell and undefined for text that is not an
 * amount. No floating point is involved.
 */
export function decimalToCents(text: string, separator: DecimalSeparator): number | null | undefined {
  let value = text
    .trim()
    .replace(/^(gtq|q|\$)\s*/i, '')
    .replace(/\s*(gtq|q)$/i, '');
  if (value === '') return null;
  let negative = false;
  if (/^\(.*\)$/.test(value)) {
    negative = true;
    value = value.slice(1, -1).trim();
  }
  if (value.startsWith('-') || value.startsWith('+')) {
    negative = negative || value.startsWith('-');
    value = value.slice(1).trim();
  } else if (value.endsWith('-')) {
    negative = true;
    value = value.slice(0, -1).trim();
  }
  value = value.replace(/^(gtq|q|\$)\s*/i, '');
  const thousands = separator === '.' ? ',' : '.';
  value = value.replace(/[\s ]/g, '');
  const parts = value.split(separator);
  if (parts.length > 2) return undefined;
  const [grouped, fraction = ''] = parts;
  // The other separator only between groups of exactly three digits (1,500.00; never 1,50 with "." for the cents, which a European
  // file means as Q1.50 and this would read as Q150.00): otherwise the cell is not an amount (security review LOW-3).
  const groups = thousands === ',' ? /^\d{1,3}(,\d{3})+$/ : /^\d{1,3}(\.\d{3})+$/;
  if (grouped.includes(thousands) && !groups.test(grouped)) return undefined;
  const whole = grouped.split(thousands).join('');
  if (!/^\d*$/.test(whole) || !/^\d*$/.test(fraction) || (whole === '' && fraction === '')) return undefined;
  // Decimals beyond the cents are accepted only when they are zeros (12.500): a statement holds cents.
  if (fraction.length > 2 && !/^0*$/.test(fraction.slice(2))) return undefined;
  const cents = Number(whole === '' ? '0' : whole) * 100 + Number(fraction.slice(0, 2).padEnd(2, '0'));
  if (!Number.isSafeInteger(cents)) return undefined;
  return negative && cents !== 0 ? -cents : cents;
}

/** The UTF-8 size of [lines] as the request carries them (JSON). */
export function requestBytes(lines: readonly unknown[]): number {
  return new TextEncoder().encode(JSON.stringify(lines)).length;
}

/** The SHA-256 of a file's bytes as 64 lower-case hexadecimal characters (informational in an import's audit). */
export async function sha256Hex(bytes: Uint8Array<ArrayBuffer>): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
  return [...digest].map((byte) => byte.toString(16).padStart(2, '0')).join('');
}
