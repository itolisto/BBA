import { describe, expect, it } from 'vitest';
import {
  IMPORT_TONE,
  appliableAdvances,
  attachableAdvances,
  documentLineAmount,
  documentTotalUsd,
  draftLinesOf,
  draftLinesProblem,
  draftTotalUsd,
  ducaAmountsOk,
  ducaBody,
  ducaVoidOf,
  duplicateProducts,
  importActionsOf,
  importCloseOf,
  importDocumentBody,
  importFileBody,
  importFilePatch,
  importHasContent,
  importListQuery,
  importViewOf,
  lineQuantityOf,
  liveAdvances,
  mayTick,
  merchandiseProducts,
  merchandiseWaitsForDuca,
  reviewedAfterTick,
  usdCentsOf,
  usdText
} from './import-rules';

const ID = '0b6d3c55-6f7e-4f0a-9d3c-1c2b3a4d5e6f';
const ID2 = '1c7e4d66-7a8f-4b1a-8e4d-2d3c4b5e6f70';
const all = () => true;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('IMPORT_TONE', () => {
  it('gives every status a tone', () => {
    expect(IMPORT_TONE).toEqual({ ABIERTO: 'info', CIERRE_SOLICITADO: 'warning', CERRADO: 'success', CANCELADO: 'neutral' });
  });
});

describe('importViewOf', () => {
  it('opens on the data unless another tab is asked for', () => {
    expect(importViewOf(undefined)).toBe('datos');
    expect(importViewOf('costos')).toBe('costos');
    expect(importViewOf('documentos')).toBe('documentos');
    expect(importViewOf('control')).toBe('control');
    expect(importViewOf('otra')).toBe('datos');
  });
});

describe('importListQuery', () => {
  it('reads the URL, dropping what the API would refuse', () => {
    expect(importListQuery({}, 50)).toEqual({ sort: '-fileDate', page: 1, size: 50 });
    expect(
      importListQuery(
        {
          estado: 'CERRADO,ABIERTO,NADA',
          proveedor: ID,
          sucursal: ID2,
          desde: '2026-12-01',
          hasta: '2026-11-01',
          q: ' IMP ',
          orden: 'number',
          pagina: '3'
        },
        20
      )
    ).toEqual({
      status: ['ABIERTO', 'CERRADO'],
      supplierId: ID,
      branchId: ID2,
      from: '2026-12-01',
      q: 'IMP',
      sort: 'number',
      page: 3,
      size: 20
    });
    expect(importListQuery({ proveedor: 'x', sucursal: 'y', desde: '01/12/2026', orden: 'total', pagina: '0' }, 50)).toEqual({
      sort: '-fileDate',
      page: 1,
      size: 50
    });
  });
});

describe('usdCentsOf and lineQuantityOf', () => {
  it('reads dollars as cents with no float step', () => {
    expect(usdCentsOf('1,250.50')).toBe(125_050);
    expect(usdCentsOf('US$ 0.29')).toBe(29);
    expect(usdCentsOf('12')).toBe(1200);
    expect(usdCentsOf('')).toBeNull();
    expect(usdCentsOf('0')).toBeNull();
    expect(usdCentsOf('1.234')).toBeNull();
    expect(usdCentsOf('-5')).toBeNull();
  });

  it('reads a quantity in thousandths, above zero', () => {
    expect(lineQuantityOf('2.5')).toBe(2500);
    expect(lineQuantityOf('0')).toBeNull();
    expect(lineQuantityOf('abc')).toBeNull();
  });
});

describe('the file draft', () => {
  const line = (productId: string | null, quantity = '10', amountUsd = '100') => ({ productId, quantity, amountUsd });

  it('refuses no lines, more than 500 and a product twice', () => {
    expect(draftLinesProblem([])).toBe('EMPTY');
    expect(draftLinesProblem(Array.from({ length: 501 }, (_, i) => line(`p${i}`)))).toBe('TOO_MANY');
    expect(draftLinesProblem([line(ID), line(ID)])).toBe('DUPLICATE_PRODUCT');
    expect(draftLinesProblem([line(ID), line(ID2), line(null)])).toBeNull();
    expect([...duplicateProducts([line(ID), line(ID2), line(ID)])]).toEqual([ID]);
  });

  it('totals the lines it can read', () => {
    expect(draftTotalUsd([line(ID, '1', '10.50'), line(ID2, '1', 'x'), line(null, '1', '2')])).toBe(1250);
  });

  it('builds the body with quantities in thousandths and dollar cents, leaving the empty optionals out', () => {
    const body = importFileBody({
      supplierId: ID,
      branchId: ID2,
      fileDate: '2026-12-10',
      eta: '',
      shipmentRef: '  BL  123 ',
      lines: [line(ID, '2.5', '1,000.00')]
    });
    expect(body).toEqual({
      supplierId: ID,
      branchId: ID2,
      fileDate: '2026-12-10',
      shipmentRef: 'BL 123',
      lines: [{ productId: ID, quantity: 2500, amountUsd: 100_000 }]
    });
  });

  it('patches only what changed', () => {
    const file = {
      eta: '2026-12-20',
      shipmentRef: 'BL1',
      lines: [
        {
          lineNo: 1,
          productId: ID,
          productCode: 'P1',
          productName: 'Uno',
          quantity: 10_000,
          amountUsd: 5000,
          baseGtq: null,
          allocated: null,
          landedTotal: null
        }
      ]
    };
    const same = { eta: '2026-12-20', shipmentRef: 'BL1', lines: [{ productId: ID, quantity: '10', amountUsd: '50' }] };
    expect(importFilePatch(file, same)).toBeNull();
    expect(importFilePatch(file, { ...same, eta: '' })).toEqual({ eta: null });
    expect(importFilePatch(file, { ...same, shipmentRef: '  ' })).toEqual({ shipmentRef: null });
    expect(importFilePatch(file, { ...same, eta: '2026-12-22' })).toEqual({ eta: '2026-12-22' });
    expect(importFilePatch(file, { ...same, lines: [{ productId: ID, quantity: '11', amountUsd: '50' }] })).toEqual({
      lines: [{ productId: ID, quantity: 11_000, amountUsd: 5000 }]
    });
  });
});

describe('what the page allows', () => {
  const advance = (detachedAt: string | null = null) => ({
    advanceId: ID,
    number: 'ANT-2026-000001',
    amount: 100,
    balance: 100,
    applied: 0,
    attachedAt: '2026-12-10T10:00:00Z',
    detachedAt,
    detachedReason: null
  });
  const empty = { status: 'ABIERTO' as const, duca: null, documentCount: 0, advances: [] };

  it('knows when a file holds something', () => {
    expect(importHasContent(empty)).toBe(false);
    expect(importHasContent({ ...empty, documentCount: 1 })).toBe(true);
    expect(importHasContent({ ...empty, advances: [advance()] })).toBe(true);
    expect(importHasContent({ ...empty, advances: [advance('2026-12-11T10:00:00Z')] })).toBe(false);
    expect(liveAdvances({ advances: [advance(), advance('2026-12-11T10:00:00Z')] })).toHaveLength(1);
  });

  it('lets an empty open file be changed, cancelled and given its DUCA', () => {
    expect(importActionsOf(empty, all)).toEqual({
      edit: true,
      editLines: true,
      cancel: true,
      recordDuca: true,
      attach: true,
      detach: true,
      document: true,
      review: true
    });
  });

  it('closes the lines and the cancellation once it holds something, and the DUCA once it has one', () => {
    const held = importActionsOf({ ...empty, documentCount: 2 }, all);
    expect(held.edit).toBe(true);
    expect(held.editLines).toBe(false);
    expect(held.cancel).toBe(false);
    const duca = { id: ID, status: 'CONTABILIZADA', createdBy: ID } as never;
    expect(importActionsOf({ ...empty, duca }, all).recordDuca).toBe(false);
  });

  it('offers nothing on a file that is not open, and by permission', () => {
    for (const status of ['CIERRE_SOLICITADO', 'CERRADO', 'CANCELADO'] as const) {
      const actions = importActionsOf({ ...empty, status }, all);
      expect(Object.values(actions).every((shown) => shown === false)).toBe(true);
    }
    const reader = importActionsOf(empty, only('import_file.read'));
    expect(Object.values(reader).every((shown) => shown === false)).toBe(true);
    const accountant = importActionsOf(empty, only('supplier_invoice.post'));
    expect(accountant).toMatchObject({ recordDuca: true, document: true, edit: false, cancel: false, attach: false });
  });
});

describe('ducaVoidOf', () => {
  const live = { status: 'CONTABILIZADA' as const, createdBy: ID };
  const open = { status: 'ABIERTO' as const };

  it('shows the void for its holder and bars whoever recorded the DUCA', () => {
    expect(ducaVoidOf(open, live, ID2, all)).toEqual({ show: true, barred: false, paid: false });
    expect(ducaVoidOf(open, live, ID, all)).toEqual({ show: true, barred: true, paid: false });
    expect(ducaVoidOf(open, live, null, all)).toEqual({ show: true, barred: false, paid: false });
    // A payment to SAT that holds the DUCA bars the void whoever asks.
    const held = { ...live, payment: { id: ID, number: 'PSA-2026-000001', status: 'PENDIENTE_APROBACION' as const } };
    expect(ducaVoidOf(open, held, ID2, all)).toEqual({ show: true, barred: true, paid: true });
  });

  it('hides it without the permission, on an annulled DUCA, without one, or when the file is not open', () => {
    expect(ducaVoidOf(open, live, ID2, only('supplier_invoice.post'))).toEqual({ show: false });
    expect(ducaVoidOf(open, { ...live, status: 'ANULADA' }, ID2, all)).toEqual({ show: false });
    expect(ducaVoidOf(open, null, ID2, all)).toEqual({ show: false });
    expect(ducaVoidOf({ status: 'CERRADO' }, live, ID2, all)).toEqual({ show: false });
  });
});

describe('the rubros', () => {
  const rubro = (name: string, reviewed: boolean, documents = 0) => ({
    rubro: name as never,
    reviewed,
    documents,
    amountUsd: 0,
    amountGtq: 0
  });

  it('sends every cost ticked after the click, since the patch replaces the set', () => {
    const rubros = [rubro('MERCADERIA', false), rubro('SEGURO', true), rubro('DAI', false), rubro('OTROS_COSTOS', true)];
    expect(reviewedAfterTick(rubros, 'DAI', true)).toEqual(['SEGURO', 'DAI', 'OTROS_COSTOS']);
    expect(reviewedAfterTick(rubros, 'SEGURO', false)).toEqual(['OTROS_COSTOS']);
    expect(reviewedAfterTick(rubros, 'MERCADERIA', true)).toEqual(['SEGURO', 'OTROS_COSTOS']);
  });

  it('lets a tick change only on a cost with no document, for who may review', () => {
    expect(mayTick(rubro('SEGURO', false), { review: true })).toBe(true);
    expect(mayTick(rubro('SEGURO', false, 1), { review: true })).toBe(false);
    expect(mayTick(rubro('MERCADERIA', false), { review: true })).toBe(false);
    expect(mayTick(rubro('SEGURO', false), { review: false })).toBe(false);
  });
});

describe('the DUCA body', () => {
  it('keeps the number on one line and an empty amount at 0', () => {
    expect(ducaBody({ ducaNumber: ' 4-  88 ', ducaDate: '2026-12-10', dai: 12_345, iva: null })).toEqual({
      ducaNumber: '4- 88',
      ducaDate: '2026-12-10',
      dai: 12_345,
      iva: 0
    });
    expect(ducaAmountsOk({ dai: null, iva: null })).toBe(false);
    expect(ducaAmountsOk({ dai: 0, iva: 1 })).toBe(true);
  });
});

describe('attachableAdvances', () => {
  const advance = (id: string, over: Record<string, unknown> = {}) =>
    ({ id, kind: 'IMPORTACION', status: 'PAGADO', balance: 500, supplier: { id: ID }, ...over }) as never;

  it('takes the file supplier paid import advances with a balance, not already attached', () => {
    const file = {
      supplierId: ID,
      advances: [
        { advanceId: ID2, number: 'A', amount: 1, balance: 1, applied: 0, attachedAt: 'x', detachedAt: null, detachedReason: null }
      ]
    };
    const found = attachableAdvances(
      [
        advance('a1'),
        advance(ID2),
        advance('a3', { kind: 'PROVEEDOR' }),
        advance('a4', { status: 'PENDIENTE_PAGO' }),
        advance('a5', { balance: 0 }),
        advance('a6', { supplier: { id: ID2 } })
      ],
      file
    );
    expect(found.map((item) => item.id)).toEqual(['a1']);
  });
});

describe('the import document', () => {
  it('reads a line amount as quantity times the dollar price, rounded half up', () => {
    expect(documentLineAmount({ quantity: '2.5', unitPriceUsd: '10.01' })).toBe(2503);
    expect(documentLineAmount({ quantity: '', unitPriceUsd: '10' })).toBeNull();
    expect(
      documentTotalUsd([
        { quantity: '1', unitPriceUsd: '10' },
        { quantity: '2', unitPriceUsd: '5.50' },
        { quantity: 'x', unitPriceUsd: '1' }
      ])
    ).toBe(2100);
  });

  it('builds a USD NOFEL body of IMPORTACION lines: the merchandise names its product, a cost names none', () => {
    const body = importDocumentBody({
      supplierId: ID,
      branchId: ID2,
      importFileId: ID2,
      dteSeries: ' A ',
      dteNumber: '77',
      invoiceDate: '2026-12-10',
      notes: ' ',
      supportFileId: ID,
      lines: [
        { rubro: 'MERCADERIA', productId: ID, quantity: '10', unitPriceUsd: '5' },
        { rubro: 'FLETE_INTERNACIONAL', productId: ID, quantity: '1', unitPriceUsd: '300.25' }
      ]
    });
    expect(body).toEqual({
      supplierId: ID,
      branchId: ID2,
      currency: 'USD',
      dteType: 'NOFEL',
      dteSeries: 'A',
      dteNumber: '77',
      invoiceDate: '2026-12-10',
      vatCredit: false,
      importFileId: ID2,
      supportFileId: ID,
      lines: [
        { kind: 'IMPORTACION', rubro: 'MERCADERIA', productId: ID, quantity: 10_000, unitPrice: 500 },
        { kind: 'IMPORTACION', rubro: 'FLETE_INTERNACIONAL', quantity: 1000, unitPrice: 30_025 }
      ]
    });
  });

  it('leaves the file out when none is chosen', () => {
    const body = importDocumentBody({
      supplierId: ID,
      branchId: ID2,
      importFileId: null,
      dteSeries: 'A',
      dteNumber: '1',
      invoiceDate: '2026-12-10',
      notes: '',
      supportFileId: null,
      lines: [{ rubro: 'SEGURO', productId: null, quantity: '1', unitPriceUsd: '1' }]
    });
    expect('importFileId' in body).toBe(false);
    expect('supportFileId' in body).toBe(false);
  });

  it('sends the dimensions of a cost after the close only when they are chosen', () => {
    const draft = {
      supplierId: ID,
      branchId: ID2,
      importFileId: ID,
      dteSeries: 'A',
      dteNumber: '1',
      invoiceDate: '2026-12-10',
      notes: '',
      supportFileId: null,
      lines: [{ rubro: 'SEGURO' as const, productId: null, quantity: '1', unitPriceUsd: '1' }]
    };
    const bare = importDocumentBody({ ...draft, costCenterId: null, businessLineId: null });
    expect('costCenterId' in bare).toBe(false);
    expect('businessLineId' in bare).toBe(false);
    const dimensioned = importDocumentBody({ ...draft, costCenterId: ID, businessLineId: ID2 });
    expect(dimensioned.costCenterId).toBe(ID);
    expect(dimensioned.businessLineId).toBe(ID2);
  });

  it('limits a file document merchandise to the file products and warns while the DUCA is missing', () => {
    const options = [{ value: ID }, { value: ID2 }];
    expect(merchandiseProducts(options, null)).toHaveLength(2);
    expect(merchandiseProducts(options, { lines: [{ productId: ID2 }] as never })).toEqual([{ value: ID2 }]);
    expect(merchandiseWaitsForDuca({ rate: null }, [{ rubro: 'MERCADERIA' }])).toBe(true);
    expect(merchandiseWaitsForDuca({ rate: '7.65' }, [{ rubro: 'MERCADERIA' }])).toBe(false);
    expect(merchandiseWaitsForDuca({ rate: null }, [{ rubro: 'SEGURO' }])).toBe(false);
    expect(merchandiseWaitsForDuca(null, [{ rubro: 'MERCADERIA' }])).toBe(false);
  });

  it('writes dollar cents back as the field reads them, and a stored file as a draft', () => {
    expect(usdText(125050)).toBe('1250.50');
    expect(usdText(5)).toBe('0.05');
    expect(usdText(100)).toBe('1.00');
    const draft = draftLinesOf({ lines: [{ productId: ID, quantity: 10000, amountUsd: 25000 }] as never });
    expect(draft).toEqual([{ productId: ID, quantity: '10', amountUsd: '250.00' }]);
  });
});

describe('importCloseOf', () => {
  const all = () => true;
  it('asks for the close on an open file for who holds the code', () => {
    expect(importCloseOf({ status: 'ABIERTO' }, ID, all).request).toBe(true);
    expect(importCloseOf({ status: 'ABIERTO' }, ID, () => false).request).toBe(false);
    expect(importCloseOf({ status: 'CERRADO' }, ID, all)).toEqual({ request: false, decide: false, barred: false });
  });

  it('lets another person decide a requested close, never its requester', () => {
    const requested = { status: 'CIERRE_SOLICITADO', closeRequestedBy: 'u-1' } as const;
    expect(importCloseOf(requested, 'u-2', all)).toEqual({ request: false, decide: true, barred: false });
    expect(importCloseOf(requested, 'u-1', all)).toEqual({ request: false, decide: false, barred: true });
    expect(importCloseOf(requested, 'u-2', (code) => code === 'import_file.close').decide).toBe(false);
  });
});

describe('appliableAdvances (slice 16f-a)', () => {
  const row = (advanceId: string, over: Record<string, unknown> = {}) => ({
    advanceId,
    number: advanceId,
    amount: 10,
    balance: 10,
    applied: 0,
    attachedAt: 'x',
    detachedAt: null,
    detachedReason: null,
    ...over
  });

  it('offers the live advances of an open file that still hold a balance', () => {
    const file = {
      status: 'ABIERTO',
      advances: [row('a1'), row('a2', { balance: 0 }), row('a3', { detachedAt: 'y', detachedReason: 'z' })]
    } as never;
    expect(appliableAdvances(file).map((advance) => advance.advanceId)).toEqual(['a1']);
  });

  it('offers none for a closed file or no file (a cost after the close applies none)', () => {
    expect(appliableAdvances({ status: 'CERRADO', advances: [row('a1')] } as never)).toEqual([]);
    expect(appliableAdvances(null)).toEqual([]);
  });

  it('puts the advance in the body only with a file', () => {
    const draft = {
      supplierId: 's',
      branchId: 'b',
      importFileId: 'f',
      advanceId: 'a1',
      dteSeries: 'A',
      dteNumber: '1',
      invoiceDate: '2026-12-01',
      notes: '',
      supportFileId: null,
      lines: []
    };
    expect(importDocumentBody(draft).advanceId).toBe('a1');
    expect(importDocumentBody({ ...draft, importFileId: null }).advanceId).toBeUndefined();
  });
});
