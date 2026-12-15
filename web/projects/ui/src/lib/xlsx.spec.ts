import { columnOf, isDateFormat, isXls, plainDecimal, readXlsx, serialToIsoDate, sheetRows, XlsxError, type XlsxProblem } from './xlsx';
import { parseXmlDocument, XmlError } from './xml';

function streamOf(bytes: Uint8Array<ArrayBuffer>): ReadableStream<BufferSource> {
  return new ReadableStream<BufferSource>({
    start(controller) {
      controller.enqueue(bytes);
      controller.close();
    }
  });
}

async function deflate(bytes: Uint8Array<ArrayBuffer>): Promise<Uint8Array<ArrayBuffer>> {
  return new Uint8Array(await new Response(streamOf(bytes).pipeThrough(new CompressionStream('deflate-raw'))).arrayBuffer());
}

/** A ZIP of [parts] (deflated unless [stored]); the CRC is left zero, which the reader does not check. */
async function zip(parts: Record<string, string>, stored = false): Promise<Uint8Array<ArrayBuffer>> {
  const encoder = new TextEncoder();
  const locals: Uint8Array[] = [];
  const centrals: Uint8Array[] = [];
  let offset = 0;
  for (const [name, text] of Object.entries(parts)) {
    const raw = encoder.encode(text);
    const data = stored ? raw : await deflate(raw);
    const nameBytes = encoder.encode(name);
    const local = new Uint8Array(30 + nameBytes.length + data.length);
    const lv = new DataView(local.buffer);
    lv.setUint32(0, 0x04034b50, true);
    lv.setUint16(8, stored ? 0 : 8, true);
    lv.setUint32(18, data.length, true);
    lv.setUint32(22, raw.length, true);
    lv.setUint16(26, nameBytes.length, true);
    local.set(nameBytes, 30);
    local.set(data, 30 + nameBytes.length);
    const central = new Uint8Array(46 + nameBytes.length);
    const cv = new DataView(central.buffer);
    cv.setUint32(0, 0x02014b50, true);
    cv.setUint16(10, stored ? 0 : 8, true);
    cv.setUint32(20, data.length, true);
    cv.setUint32(24, raw.length, true);
    cv.setUint16(28, nameBytes.length, true);
    cv.setUint32(42, offset, true);
    central.set(nameBytes, 46);
    locals.push(local);
    centrals.push(central);
    offset += local.length;
  }
  const directorySize = centrals.reduce((sum, part) => sum + part.length, 0);
  const end = new Uint8Array(22);
  const ev = new DataView(end.buffer);
  ev.setUint32(0, 0x06054b50, true);
  ev.setUint16(8, centrals.length, true);
  ev.setUint16(10, centrals.length, true);
  ev.setUint32(12, directorySize, true);
  ev.setUint32(16, offset, true);
  const out = new Uint8Array(offset + directorySize + 22);
  let at = 0;
  for (const part of [...locals, ...centrals, end]) {
    out.set(part, at);
    at += part.length;
  }
  return out;
}

const NS = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
const REL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';

function workbook(sheet: string, extra: Record<string, string> = {}, date1904 = false): Record<string, string> {
  return {
    'xl/workbook.xml': `<?xml version="1.0"?><workbook xmlns="${NS}" xmlns:r="${REL}"><workbookPr${date1904 ? ' date1904="1"' : ''}/><sheets><sheet name="DTE" sheetId="1" r:id="rId7"/></sheets></workbook>`,
    'xl/_rels/workbook.xml.rels': `<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId7" Type="x" Target="worksheets/hoja.xml"/></Relationships>`,
    'xl/worksheets/hoja.xml': `<?xml version="1.0"?><worksheet xmlns="${NS}"><sheetData>${sheet}</sheetData></worksheet>`,
    ...extra
  };
}

const SHARED = `<?xml version="1.0"?><sst xmlns="${NS}"><si><t>NIT emisor</t></si><si><r><t>Fecha </t></r><r><t>emisión</t></r><rPh><t>x</t></rPh></si><si><t>Ñandú, S.A.</t></si></sst>`;
const STYLES = `<?xml version="1.0"?><styleSheet xmlns="${NS}"><numFmts><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/><numFmt numFmtId="165" formatCode="#,##0.00"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="164"/><xf numFmtId="165"/><xf numFmtId="14"/></cellXfs></styleSheet>`;

async function problemOf(promise: Promise<unknown>): Promise<XlsxProblem | null> {
  try {
    await promise;
    return null;
  } catch (error) {
    return error instanceof XlsxError ? error.problem : null;
  }
}

describe('the XLSX reader (slice 17-rest, UC-INT-002)', () => {
  it('reads the first sheet: shared, inline and formula strings, numbers, dates, booleans and gaps', async () => {
    const sheet =
      '<row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>' +
      '<row r="3"><c r="A3" t="inlineStr"><is><t>1234567-8</t></is></c><c r="B3" t="s"><v>2</v></c><c r="C3" s="1"><v>46023</v></c>' +
      '<c r="D3" s="2"><v>1120.5</v></c><c r="E3"><v>1.25E-4</v></c><c r="F3" t="b"><v>1</v></c><c r="G3" t="str"><v>=x</v></c>' +
      '<c r="H3" s="3"><v>46023.75</v></c><c r="I3"><v>0.1000000000004</v></c></row>';
    const read = await readXlsx(await zip(workbook(sheet, { 'xl/sharedStrings.xml': SHARED, 'xl/styles.xml': STYLES })));
    expect(read.rows).toEqual([
      ['NIT emisor', '', 'Fecha emisión'],
      [],
      ['1234567-8', 'Ñandú, S.A.', '2026-01-01', '1120.5', '0.000125', 'TRUE', '=x', '2026-01-01', '0.1']
    ]);
    expect(read.numeric[2]).toEqual([false, false, false, true, true, false, false, false, true]);
  });

  it('gives number cells the decimal separator the person chose, and leaves text cells as written', async () => {
    const sheet =
      '<row r="1"><c r="A1"><v>1120.5</v></c><c r="B1" t="inlineStr"><is><t>1.120,50</t></is></c><c r="C1"><v>1234</v></c></row>';
    const read = await readXlsx(await zip(workbook(sheet)));
    expect(sheetRows(read, '.')).toEqual([['1120.5', '1.120,50', '1234']]);
    expect(sheetRows(read, ',')).toEqual([['1120,5', '1.120,50', '1234']]);
  });

  it('reads a stored (uncompressed) part, and the 1904 date system', async () => {
    const sheet = '<row r="1"><c r="A1" s="1"><v>0</v></c><c r="B1" s="1"><v>44561</v></c></row>';
    const read = await readXlsx(await zip(workbook(sheet, { 'xl/styles.xml': STYLES }, true), true));
    expect(read.rows).toEqual([['1904-01-01', '2026-01-01']]);
  });

  it('refuses a legacy XLS, a file that is not a ZIP, and a workbook with no sheet', async () => {
    const xls = new Uint8Array([0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1, 0, 0, 0]);
    expect(isXls(xls)).toBe(true);
    expect(await problemOf(readXlsx(xls))).toBe('XLS');
    expect(await problemOf(readXlsx(new TextEncoder().encode('NIT;Total\n1;2')))).toBe('NOT_XLSX');
    expect(await problemOf(readXlsx(await zip({ 'xl/workbook.xml': `<workbook xmlns="${NS}"><sheets/></workbook>` })))).toBe('NO_SHEET');
    expect(await problemOf(readXlsx(await zip({ 'docProps/app.xml': '<x/>' })))).toBe('NOT_XLSX');
  });

  it('refuses a part with a document type or an entity, and an inflated size past its budget', async () => {
    const entity = workbook('<row r="1"><c r="A1"><v>1</v></c></row>', {
      'xl/sharedStrings.xml': '<?xml version="1.0"?><!DOCTYPE sst [<!ENTITY a "aaaa">]><sst><si><t>&a;</t></si></sst>'
    });
    await expect(readXlsx(await zip(entity))).rejects.toBeInstanceOf(XmlError);
    const big = workbook(`<row r="1"><c r="A1" t="inlineStr"><is><t>${'a'.repeat(64 * 1024)}</t></is></c></row>`);
    expect(await problemOf(readXlsx(await zip(big), 32 * 1024))).toBe('TOO_LARGE');
    expect((await readXlsx(await zip(big), 256 * 1024)).rows[0][0]).toHaveLength(64 * 1024);
  });

  it('reads the sheet named by the caller, and refuses a workbook without it', async () => {
    const parts = workbook('<row r="1"><c r="A1" t="inlineStr"><is><t>primera</t></is></c></row>');
    parts['xl/workbook.xml'] =
      `<?xml version="1.0"?><workbook xmlns="${NS}" xmlns:r="${REL}"><sheets><sheet name="DTE" sheetId="1" r:id="rId7"/><sheet name="PLANILLA" sheetId="2" r:id="rId8"/></sheets></workbook>`;
    parts['xl/_rels/workbook.xml.rels'] =
      `<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId7" Type="x" Target="worksheets/hoja.xml"/><Relationship Id="rId8" Type="x" Target="worksheets/otra.xml"/></Relationships>`;
    parts['xl/worksheets/otra.xml'] =
      `<?xml version="1.0"?><worksheet xmlns="${NS}"><sheetData><row r="9"><c r="B9" t="inlineStr"><is><t>Código SAP</t></is></c><c r="H9"><v>1500.5</v></c></row></sheetData></worksheet>`;
    const bytes = await zip(parts);
    expect((await readXlsx(bytes)).rows[0]).toEqual(['primera']);
    const named = await readXlsx(bytes, undefined, 'PLANILLA');
    expect(named.rows[8][1]).toBe('Código SAP');
    expect(named.rows[8][7]).toBe('1500.5');
    expect(await problemOf(readXlsx(bytes, undefined, 'planilla'))).toBe('NO_SHEET');
    expect(await problemOf(readXlsx(bytes, undefined, 'CEDULA'))).toBe('NO_SHEET');
  });

  it('converts numbers to plain decimal text without a float', () => {
    expect(plainDecimal('112000')).toBe('112000');
    expect(plainDecimal('1120.50')).toBe('1120.5');
    expect(plainDecimal('-0.005', 2)).toBe('-0.01');
    expect(plainDecimal('-0.004', 2)).toBe('0');
    expect(plainDecimal('9.999', 2)).toBe('10');
    expect(plainDecimal('1.5E3')).toBe('1500');
    expect(plainDecimal('12345678901234567890.5', 0)).toBe('12345678901234567891');
    expect(plainDecimal('abc')).toBeUndefined();
  });

  it('knows date formats, serials and column letters', () => {
    expect(isDateFormat('dd/mm/yyyy')).toBe(true);
    expect(isDateFormat('[$-100A]d" de "mmmm" de "yyyy')).toBe(true);
    expect(isDateFormat('#,##0.00')).toBe(false);
    expect(isDateFormat('"Q"#,##0.00')).toBe(false);
    expect(isDateFormat('[h]:mm:ss')).toBe(false);
    expect(serialToIsoDate(1, false)).toBe('1900-01-01');
    expect(serialToIsoDate(61, false)).toBe('1900-03-01');
    expect(serialToIsoDate(46022, false)).toBe('2025-12-31');
    expect(serialToIsoDate(0, false)).toBeUndefined();
    expect(columnOf('A1')).toBe(0);
    expect(columnOf('Z9')).toBe(25);
    expect(columnOf('AA10')).toBe(26);
    expect(columnOf('1')).toBe(-1);
  });
});

describe('the XML parser (slice 17-rest)', () => {
  it('parses a document and refuses a document type, an entity or text that is not XML', () => {
    expect(parseXmlDocument('<a><b/></a>').documentElement.localName).toBe('a');
    for (const [text, problem] of [
      ['<!DOCTYPE a><a/>', 'DOCTYPE'],
      ['<!ENTITY x "y"><a/>', 'DOCTYPE'],
      ['<a><b></a>', 'NOT_XML'],
      ['no es XML', 'NOT_XML']
    ] as const) {
      expect(() => parseXmlDocument(text)).toThrow(XmlError);
      try {
        parseXmlDocument(text);
      } catch (error) {
        expect((error as XmlError).problem).toBe(problem);
      }
    }
  });
});
