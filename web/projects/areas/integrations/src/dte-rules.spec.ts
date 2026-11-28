import type { DteRowResponse } from '@bba/api';
import catalogue from '../i18n/es.json';
import {
  ISSUE_CODES,
  ROW_STATUSES,
  ROW_TONE,
  TILES,
  batchListQuery,
  bulkChunks,
  bulkReasonParams,
  bulkSummary,
  dteLineDescription,
  issueParams,
  pendingOf,
  rowActions,
  rowQuery,
  rowsFiltered,
  tileOn,
  tileParams
} from './dte-rules';

const ID = '00000000-0000-7000-8000-000000000001';

function row(fields: Partial<DteRowResponse>): DteRowResponse {
  return {
    id: ID,
    version: 1,
    position: 1,
    issuer: { nit: '1234567K', name: 'Papelería El Estudiante' },
    dteType: 'FACT',
    series: 'A1',
    number: '1001',
    issueDate: '2026-11-03',
    satStatus: 'VIGENTE',
    currency: 'GTQ',
    total: 112_000,
    status: 'LISTA',
    bulkReady: true,
    issues: [],
    orders: [],
    ...fields
  } as DteRowResponse;
}

describe('the labels (dynamic keys escape i18n:check)', () => {
  const text = catalogue.integrations as unknown as Record<string, Record<string, string>>;

  it('names every state, tile and issue code', () => {
    for (const status of ROW_STATUSES) {
      expect(text['status'][status], status).toBeTruthy();
      expect(ROW_TONE[status], status).toBeTruthy();
    }
    for (const tile of TILES) expect(text['tile'][tile.key], tile.key).toBeTruthy();
    expect(ISSUE_CODES).toHaveLength(19);
    for (const code of ISSUE_CODES) expect(text['issue'][code], code).toBeTruthy();
  });
});

describe('batchListQuery (UC-INT-001)', () => {
  it('reads the URL and drops what the API would refuse', () => {
    expect(batchListQuery({ desde: '2026-11-30', hasta: '2026-11-01', q: ' nov ', orden: 'dateFrom', pagina: '2' }, 50)).toEqual({
      importedFrom: '2026-11-30',
      q: 'nov',
      sort: 'dateFrom',
      page: 2,
      size: 50
    });
    expect(batchListQuery({ desde: '2026-02-30', orden: 'total' }, 50)).toEqual({ sort: '-importedAt', page: 1, size: 50 });
  });

  it('counts the pending rows', () => {
    expect(pendingOf({ rowCount: 37, recordedCount: 30, discardedCount: 2 })).toBe(5);
  });
});

describe('rowQuery and the tiles (UC-INT-003)', () => {
  it('reads the states, the bulk and the alert filters', () => {
    expect(rowQuery({ estado: 'CON_OC,LISTA,OTRO', masivo: 'si', alerta: 'si', q: 'a1', orden: '-total' }, 50)).toEqual({
      status: ['LISTA', 'CON_OC'],
      bulkReady: true,
      alert: true,
      q: 'a1',
      sort: '-total',
      page: 1,
      size: 50
    });
    expect(rowQuery({ orden: 'vat' }, 50).sort).toBe('issueDate');
    expect(rowsFiltered({})).toBe(false);
    expect(rowsFiltered({ masivo: 'si' })).toBe(true);
  });

  it('a tile sets its filter alone, and clears it on a second click', () => {
    const exceptions = TILES.find((tile) => tile.key === 'EXCEPCION')!;
    const bulk = TILES.find((tile) => tile.key === 'bulkReady')!;
    expect(tileParams(exceptions, { q: 'x' })).toEqual({ estado: 'EXCEPCION', masivo: null, alerta: null, pagina: null });
    expect(tileOn(exceptions, { estado: 'EXCEPCION', q: 'x' })).toBe(true);
    expect(tileParams(exceptions, { estado: 'EXCEPCION' })).toEqual({ estado: null, masivo: null, alerta: null, pagina: null });
    expect(tileParams(bulk, { estado: 'LISTA' })).toEqual({ estado: null, masivo: 'si', alerta: null, pagina: null });
    expect(tileOn(bulk, { masivo: 'si', alerta: 'si' })).toBe(false);
  });
});

describe('rowActions (UC-INT-003)', () => {
  it('offers by state', () => {
    expect(rowActions(row({ status: 'LISTA' }))).toEqual({ record: true, discard: true, createSupplier: false });
    expect(rowActions(row({ status: 'CON_OC' })).record).toBe(true);
    expect(rowActions(row({ status: 'REGISTRADA' }))).toEqual({ record: false, discard: false, createSupplier: false });
    expect(rowActions(row({ status: 'DESCARTADA' })).discard).toBe(false);
    expect(rowActions(row({ status: 'ANULADA_SAT' }))).toEqual({ record: false, discard: true, createSupplier: false });
    expect(rowActions(row({ status: 'EXCEPCION', issues: [{ code: 'SUPPLIER_UNKNOWN', params: {} }] })).createSupplier).toBe(true);
  });
});

describe('issueParams', () => {
  it('formats amounts and labels codes', () => {
    const label = (group: string, code: string) => `${group}:${code}`;
    expect(issueParams({ code: 'VAT_DIFFERS', params: { computed: 12000, file: 11999 } }, label)).toEqual({
      computed: '120.00',
      file: '119.99'
    });
    expect(issueParams({ code: 'SUPPLIER_WITHHOLDING', params: { mode: 'AUTO', regime: 'UTILIDADES' } }, label)).toEqual({
      mode: 'withholdingMode:AUTO',
      regime: 'isrRegime:UTILIDADES'
    });
  });
});

describe('the bulk (UC-INT-005)', () => {
  it('sums the ready rows and sends them by 50 in row order', () => {
    const rows = [
      row({
        id: 'b',
        position: 2,
        total: 56_000,
        expense: { account: { id: ID, code: '1', name: 'x' }, vatCredit: true, base: 50_000, vat: 6_000 }
      }),
      row({ id: 'a', position: 1, expense: { account: { id: ID, code: '1', name: 'x' }, vatCredit: true, base: 100_000, vat: 12_000 } })
    ];
    expect(bulkSummary(rows)).toMatchObject({ count: 2, base: 150_000, vat: 18_000, total: 168_000 });
    expect(bulkChunks(rows)).toEqual([['a', 'b']]);
    const many = Array.from({ length: 101 }, (_, i) => ({ id: String(i), position: i + 1 }));
    expect(bulkChunks(many).map((chunk) => chunk.length)).toEqual([50, 50, 1]);
  });

  it("reads a refusal's reason params, a validation's first field error included", () => {
    expect(bulkReasonParams({ limit: 1_000_000, balance: 950_000, total: 112_000 })).toEqual({
      limit: '10,000.00',
      balance: '9,500.00',
      total: '1,120.00'
    });
    expect(bulkReasonParams({ fieldErrors: [{ field: 'lines[0].accountId', code: 'REFERENCE_INACTIVE' }] })).toMatchObject({
      field: 'lines[0].accountId',
      code: 'REFERENCE_INACTIVE'
    });
  });

  it('describes a line as the bulk does, on one line', () => {
    expect(dteLineDescription(row({ issuer: { nit: '1', name: 'A\tB' } }))).toBe('DTE A1-1001 A B');
  });
});
