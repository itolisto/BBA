import type {
  AdvanceResponse,
  DucaRequest,
  DucaResponse,
  ImportAdvanceResponse,
  ImportFileLineRequest,
  ImportFilePatchRequest,
  ImportFileRequest,
  ImportFileResponse,
  ImportRubroResponse,
  SupplierInvoiceLineRequest,
  SupplierInvoiceRequest
} from '@bba/api';
import { type StatusTone, parseMoney, parseQuantity, quantityText } from '@bba/ui';
import { dateFilterOf, idFilterOf, orderPageOf } from './order-rules';

/**
 * Slice 16c: the import files (UC-PUR-020..026, UC-PUR-030, UC-PUR-031; BR-PUR-015..017, BR-PUR-021, BR-PUR-022), their DUCA and the
 * import document of a supplier from abroad, as the web shows and sends them. Money is integer cents (quetzales for the DAI and the
 * IVA, dollar cents for the lines), quantities thousandths, the rate a decimal string kept as the API sent it.
 */
export type ImportStatus = ImportFileResponse['status'];
export type DucaStatus = DucaResponse['status'];
export type ImportRubro = ImportRubroResponse['rubro'];

/** The status chips of the list, in the file's life order (BR-PUR-015). */
export const IMPORT_STATUSES: readonly ImportStatus[] = ['ABIERTO', 'CIERRE_SOLICITADO', 'CERRADO', 'CANCELADO'];

/** The status tones of components.md, "Status tone table". */
export const IMPORT_TONE: Readonly<Record<ImportStatus, StatusTone>> = {
  ABIERTO: 'info',
  CIERRE_SOLICITADO: 'warning',
  CERRADO: 'success',
  CANCELADO: 'neutral'
};

export const DUCA_TONE: Readonly<Record<DucaStatus, StatusTone>> = { CONTABILIZADA: 'success', ANULADA: 'neutral' };

/** BR-PUR-016: the merchandise and the seven costs, in the order the file's costs tab lists them. */
export const MERCHANDISE: ImportRubro = 'MERCADERIA';
export const COST_RUBROS: readonly ImportRubro[] = [
  'FLETE_INTERNACIONAL',
  'SEGURO',
  'DAI',
  'AGENTE_ADUANERO',
  'TRANSPORTE_LOCAL',
  'IMPUESTOS_NO_RECUPERABLES',
  'OTROS_COSTOS'
];
export const RUBROS: readonly ImportRubro[] = [MERCHANDISE, ...COST_RUBROS];

/** UC-PUR-020: the sortable fields, newest file date first by default. */
export const IMPORT_SORTS = ['-fileDate', 'fileDate', '-number', 'number', '-status', 'status'] as const;
export const DEFAULT_IMPORT_SORT = '-fileDate';

/** The limits of the bodies (UC-PUR-022 E1, UC-PUR-024 E1, UC-PUR-030 E3). */
export const MAX_IMPORT_LINES = 500;
export const MAX_IMPORT_AMOUNT = 1_000_000_000_000;
export const SHIPMENT_LENGTH = 80;
export const DUCA_NUMBER_LENGTH = 40;
export const IMPORT_REASON_LENGTH = 500;
export const IMPORT_SEARCH_LENGTH = 50;
/** No exchange rate is stored before the first day of the books (the advances' and invoices' first date too). */
export const FIRST_IMPORT_DATE = '2026-01-01';

/** `vista=`: the page's four tabs (slice 16d added "Control"). */
export type ImportView = 'datos' | 'costos' | 'documentos' | 'control';

export function importViewOf(vista: string | undefined): ImportView {
  return vista === 'costos' || vista === 'documentos' || vista === 'control' ? vista : 'datos';
}

/** The list's state as the URL holds it (`?estado=&proveedor=&sucursal=&desde=&hasta=&q=&orden=&pagina=`). */
export interface ImportListUrl {
  readonly estado?: string;
  readonly proveedor?: string;
  readonly sucursal?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface ImportQuery {
  status?: ImportStatus[];
  supplierId?: string;
  branchId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function importSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, IMPORT_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function importStatusFilterOf(estado: string | undefined): ImportStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return IMPORT_STATUSES.filter((status) => asked.has(status));
}

export function importSortOf(orden: string | undefined): string {
  return (IMPORT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_IMPORT_SORT;
}

/** The query for the URL's state; a malformed value is left out (the API would refuse it), and a range turned round is left half. */
export function importListQuery(url: ImportListUrl, size: number): ImportQuery {
  const status = importStatusFilterOf(url.estado);
  const supplier = idFilterOf(url.proveedor);
  const branch = idFilterOf(url.sucursal);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = importSearchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(branch ? { branchId: branch } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: importSortOf(url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** A reason or a reference typed on one line (the API refuses a line break, `INVALID_FORMAT`). */
export function oneLine(text: string): string {
  return text.replace(/\s+/g, ' ').trim();
}

// ---- the file's form --------------------------------------------------------------------------------------------------------------

/** One line of the file's form: the product, its quantity as typed (thousandths) and its amount in US dollars as typed. */
export interface DraftImportLine {
  readonly productId: string | null;
  readonly quantity: string;
  readonly amountUsd: string;
}

/** A quantity in thousandths, above 0 and within the limit, or null (UC-PUR-022 E1). */
export function lineQuantityOf(text: string): number | null {
  const value = parseQuantity(text);
  return value === null || value < 1 || value > MAX_IMPORT_AMOUNT ? null : value;
}

/**
 * An amount in US dollars typed with up to two decimals, as dollar cents, or null when it is empty, not an amount, zero or above
 * the limit. No float step: the same reader as the quetzal fields (`parseMoney`).
 */
export function usdCentsOf(text: string): number | null {
  const cents = parseMoney(text.replace(/^(US)?\$\s*/i, ''));
  return typeof cents === 'number' && cents >= 1 && cents <= MAX_IMPORT_AMOUNT ? cents : null;
}

/** Dollar cents as the text the form's field reads back (`125050` is `1250.50`): integer arithmetic only. */
export function usdText(cents: number): string {
  const whole = Math.floor(cents / 100);
  return `${whole}.${String(cents - whole * 100).padStart(2, '0')}`;
}

/** The lines of a stored file as the form's draft holds them. */
export function draftLinesOf(file: Pick<ImportFileResponse, 'lines'>): DraftImportLine[] {
  return file.lines.map((line) => ({
    productId: line.productId,
    quantity: quantityText(line.quantity),
    amountUsd: usdText(line.amountUsd)
  }));
}

export type DraftLinesProblem = 'EMPTY' | 'TOO_MANY' | 'DUPLICATE_PRODUCT';

/** What keeps the lines from being sent (UC-PUR-022 E1): none, more than 500, or a product twice (`NOT_UNIQUE`). */
export function draftLinesProblem(lines: readonly Pick<DraftImportLine, 'productId'>[]): DraftLinesProblem | null {
  if (lines.length === 0) return 'EMPTY';
  if (lines.length > MAX_IMPORT_LINES) return 'TOO_MANY';
  const products = lines.map((line) => line.productId).filter((id): id is string => !!id);
  return new Set(products).size < products.length ? 'DUPLICATE_PRODUCT' : null;
}

/** The product ids chosen more than once, so the form can name the lines. */
export function duplicateProducts(lines: readonly Pick<DraftImportLine, 'productId'>[]): ReadonlySet<string> {
  const seen = new Set<string>();
  const twice = new Set<string>();
  for (const line of lines) {
    if (!line.productId) continue;
    if (seen.has(line.productId)) twice.add(line.productId);
    seen.add(line.productId);
  }
  return twice;
}

/** The lines of a body: quantity and amount read once; a line that cannot be read is sent as 0, which the API refuses by its field. */
export function importLinesBody(lines: readonly DraftImportLine[]): ImportFileLineRequest[] {
  return lines.map((line) => ({
    productId: line.productId ?? '',
    quantity: lineQuantityOf(line.quantity) ?? 0,
    amountUsd: usdCentsOf(line.amountUsd) ?? 0
  }));
}

/** The file's total in dollar cents, over the lines that can be read. */
export function draftTotalUsd(lines: readonly Pick<DraftImportLine, 'amountUsd'>[]): number {
  return lines.reduce((total, line) => total + (usdCentsOf(line.amountUsd) ?? 0), 0);
}

export interface DraftImportFile {
  readonly supplierId: string;
  readonly branchId: string;
  readonly fileDate: string;
  readonly eta: string;
  readonly shipmentRef: string;
  readonly lines: readonly DraftImportLine[];
}

/** UC-PUR-022's body: the shipment reference on one line, an empty optional left out. */
export function importFileBody(draft: DraftImportFile): ImportFileRequest {
  const shipment = oneLine(draft.shipmentRef);
  return {
    supplierId: draft.supplierId,
    branchId: draft.branchId,
    fileDate: draft.fileDate,
    ...(draft.eta ? { eta: draft.eta } : {}),
    ...(shipment ? { shipmentRef: shipment } : {}),
    lines: importLinesBody(draft.lines)
  };
}

/**
 * UC-PUR-023's merge patch: only what changed. The expected arrival and the shipment are sent when they differ from the file's (`null`
 * clears), the lines only when the person changed them (a file with content refuses them, `PUR_IMPORT_NOT_EMPTY`). Nothing changed
 * is `null`: no request.
 */
export function importFilePatch(
  file: Pick<ImportFileResponse, 'eta' | 'shipmentRef' | 'lines'>,
  draft: Pick<DraftImportFile, 'eta' | 'shipmentRef' | 'lines'>
): ImportFilePatchRequest | null {
  const patch: ImportFilePatchRequest = {};
  const eta = draft.eta === '' ? null : draft.eta;
  if (eta !== (file.eta ?? null)) patch.eta = eta;
  const shipment = oneLine(draft.shipmentRef) || null;
  if (shipment !== (file.shipmentRef ?? null)) patch.shipmentRef = shipment;
  const lines = importLinesBody(draft.lines);
  const same =
    lines.length === file.lines.length &&
    lines.every((line, index) => {
      const stored = file.lines[index];
      return line.productId === stored.productId && line.quantity === stored.quantity && line.amountUsd === stored.amountUsd;
    });
  if (!same) patch.lines = lines;
  return Object.keys(patch).length === 0 ? null : patch;
}

// ---- what the page allows ---------------------------------------------------------------------------------------------------------

/** The advances of the file that still count in it (not detached). */
export function liveAdvances(file: Pick<ImportFileResponse, 'advances'>): ImportAdvanceResponse[] {
  return file.advances.filter((advance) => !advance.detachedAt);
}

/** BR-PUR-015: a file holds something while it has a DUCA, a live document or an attached advance; then it is neither cancelled nor its lines changed. */
export function importHasContent(file: Pick<ImportFileResponse, 'duca' | 'documentCount' | 'advances'>): boolean {
  return !!file.duca || file.documentCount > 0 || liveAdvances(file).length > 0;
}

/** An action of the file's page: hidden, or shown (the API decides again). */
export interface ImportActions {
  /** "Editar" the expected arrival, the shipment and (while empty) the lines (UC-PUR-023). */
  readonly edit: boolean;
  /** The lines of the change page: only while the file holds nothing. */
  readonly editLines: boolean;
  /** "Cancelar expediente" (UC-PUR-030): open and empty. */
  readonly cancel: boolean;
  /** "Registrar DUCA" (UC-PUR-024): open, no live DUCA. */
  readonly recordDuca: boolean;
  /** "Asociar anticipo" (UC-PUR-031). */
  readonly attach: boolean;
  /** "Desasociar" on an attached advance (UC-PUR-026). */
  readonly detach: boolean;
  /** "Registrar documento" of the file (UC-PAY-003 as revised): an open file, for who posts invoices. */
  readonly document: boolean;
  /** The cost rubros' "revisado" ticks (UC-PUR-023 `rubrosReviewed`). */
  readonly review: boolean;
}

export function importActionsOf(
  file: Pick<ImportFileResponse, 'status' | 'duca' | 'documentCount' | 'advances'>,
  can: (permission: string) => boolean
): ImportActions {
  const open = file.status === 'ABIERTO';
  const writer = open && can('import_file.create');
  return {
    edit: writer,
    editLines: writer && !importHasContent(file),
    cancel: writer && !importHasContent(file),
    recordDuca: open && !file.duca && can('supplier_invoice.post'),
    attach: writer,
    detach: writer,
    document: open && can('supplier_invoice.post'),
    review: writer
  };
}

/** The close's buttons (UC-PUR-027..029, slice 16d): the API decides each again. */
export interface ImportCloseActions {
  /** "Solicitar cierre": an open file, for who holds `import_file.close`. */
  readonly request: boolean;
  /** "Aprobar cierre" and "Rechazar cierre": a requested file, for another holder of `import_file.approve` (BR-APR-002). */
  readonly decide: boolean;
  /** Whether the requester sees why the decision is not theirs. */
  readonly barred: boolean;
}

export function importCloseOf(
  file: Pick<ImportFileResponse, 'status' | 'closeRequestedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): ImportCloseActions {
  const requested = file.status === 'CIERRE_SOLICITADO';
  const mine = me !== null && file.closeRequestedBy === me;
  return {
    request: file.status === 'ABIERTO' && can('import_file.close'),
    decide: requested && can('import_file.approve') && !mine,
    barred: requested && can('import_file.approve') && mine
  };
}

/**
 * "Anular DUCA" (UC-PUR-025): on a live DUCA of an open file for who holds `supplier_invoice.void`, disabled for whoever recorded it
 * (BR-APR-007, E1: `JRN_VOID_BY_AUTHOR`).
 */
export type DucaVoidState = { readonly show: false } | { readonly show: true; readonly barred: boolean; readonly paid: boolean };

export function ducaVoidOf(
  file: Pick<ImportFileResponse, 'status'>,
  duca: Pick<DucaResponse, 'status' | 'createdBy' | 'payment'> | null | undefined,
  me: string | null,
  can: (permission: string) => boolean
): DucaVoidState {
  if (!duca || duca.status !== 'CONTABILIZADA' || file.status !== 'ABIERTO' || !can('supplier_invoice.void')) return { show: false };
  // Slice 16f: a payment to SAT that is pending or posted holds the DUCA (PUR_DUCA_PAID).
  const paid = !!duca.payment;
  return { show: true, barred: paid || (me !== null && me === duca.createdBy), paid };
}

/**
 * The rubros ticked reviewed once [rubro] is clicked: `rubrosReviewed` replaces the whole set (UC-PUR-023), so the patch carries every
 * cost rubro ticked after the click. The merchandise is never ticked, and a rubro with a document is reviewed by its document.
 */
export function reviewedAfterTick(
  rubros: readonly Pick<ImportRubroResponse, 'rubro' | 'reviewed'>[],
  rubro: ImportRubro,
  on: boolean
): ImportRubro[] {
  const ticked = new Set(rubros.filter((item) => item.reviewed && item.rubro !== MERCHANDISE).map((item) => item.rubro));
  if (rubro === MERCHANDISE) return COST_RUBROS.filter((item) => ticked.has(item));
  if (on) ticked.add(rubro);
  else ticked.delete(rubro);
  return COST_RUBROS.filter((item) => ticked.has(item));
}

/** Whether a rubro's tick may be changed: a cost with no live document, on a file that allows it. */
export function mayTick(rubro: Pick<ImportRubroResponse, 'rubro' | 'documents'>, actions: Pick<ImportActions, 'review'>): boolean {
  return actions.review && rubro.rubro !== MERCHANDISE && rubro.documents === 0;
}

/** The sum of a column of the rubros (dollar cents or quetzal cents), for the footer. */
export function rubroTotal(rubros: readonly ImportRubroResponse[], field: 'amountUsd' | 'amountGtq'): number {
  return rubros.reduce((total, item) => total + item[field], 0);
}

// ---- the DUCA's form ---------------------------------------------------------------------------------------------------------------

export interface DraftDuca {
  readonly ducaNumber: string;
  readonly ducaDate: string;
  readonly dai: number | null;
  readonly iva: number | null;
}

/** UC-PUR-024's body: the number on one line, the DAI and the IVA in quetzal cents (an empty one is 0). */
export function ducaBody(draft: DraftDuca): DucaRequest {
  return { ducaNumber: oneLine(draft.ducaNumber), ducaDate: draft.ducaDate, dai: draft.dai ?? 0, iva: draft.iva ?? 0 };
}

/** The DAI and the IVA together above 0 (UC-PUR-024 E1). */
export function ducaAmountsOk(draft: Pick<DraftDuca, 'dai' | 'iva'>): boolean {
  return (draft.dai ?? 0) + (draft.iva ?? 0) > 0;
}

// ---- the advances that may be attached ---------------------------------------------------------------------------------------------

/**
 * UC-PUR-031: an import advance of the file's supplier, paid and with a balance, not already attached to a live line of this file.
 * (The API refuses one attached to another file, `PUR_IMPORT_ADVANCE_ATTACHED`.)
 */
export function attachableAdvances(
  advances: readonly AdvanceResponse[],
  file: Pick<ImportFileResponse, 'advances' | 'supplierId'>
): AdvanceResponse[] {
  const attached = new Set(liveAdvances(file).map((advance) => advance.advanceId));
  return advances.filter(
    (advance) =>
      advance.kind === 'IMPORTACION' &&
      advance.status === 'PAGADO' &&
      advance.balance > 0 &&
      !attached.has(advance.id) &&
      advance.supplier.id === file.supplierId
  );
}

// ---- the import document (UC-PAY-003 as revised, slices 16b and 16c) ---------------------------------------------------------------

/** One line of an import document as the person fills it: the rubro, the product for the merchandise, the quantity and the dollar price. */
export interface DraftImportDocumentLine {
  readonly rubro: ImportRubro | null;
  readonly productId: string | null;
  readonly quantity: string;
  readonly unitPriceUsd: string;
}

export const MAX_DOCUMENT_LINES = 50;

/** A line's amount in dollar cents (quantity in thousandths times the price in cents over 1000, rounded half up), or null while unreadable. */
export function documentLineAmount(line: Pick<DraftImportDocumentLine, 'quantity' | 'unitPriceUsd'>): number | null {
  const quantity = lineQuantityOf(line.quantity);
  const price = usdCentsOf(line.unitPriceUsd);
  if (quantity === null || price === null) return null;
  return Number((BigInt(quantity) * BigInt(price) + 500n) / 1000n);
}

export function documentTotalUsd(lines: readonly Pick<DraftImportDocumentLine, 'quantity' | 'unitPriceUsd'>[]): number {
  return lines.reduce((total, line) => total + (documentLineAmount(line) ?? 0), 0);
}

export interface DraftImportDocument {
  readonly supplierId: string;
  readonly branchId: string;
  readonly importFileId: string | null;
  /** An import advance attached, live, to the open file, applied by the document (BR-PAY-032, slice 16f-a). */
  readonly advanceId?: string | null;
  readonly dteSeries: string;
  readonly dteNumber: string;
  readonly invoiceDate: string;
  readonly notes: string;
  readonly supportFileId: string | null;
  /** A cost after a file's close is dimensioned by the document (BR-PUR-024): the sold part's line carries them. */
  readonly costCenterId?: string | null;
  readonly businessLineId?: string | null;
  readonly lines: readonly DraftImportDocumentLine[];
}

/**
 * The body of an import document (UC-PAY-003 revision 16b and 16c): `USD`, a `NOFEL` with its support and no IVA credit, every line
 * `IMPORTACION` with its rubro; the merchandise names its product, a cost names none and no account. `importFileId` goes only when
 * a file is chosen.
 */
export function importDocumentBody(draft: DraftImportDocument): SupplierInvoiceRequest {
  const notes = draft.notes.trim();
  const lines: SupplierInvoiceLineRequest[] = draft.lines.map((line) => ({
    kind: 'IMPORTACION',
    rubro: line.rubro ?? '',
    ...(line.rubro === MERCHANDISE && line.productId ? { productId: line.productId } : {}),
    quantity: lineQuantityOf(line.quantity) ?? 0,
    unitPrice: usdCentsOf(line.unitPriceUsd) ?? 0
  }));
  return {
    supplierId: draft.supplierId,
    branchId: draft.branchId,
    currency: 'USD',
    dteType: 'NOFEL',
    dteSeries: draft.dteSeries.trim(),
    dteNumber: draft.dteNumber.trim(),
    invoiceDate: draft.invoiceDate,
    vatCredit: false,
    ...(draft.importFileId ? { importFileId: draft.importFileId } : {}),
    ...(draft.importFileId && draft.advanceId ? { advanceId: draft.advanceId } : {}),
    ...(draft.supportFileId ? { supportFileId: draft.supportFileId } : {}),
    ...(draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(notes ? { notes } : {}),
    lines
  };
}

/**
 * The products a merchandise line of a file's document may name: the file's own lines (BR-PUR-022: `REFERENCE_NOT_ALLOWED` on
 * `lines[n].productId` otherwise); with no file, any.
 */
export function merchandiseProducts<T extends { readonly value: string }>(
  options: readonly T[],
  file: Pick<ImportFileResponse, 'lines'> | null
): T[] {
  if (!file) return [...options];
  const ids = new Set(file.lines.map((line) => line.productId));
  return options.filter((option) => ids.has(option.value));
}

/**
 * The advances an open file's document may apply (slice 16f-a): attached, live and still holding a balance. A closed file takes a
 * cost with no advance (BR-PUR-024).
 */
export function appliableAdvances(file: Pick<ImportFileResponse, 'status' | 'advances'> | null): ImportAdvanceResponse[] {
  if (!file || file.status !== 'ABIERTO') return [];
  return liveAdvances(file).filter((advance) => advance.balance > 0);
}

/** The documents' link target: the file's rate is its DUCA's, so merchandise waits for it (BR-PUR-022). */
export function merchandiseWaitsForDuca(
  file: Pick<ImportFileResponse, 'rate'> | null,
  lines: readonly Pick<DraftImportDocumentLine, 'rubro'>[]
): boolean {
  return !!file && !file.rate && lines.some((line) => line.rubro === MERCHANDISE);
}
