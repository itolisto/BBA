import { crc32, deflateRawSync } from 'node:zlib';

/** One sheet's cells by reference (`D5`, `H10`): a string is an inline string, a number a number cell (quetzales, as the file holds them). */
export type SheetCells = Readonly<Record<string, string | number>>;

const escape = (text: string): string => text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

const rowOf = (reference: string): number => Number(reference.replace(/^[A-Z]+/, ''));
const columnOf = (reference: string): number =>
  [...reference.replace(/\d+$/, '')].reduce((sum, letter) => sum * 26 + (letter.charCodeAt(0) - 64), 0);

function worksheet(cells: SheetCells): string {
  const byRow = new Map<number, string[]>();
  for (const reference of Object.keys(cells).sort((a, b) => rowOf(a) - rowOf(b) || columnOf(a) - columnOf(b))) {
    const value = cells[reference];
    const cell =
      typeof value === 'number'
        ? `<c r="${reference}"><v>${value}</v></c>`
        : `<c r="${reference}" t="inlineStr"><is><t>${escape(value)}</t></is></c>`;
    byRow.set(rowOf(reference), [...(byRow.get(rowOf(reference)) ?? []), cell]);
  }
  const rows = [...byRow].map(([row, list]) => `<row r="${row}">${list.join('')}</row>`).join('');
  return `<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>${rows}</sheetData></worksheet>`;
}

/** A ZIP of [parts], each deflated, with its CRC (what a spreadsheet application, and the browser's reader, take). */
function zip(parts: Readonly<Record<string, string>>): Buffer {
  const locals: Buffer[] = [];
  const centrals: Buffer[] = [];
  let offset = 0;
  for (const [name, text] of Object.entries(parts)) {
    const raw = Buffer.from(text, 'utf8');
    const data = deflateRawSync(raw);
    const nameBytes = Buffer.from(name, 'utf8');
    const local = Buffer.alloc(30 + nameBytes.length);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(8, 8);
    local.writeUInt32LE(crc32(raw), 14);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(raw.length, 22);
    local.writeUInt16LE(nameBytes.length, 26);
    nameBytes.copy(local, 30);
    const central = Buffer.alloc(46 + nameBytes.length);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(8, 10);
    central.writeUInt32LE(crc32(raw), 16);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(raw.length, 24);
    central.writeUInt16LE(nameBytes.length, 28);
    central.writeUInt32LE(offset, 42);
    nameBytes.copy(central, 46);
    locals.push(local, data);
    centrals.push(central);
    offset += local.length + data.length;
  }
  const directory = Buffer.concat(centrals);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(centrals.length, 8);
  end.writeUInt16LE(centrals.length, 10);
  end.writeUInt32LE(directory.length, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, directory, end]);
}

/**
 * A minimal valid workbook with one sheet named [sheet], written with Node's zlib only (no dependency): what RR.HH. sends back in the
 * batch's template (UC-SAL-054: `D5` the period, `L7` the batch, row 9 the headers, data from row 10).
 */
export function workbookOf(sheet: string, cells: SheetCells): Buffer {
  return zip({
    '[Content_Types].xml':
      '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>',
    '_rels/.rels':
      '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>',
    'xl/workbook.xml': `<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="${escape(sheet)}" sheetId="1" r:id="rId1"/></sheets></workbook>`,
    'xl/_rels/workbook.xml.rels':
      '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>',
    'xl/worksheets/sheet1.xml': worksheet(cells)
  });
}

/** One row of the returned file: the associate's SAP code and what RR.HH. deducted of each group, in quetzales. */
export interface ReturnedRow {
  readonly sap: string;
  readonly groceries: number | string;
  readonly souvenirs: number | string;
}

/** The returned `PLANILLA` of a batch (UC-SAL-054's layout): the period in `D5`, the batch's id in `L7`, the headers in row 9, rows from 10. */
export function returnedWorkbook(batch: { id: string; month: string }, rows: readonly ReturnedRow[]): Buffer {
  const cells: Record<string, string | number> = {
    A1: 'Descuentos por planilla: tienda de crédito para asociados',
    B5: 'Período',
    D5: batch.month,
    K7: 'Planilla',
    L7: batch.id,
    B9: 'Código SAP',
    H9: 'Abarrotes',
    I9: 'Souvenirs'
  };
  rows.forEach((row, index) => {
    const at = 10 + index;
    cells[`B${at}`] = row.sap;
    cells[`H${at}`] = row.groceries;
    cells[`I${at}`] = row.souvenirs;
  });
  return workbookOf('PLANILLA', cells);
}
