import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { deflateRawSync } from 'node:zlib';
import { type Page, expect } from '@playwright/test';
import { accountByCode, headers } from './api';
import { todayGT } from './purchase-orders';
import { EXPENSE_ACCOUNT, voidAll } from './supplier-invoices';

// Increment 10b: SAT's received DTEs (UC-INT-001..006). The fixtures in e2e/fixtures are synthetic CSV files shaped as the use case's
// alias table says (SAT's real export has not been seen yet). A DTE is imported once per company and a discard is terminal
// (BR-INT-007), so every test stamps its own copy of a fixture with a run mark in the DTEs' numbers, today's date and, where the
// fixture asks, a fresh authorisation and a NIT no supplier has. In `finally` the spec voids what it recorded (as the finance
// manager) and discards every row left pending, so the analysis of later batches is not affected; a batch itself is never deleted.

/** The seeded active suppliers the fixtures name (db/seeds/080): both `GENERAL_12`, no ISR withholding, no debit account. */
export const STUDENT = { nit: '1234567K', name: 'Papelería y Suministros El Estudiante' };
export const ECONOMICA = { nit: '45871236', name: 'Distribuidora La Económica, S.A.' };

export interface DteRowJson {
  id: string;
  version: number;
  position: number;
  number: string;
  status: string;
  bulkReady: boolean;
  invoice: { id: string; number: string; status: string } | null;
  issues: { code: string; params: Record<string, unknown> }[];
}

export interface DteBatchJson {
  id: string;
  version: number;
  fileName: string;
  rowCount: number;
  counts: Record<string, number> | null;
  rows: { items: DteRowJson[]; page: { hasNext: boolean; total?: number } } | null;
}

export interface Stamped {
  /** The file's bytes, its name and the marks written into it. */
  readonly buffer: Buffer;
  readonly name: string;
  readonly run: string;
  readonly unknownNit: string;
  readonly authorization: string;
}

/** Today in Guatemala as SAT's export writes a date: `DD/MM/YYYY`. */
const todayText = (): string => todayGT().split('-').reverse().join('/');

/** A copy of e2e/fixtures/[fixture].csv with its marks filled in: `{RUN}`, `{TODAY}`, `{AUTH}`, `{UNKNOWN_NIT}`. */
export function stamped(fixture: string): Stamped {
  const run = Date.now().toString(36).toUpperCase();
  const unknownNit = `9${String(Math.floor(Math.random() * 100_000_000)).padStart(8, '0')}`;
  const authorization = crypto.randomUUID();
  const text = readFileSync(join(__dirname, '..', 'fixtures', `${fixture}.csv`), 'utf8')
    .replaceAll('{RUN}', run)
    .replaceAll('{TODAY}', todayText())
    .replaceAll('{AUTH}', authorization)
    .replaceAll('{UNKNOWN_NIT}', unknownNit);
  return { buffer: Buffer.from(text, 'utf8'), name: `${fixture}-${run}.csv`, run, unknownNit, authorization };
}

/** UC-INT-002 on screen: the file chosen on "Importar archivo de SAT", "Importar"; answers the new batch's id. */
export async function importOnScreen(page: Page, file: Stamped): Promise<string> {
  await page.goto('/integraciones/dte-recibidos/importar');
  await page.locator('input[type=file]').setInputFiles({ name: file.name, mimeType: 'text/csv', buffer: file.buffer });
  await expect(page.getByTestId('import-preview')).toBeVisible();
  await page.getByTestId('do-import').click();
  await expect(page).toHaveURL(/\/integraciones\/dte-recibidos\/[0-9a-f-]{36}(\?.*)?$/);
  return new URL(page.url()).pathname.split('/').pop()!;
}

/** The batch with every row (UC-INT-003), in file order. */
export async function batchOf(page: Page, id: string): Promise<DteBatchJson> {
  const answer = await page.request.get(`/api/v1/dte-batches/${id}?sort=position&size=200`);
  if (!answer.ok()) throw new Error(`reading batch ${id} answered ${answer.status()}`);
  return (await answer.json()) as DteBatchJson;
}

/** The row of [batch] whose DTE number starts with [prefix] (`301-`). */
export function rowByNumber(batch: DteBatchJson, prefix: string): DteRowJson {
  const row = batch.rows?.items.find((item) => item.number.startsWith(prefix));
  if (!row) throw new Error(`no row ${prefix} in batch ${batch.id}`);
  return row;
}

/**
 * The cleanup of every spec that imports: the invoices its rows recorded voided by the finance manager ([finance]), then every row
 * still open discarded by the accountant ([page]) with its fresh version (UC-INT-006).
 */
export async function cleanBatches(page: Page, finance: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    const before = await batchOf(page, id);
    await voidAll(
      finance,
      (before.rows?.items ?? []).filter((row) => row.invoice?.status === 'CONTABILIZADA').map((row) => row.invoice!.id)
    );
    const after = await batchOf(page, id);
    for (const row of after.rows?.items ?? []) {
      if (row.status === 'DESCARTADA' || row.status === 'REGISTRADA') continue;
      const answer = await page.request.post(`/api/v1/dte-batches/${id}/rows/${row.id}/discard`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(page, { 'If-Match': `"${row.version}"` })
      });
      if (!answer.ok()) throw new Error(`discarding row ${row.number} answered ${answer.status()}: ${await answer.text()}`);
    }
  }
}

interface SupplierJson {
  id: string;
  version: number;
  nit: string;
  debitAccount: { id: string } | null;
}

async function supplierByNit(page: Page, nit: string): Promise<SupplierJson> {
  const answer = await page.request.get(`/api/v1/suppliers?q=${nit}&size=200`);
  const found = ((await answer.json()) as { items: SupplierJson[] }).items.find((item) => item.nit === nit);
  if (!found) throw new Error(`supplier ${nit} not found`);
  return (await (await page.request.get(`/api/v1/suppliers/${found.id}`)).json()) as SupplierJson;
}

/**
 * Names the expense account the specs post to ("Papelería y útiles") as the debit account of the seeded suppliers [nits], as
 * [admin], so their ready rows are ready for bulk (BR-INT-005). A debit account is saved in place (UC-SUP-004: no new round).
 */
export async function giveDebitAccount(admin: Page, nits: readonly string[]): Promise<void> {
  const account = await accountByCode(admin, EXPENSE_ACCOUNT, 'EXPENSE');
  for (const nit of nits) await patchDebit(admin, nit, account.id);
}

/** Puts the seeded suppliers' debit account back to none, as seeded. */
export async function takeDebitAccount(admin: Page, nits: readonly string[]): Promise<void> {
  for (const nit of nits) await patchDebit(admin, nit, null);
}

async function patchDebit(admin: Page, nit: string, accountId: string | null): Promise<void> {
  const supplier = await supplierByNit(admin, nit);
  if ((supplier.debitAccount?.id ?? null) === accountId) return;
  const answer = await admin.request.patch(`/api/v1/suppliers/${supplier.id}`, {
    data: { debitAccountId: accountId },
    headers: await headers(admin, { 'If-Match': `"${supplier.version}"` })
  });
  if (!answer.ok()) throw new Error(`setting the debit account of ${nit} answered ${answer.status()}: ${await answer.text()}`);
  const after = (await answer.json()) as { status: string };
  if (after.status !== 'ACTIVO') throw new Error(`the supplier ${nit} left ACTIVO (${after.status})`);
}

// Slice 17-rest (UC-INT-002 as revised): the same DTEs as an XLSX workbook, and FEL XML files. Both are built here from synthetic
// data, so no binary fixture is committed: an XLSX of one sheet whose cells are inline strings, the amount columns as number cells
// (the reader gives those the decimal separator the person chose), and an XML shaped as a FEL DTE (the `dte:` prefix, values as
// attributes, items with their taxes; the tag names wait for a real XML, B-004).

/** The cells of one line of a stamped CSV fixture (a quoted cell may hold commas, as the fixtures write them). */
function csvCells(line: string): string[] {
  const cells: string[] = [];
  let cell = '';
  let quoted = false;
  for (const char of line) {
    if (char === '"') quoted = !quoted;
    else if (char === ',' && !quoted) {
      cells.push(cell);
      cell = '';
    } else cell += char;
  }
  cells.push(cell);
  return cells;
}

/** A ZIP of [parts], deflated (Node's zlib), the CRC left zero: the browser's reader does not check it. */
function zip(parts: Record<string, string>): Buffer {
  const locals: Buffer[] = [];
  const centrals: Buffer[] = [];
  let offset = 0;
  for (const [name, text] of Object.entries(parts)) {
    const raw = Buffer.from(text, 'utf8');
    const data = deflateRawSync(raw);
    const nameBytes = Buffer.from(name, 'utf8');
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(8, 8);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(raw.length, 22);
    local.writeUInt16LE(nameBytes.length, 26);
    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(8, 10);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(raw.length, 24);
    central.writeUInt16LE(nameBytes.length, 28);
    central.writeUInt32LE(offset, 42);
    locals.push(local, nameBytes, data);
    centrals.push(central, nameBytes);
    offset += local.length + nameBytes.length + data.length;
  }
  const directory = Buffer.concat(centrals);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(Object.keys(parts).length, 8);
  end.writeUInt16LE(Object.keys(parts).length, 10);
  end.writeUInt32LE(directory.length, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, directory, end]);
}

const escapeXml = (text: string): string =>
  text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;');

/** A stamped CSV fixture as an XLSX of one sheet; the columns named in [numberColumns] written as number cells. */
export function stampedXlsx(fixture: string, numberColumns: readonly string[] = ['Total', 'IVA']): Stamped {
  const csv = stamped(fixture);
  const rows = csv.buffer
    .toString('utf8')
    .split(/\r?\n/)
    .filter((line) => line.trim() !== '')
    .map(csvCells);
  const header = rows.findIndex((row) => row.includes('Total'));
  const numeric = new Set(numberColumns.map((name) => rows[header].indexOf(name)));
  const letter = (column: number): string => String.fromCharCode(65 + column);
  const sheet = rows
    .map((row, r) => {
      const cells = row
        .map((cell, c) => {
          const ref = `${letter(c)}${r + 1}`;
          if (cell === '') return '';
          if (r > header && numeric.has(c) && /^-?\d+(\.\d+)?$/.test(cell)) return `<c r="${ref}"><v>${cell}</v></c>`;
          return `<c r="${ref}" t="inlineStr"><is><t>${escapeXml(cell)}</t></is></c>`;
        })
        .join('');
      return `<row r="${r + 1}">${cells}</row>`;
    })
    .join('');
  const main = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
  const relationships = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
  const buffer = zip({
    '[Content_Types].xml': '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>',
    'xl/workbook.xml': `<?xml version="1.0"?><workbook xmlns="${main}" xmlns:r="${relationships}"><sheets><sheet name="DTE" sheetId="1" r:id="rId1"/></sheets></workbook>`,
    'xl/_rels/workbook.xml.rels':
      '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rId1" Type="worksheet" Target="worksheets/sheet1.xml"/></Relationships>',
    'xl/worksheets/sheet1.xml': `<?xml version="1.0"?><worksheet xmlns="${main}"><sheetData>${sheet}</sheetData></worksheet>`
  });
  return { ...csv, buffer, name: csv.name.replace(/\.csv$/, '.xlsx') };
}

export interface FelLine {
  readonly kind: 'B' | 'S';
  readonly quantity: string;
  readonly unit: string;
  readonly description: string;
  readonly total: string;
  readonly vat: string;
}

/** A FEL DTE's XML issued by [issuer] to [receiverNit] today, numbered [number], with [lines]; its grand total their sum. */
export function felXml(options: {
  readonly issuer: { readonly nit: string; readonly name: string };
  readonly receiverNit: string;
  readonly number: string;
  readonly lines: readonly FelLine[];
}): { name: string; buffer: Buffer; authorization: string } {
  const authorization = crypto.randomUUID();
  const cents = options.lines.reduce((sum, line) => sum + Math.round(Number(line.total) * 100), 0);
  const total = `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
  const items = options.lines
    .map(
      (line, index) =>
        `<dte:Item BienOServicio="${line.kind}" NumeroLinea="${index + 1}"><dte:Cantidad>${line.quantity}</dte:Cantidad>` +
        `<dte:UnidadMedida>${escapeXml(line.unit)}</dte:UnidadMedida><dte:Descripcion>${escapeXml(line.description)}</dte:Descripcion>` +
        '<dte:Impuestos><dte:Impuesto><dte:NombreCorto>IVA</dte:NombreCorto>' +
        `<dte:MontoImpuesto>${line.vat}</dte:MontoImpuesto></dte:Impuesto></dte:Impuestos>` +
        `<dte:Total>${line.total}</dte:Total></dte:Item>`
    )
    .join('');
  const xml =
    '<?xml version="1.0" encoding="UTF-8"?><dte:GTDocumento xmlns:dte="http://www.sat.gob.gt/dte/fel/0.2.0" Version="0.1">' +
    '<dte:SAT ClaseDocumento="dte"><dte:DTE ID="DatosCertificados"><dte:DatosEmision ID="DatosEmision">' +
    `<dte:DatosGenerales Tipo="FACT" FechaHoraEmision="${todayGT()}T09:00:00-06:00" CodigoMoneda="GTQ"/>` +
    `<dte:Emisor NITEmisor="${options.issuer.nit}" NombreEmisor="${escapeXml(options.issuer.name)}"/>` +
    `<dte:Receptor IDReceptor="${options.receiverNit}" NombreReceptor="Receptor"/>` +
    `<dte:Items>${items}</dte:Items><dte:Totales><dte:GranTotal>${total}</dte:GranTotal></dte:Totales></dte:DatosEmision>` +
    `<dte:Certificacion><dte:NumeroAutorizacion Serie="E2E" Numero="${options.number}">${authorization}</dte:NumeroAutorizacion>` +
    '</dte:Certificacion></dte:DTE></dte:SAT></dte:GTDocumento>';
  return { name: `DTE-${options.number}.xml`, buffer: Buffer.from(xml, 'utf8'), authorization };
}
