import type { DteRowResponse } from '@bba/api';
import catalogue from '../i18n/es.json';
import {
  ISSUE_CODES,
  ISSUE_PARAMS,
  ROW_STATUSES,
  ROW_TONE,
  TILES,
  batchListQuery,
  bulkChunks,
  bulkPick,
  bulkReasonParams,
  bulkSummary,
  dteLineDescription,
  invoicePrefill,
  issueParams,
  ROW_ALERTS,
  DIFFER_FIELDS,
  spanishList,
  issueTextKey,
  pageSelection,
  pendingOf,
  pickableIds,
  prunePicked,
  rowActions,
  rowQuery,
  rowsFiltered,
  tileOn,
  tileParams,
  togglePage,
  vatCreditOf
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
    // 21 since slice 17-rest stage 5: IDP_PRESENT lifted (BR-TAX-030).
    expect(ISSUE_CODES).toHaveLength(21);
    for (const alert of ROW_ALERTS) expect(text['alert'][alert], alert).toBeTruthy();
    for (const field of DIFFER_FIELDS) expect(text['duplicateField'][field], field).toBeTruthy();
    for (const code of ISSUE_CODES) expect(text['issue'][code], code).toBeTruthy();
    // An issue whose text reads params has a generic text for a reader the API gives them empty ("Visibility").
    for (const code of Object.keys(ISSUE_PARAMS)) expect(text['issueHidden'][code], code).toBeTruthy();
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

  it('labels the fields a duplicate differs in as a Spanish list (fix round of slice 11a-1)', () => {
    const label = (group: string, code: string) => `${group}:${code}`;
    expect(issueParams({ code: 'DUPLICATE_DIFFERS', params: { fields: ['dteType', 'vatCredit'] } }, label)).toEqual({
      fields: 'duplicateField:dteType y duplicateField:vatCredit'
    });
    expect(issueParams({ code: 'DUPLICATE_DIFFERS', params: { fields: ['vatCredit'] } }, label)).toEqual({
      fields: 'duplicateField:vatCredit'
    });
    expect(spanishList(['a', 'b', 'c'])).toBe('a, b y c');
    expect(spanishList([])).toBe('');
  });
});

describe('issueTextKey (UC-INT-003, "Visibility" as widened in the 10b fix round)', () => {
  it('takes the generic text when the params the text reads were left out', () => {
    expect(issueTextKey({ code: 'SUPPLIER_NOT_ACTIVE', params: { status: 'BLOQUEADO' } })).toBe('integrations.issue.SUPPLIER_NOT_ACTIVE');
    expect(issueTextKey({ code: 'SUPPLIER_NOT_ACTIVE', params: {} })).toBe('integrations.issueHidden.SUPPLIER_NOT_ACTIVE');
    expect(issueTextKey({ code: 'VAT_DIFFERS', params: { computed: 1 } })).toBe('integrations.issueHidden.VAT_DIFFERS');
    expect(issueTextKey({ code: 'DUPLICATE_INVOICE', params: {} })).toBe('integrations.issueHidden.DUPLICATE_INVOICE');
    expect(issueTextKey({ code: 'ORDER_MATCH', params: {} })).toBe('integrations.issueHidden.ORDER_MATCH');
    expect(issueTextKey({ code: 'DUPLICATE_DIFFERS', params: {} })).toBe('integrations.issueHidden.DUPLICATE_DIFFERS');
    expect(issueTextKey({ code: 'DUPLICATE_DIFFERS', params: { fields: ['dteType'] } })).toBe('integrations.issue.DUPLICATE_DIFFERS');
    // A code whose text reads nothing keeps it, params or not; an unknown code keeps its own key (it shows raw).
    expect(issueTextKey({ code: 'SUPPLIER_UNKNOWN', params: {} })).toBe('integrations.issue.SUPPLIER_UNKNOWN');
    expect(issueTextKey({ code: 'NO_DEBIT_ACCOUNT', params: {} })).toBe('integrations.issue.NO_DEBIT_ACCOUNT');
    expect(issueTextKey({ code: 'NUEVO', params: {} })).toBe('integrations.issue.NUEVO');
  });
});

describe("the record's prefill (UC-INT-004, M1)", () => {
  const supplier = { id: ID, code: 'PRV-1', legalName: 'X', status: 'ACTIVO' } as DteRowResponse['supplier'];

  it('claims no IVA credit on an FPEQ nor on a file IVA of 0, saying why; a missing IVA is no reason', () => {
    expect(vatCreditOf({ dteType: 'FACT', vat: 12_000 })).toEqual({ vatCredit: true, off: null });
    expect(vatCreditOf({ dteType: 'FACT', vat: null })).toEqual({ vatCredit: true, off: null });
    expect(vatCreditOf({ dteType: 'FACT', vat: undefined })).toEqual({ vatCredit: true, off: null });
    expect(vatCreditOf({ dteType: 'FACT', vat: 0 })).toEqual({ vatCredit: false, off: 'FILE_VAT_ZERO' });
    expect(vatCreditOf({ dteType: 'FPEQ', vat: 0 })).toEqual({ vatCredit: false, off: 'SMALL_TAXPAYER' });
    expect(vatCreditOf({ dteType: 'FPEQ', vat: null })).toEqual({ vatCredit: false, off: 'SMALL_TAXPAYER' });
  });

  it('prefills the form from the row, and not without its supplier', () => {
    const order = { id: 'o1', number: 'OC-1', pendingAmount: 112_000 };
    expect(invoicePrefill(row({ supplier, vat: 0, authorization: null, orders: [order] }))).toEqual({
      supplierId: ID,
      dteType: 'FACT',
      dteSeries: 'A1',
      dteNumber: '1001',
      dteAuthorization: null,
      invoiceDate: '2026-11-03',
      vatCredit: false,
      vatCreditOff: 'FILE_VAT_ZERO',
      order: 'o1',
      suggestedOrders: ['o1'],
      line: { description: 'DTE A1-1001 Papelería El Estudiante', total: 112_000 },
      idp: 0
    });
    // Slice 17-rest stage 5 (BR-TAX-030): the row's IDP is the form's, and the direct line is the total less it.
    expect(invoicePrefill(row({ supplier, orders: [], total: 45_000, idp: 4_700 }))).toMatchObject({
      line: { total: 40_300 },
      idp: 4_700
    });
    expect(invoicePrefill(row({ supplier, orders: [order, { ...order, id: 'o2' }] }))).toMatchObject({ order: null, vatCredit: true });
    // A reader without supplier.read gets no supplier (and no orders without purchase_order.read): nothing to prefill.
    expect(invoicePrefill(row({ supplier: null, orders: [] }))).toBeNull();
  });
});

describe('picking the rows of "Registrar listas" (UC-INT-005, P1)', () => {
  const page = [row({ id: 'a' }), row({ id: 'b', bulkReady: false }), row({ id: 'c' })];

  it('picks the ready rows of a page, and the header box all of them or none', () => {
    expect(pickableIds(page)).toEqual(['a', 'c']);
    expect(pageSelection(['a', 'c'], new Set())).toBe('none');
    expect(pageSelection(['a', 'c'], new Set(['a', 'z']))).toBe('some');
    expect(pageSelection(['a', 'c'], new Set(['c', 'a']))).toBe('all');
    expect(pageSelection([], new Set(['a']))).toBe('none');
    // Picked rows of other pages stay picked.
    expect([...togglePage(['a', 'c'], new Set(['z', 'a']))].sort()).toEqual(['a', 'c', 'z']);
    expect([...togglePage(['a', 'c'], new Set(['z', 'a', 'c']))]).toEqual(['z']);
  });

  it('unpicks the shown rows no longer ready, and every pick when none is ready', () => {
    const picked = new Set(['a', 'b', 'z']);
    expect([...prunePicked(picked, page, 2)]).toEqual(['a', 'z']);
    expect(prunePicked(picked, [row({ id: 'a' })], 2)).toBe(picked);
    expect(prunePicked(picked, page, 0).size).toBe(0);
    const none = new Set<string>();
    expect(prunePicked(none, page, 0)).toBe(none);
  });

  it('records the picked rows still ready, or every ready row when none is picked', () => {
    const ready = [row({ id: 'a' }), row({ id: 'c' }), row({ id: 'd' })];
    expect(bulkPick(ready, new Set())).toEqual({ rows: ready, picked: false, dropped: 0 });
    const picked = bulkPick(ready, new Set(['d', 'a', 'gone']));
    expect(picked.rows.map((item) => item.id)).toEqual(['a', 'd']);
    expect(picked).toMatchObject({ picked: true, dropped: 1 });
    // Every picked row gone: nothing to record, never the whole batch instead.
    expect(bulkPick(ready, new Set(['gone']))).toMatchObject({ rows: [], picked: true, dropped: 1 });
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

  it('sums by supplier, and says no base nor IVA it cannot see (no supplier.read)', () => {
    const expense = (base: number, vat: number) => ({ account: { id: ID, code: '1', name: 'x' }, vatCredit: true, base, vat });
    const rows = [
      row({
        id: 'a',
        total: 112_000,
        supplier: { id: 's1', code: 'P1', legalName: 'Zeta', status: 'ACTIVO' },
        expense: expense(100_000, 12_000)
      }),
      row({ id: 'b', total: 56_000, issuer: { nit: '45871236', name: 'La Económica' }, expense: expense(50_000, 6_000) }),
      row({
        id: 'c',
        total: 224_000,
        supplier: { id: 's1', code: 'P1', legalName: 'Zeta', status: 'ACTIVO' },
        expense: expense(200_000, 24_000)
      })
    ];
    expect(bulkSummary(rows).suppliers).toEqual([
      { nit: '45871236', name: 'La Económica', count: 1, base: 50_000, vat: 6_000, total: 56_000 },
      { nit: '1234567K', name: 'Zeta', count: 2, base: 300_000, vat: 36_000, total: 336_000 }
    ]);
    const hidden = bulkSummary([row({ id: 'a', expense: null }), row({ id: 'b', expense: expense(1, 0) })]);
    expect(hidden).toMatchObject({ count: 2, base: null, vat: null, total: 224_000 });
    expect(hidden.suppliers[0]).toMatchObject({ count: 2, base: null, vat: null, total: 224_000 });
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
    // Slice 14c-1: a supplier's open advances, named in the refusal (UC-INT-005).
    expect(bulkReasonParams({ advances: ['ANT-2026-000001', 'ANT-2026-000002'] })).toEqual({
      advances: 'ANT-2026-000001, ANT-2026-000002'
    });
  });

  it('describes a line as the bulk does, on one line', () => {
    expect(dteLineDescription(row({ issuer: { nit: '1', name: 'A\tB' } }))).toBe('DTE A1-1001 A B');
  });
});
