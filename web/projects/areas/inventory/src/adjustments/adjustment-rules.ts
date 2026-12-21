import type {
  StockAdjustmentLineRequest,
  StockAdjustmentLineResponse,
  StockAdjustmentRequest,
  StockAdjustmentResponse,
  StockAdjustmentSummary,
  StockAdjustmentValueRequest
} from '@bba/api';
import type { StatusTone, StepperStep } from '@bba/ui';

/** The three states of a stock adjustment (BR-INV-030): requested, then applied or rejected; never changed after. */
export type AdjustmentStatus = StockAdjustmentSummary['status'];
export type AdjustmentReason = StockAdjustmentSummary['reason'];
export type AdjustmentDirection = StockAdjustmentLineResponse['direction'];

export const ADJUSTMENT_STATUSES: readonly AdjustmentStatus[] = ['PENDIENTE', 'APLICADO', 'RECHAZADO'];
export const ADJUSTMENT_DIRECTIONS: readonly AdjustmentDirection[] = ['ENTRADA', 'SALIDA'];

/** The tone of each state (components.md, "Status tone table"), as a transfer's: waiting, done, refused. */
export const ADJUSTMENT_TONE: Record<AdjustmentStatus, StatusTone> = {
  PENDIENTE: 'warning',
  APLICADO: 'success',
  RECHAZADO: 'danger'
};

/** What a reason's lines do, and the extra it names (UseCase-INV.md, "The stock adjustments", the reasons' table; BR-INV-030). */
export interface ReasonRule {
  /** `BOTH`: the exchange with a supplier, each line choosing, at least one of each. */
  readonly lines: AdjustmentDirection | 'BOTH';
  readonly extra: 'supplier' | 'countReference' | 'consumptionAccount' | null;
}

export const REASON_RULES: Readonly<Record<AdjustmentReason, ReasonRule>> = {
  REGALIA_PROVEEDOR: { lines: 'ENTRADA', extra: 'supplier' },
  SOBRANTE_CONTEO: { lines: 'ENTRADA', extra: 'countReference' },
  PRODUCTO_VENCIDO: { lines: 'SALIDA', extra: null },
  PRODUCTO_DANADO: { lines: 'SALIDA', extra: null },
  FALTANTE_CONTEO: { lines: 'SALIDA', extra: 'countReference' },
  CAMBIO_PROVEEDOR: { lines: 'BOTH', extra: 'supplier' },
  CONSUMO_INTERNO: { lines: 'SALIDA', extra: 'consumptionAccount' }
};

export const ADJUSTMENT_REASONS = Object.keys(REASON_RULES) as AdjustmentReason[];

/** A line's count (UC-INV-032 E2): 1 to 100. */
export const MAX_LINES = 100;
/** The count's reference (UC-INV-032 E2): 1 to 60 characters. */
export const COUNT_REFERENCE_LENGTH = 60;
/** The notes and a rejection's reason (UC-INV-032 E2, UC-INV-034 E2): 1 to 500 characters. */
export const NOTES_LENGTH = 500;
export const REASON_LENGTH = 500;
/** A line's value, in cents, at most (UC-INV-032 E2). */
export const MAX_VALUE = 99_999_999_999_999;

/**
 * The permission a reason's extra needs to be chosen on the form: the supplier is picked from UC-SUP-001 (`supplier.read`), the
 * consumption account from UC-COA-010 (`account.lookup` or `account.read`, BR-AUTH-017). A reason whose extra the user cannot pick is
 * not offered (a cashier holds no `supplier.read`, a purchasing assistant neither account code); the API decides the rest.
 */
const EXTRA_PERMISSION: Readonly<Record<NonNullable<ReasonRule['extra']>, readonly string[] | null>> = {
  supplier: ['supplier.read'],
  countReference: null,
  consumptionAccount: ['account.lookup', 'account.read']
};

export function reasonsFor(can: (permission: string) => boolean): AdjustmentReason[] {
  return ADJUSTMENT_REASONS.filter((reason) => {
    const extra = REASON_RULES[reason].extra;
    const needed = extra ? EXTRA_PERMISSION[extra] : null;
    return needed === null || needed.some(can);
  });
}

/** A line's direction: the reason's own, or the one chosen on the line for an exchange (null until chosen). */
export function lineDirection(reason: AdjustmentReason | null, chosen: AdjustmentDirection | null): AdjustmentDirection | null {
  if (!reason) return null;
  const lines = REASON_RULES[reason].lines;
  return lines === 'BOTH' ? chosen : lines;
}

/** An entry may carry a value (optional, the approver sets a missing one); an exit never does: it leaves at the average (BR-INV-031). */
export function takesValue(direction: AdjustmentDirection | null): boolean {
  return direction === 'ENTRADA';
}

/** [quantity] (thousandths) at [averageCost] (cents per unit), in cents, round half up, in integers; null without a cost. */
export function valueAt(averageCost: number | null | undefined, quantity: number | null): number | null {
  if (averageCost === null || averageCost === undefined || quantity === null || quantity <= 0) return null;
  const value = Number((BigInt(averageCost) * BigInt(quantity) * 2n + 1000n) / 2000n);
  return value > 0 ? value : null;
}

/** One typed line of the form, as the page reads it. */
export interface DraftLine {
  readonly productId: string | null;
  readonly direction: AdjustmentDirection | null;
  readonly quantity: number | null;
  readonly value: number | null;
}

/** The form's header, as the page reads it. */
export interface DraftHeader {
  readonly branchId: string | null;
  readonly reason: AdjustmentReason | null;
  readonly supplierId: string | null;
  readonly countReference: string;
  readonly consumptionAccountId: string | null;
  readonly costCenterId: string | null;
  readonly notes: string;
}

/**
 * The body of UC-INV-032 from the form: only the extra the reason takes, the direction only for an exchange, a value only on an
 * entry, the notes and the cost centre only when given (the API refuses an extra the reason does not take, `NOT_ALLOWED_VALUE`).
 */
export function requestBody(header: DraftHeader, lines: readonly DraftLine[]): StockAdjustmentRequest {
  const reason = header.reason!;
  const extra = REASON_RULES[reason].extra;
  const notes = header.notes.trim();
  return {
    branchId: header.branchId!,
    reason,
    ...(header.costCenterId ? { costCenterId: header.costCenterId } : {}),
    ...(extra === 'supplier' ? { supplierId: header.supplierId } : {}),
    ...(extra === 'countReference' ? { countReference: header.countReference.trim() } : {}),
    ...(extra === 'consumptionAccount' ? { consumptionAccountId: header.consumptionAccountId } : {}),
    ...(notes ? { notes } : {}),
    lines: lines.map((line): StockAdjustmentLineRequest => {
      const direction = lineDirection(reason, line.direction);
      return {
        productId: line.productId!,
        ...(REASON_RULES[reason].lines === 'BOTH' ? { direction } : {}),
        quantity: line.quantity!,
        ...(takesValue(direction) && line.value !== null ? { value: line.value } : {})
      };
    })
  };
}

/** An exchange needs an entry and an exit (UC-INV-032 E2, `NOT_ALLOWED_VALUE` on `lines`); other reasons have no such need. */
export function exchangeIncomplete(reason: AdjustmentReason | null, directions: readonly (AdjustmentDirection | null)[]): boolean {
  if (reason !== 'CAMBIO_PROVEEDOR') return false;
  return !directions.includes('ENTRADA') || !directions.includes('SALIDA');
}

/** The four tiles of "Ajustes de inventario" (UC-INV-030): filters of one table. */
export type AdjustmentTile = 'entradas' | 'salidas' | 'autorizaciones' | 'historial';
export const ADJUSTMENT_TILES: readonly AdjustmentTile[] = ['entradas', 'salidas', 'autorizaciones', 'historial'];

/** The URL's filters a tile reads (`?direccion=ENTRADA`, `?estado=PENDIENTE`), as the control centre links them. */
export interface TileParams {
  readonly estado: AdjustmentStatus | null;
  readonly direccion: AdjustmentDirection | null;
}

/** The tile the URL's filters name: a direction first, then the pending state; anything else is the history. */
export function tileOf(params: TileParams): AdjustmentTile {
  if (params.direccion === 'ENTRADA') return 'entradas';
  if (params.direccion === 'SALIDA') return 'salidas';
  if (params.estado === 'PENDIENTE') return 'autorizaciones';
  return 'historial';
}

/** The URL's filters a tile sets when it is pressed: one direction, or the pending state, or neither (the history). */
export function tileParams(tile: AdjustmentTile): TileParams {
  switch (tile) {
    case 'entradas':
      return { estado: null, direccion: 'ENTRADA' };
    case 'salidas':
      return { estado: null, direccion: 'SALIDA' };
    case 'autorizaciones':
      return { estado: 'PENDIENTE', direccion: null };
    default:
      return { estado: null, direccion: null };
  }
}

/** The list's query of a tile alone (its count, UC-INV-030's `total`). */
export function tileQuery(tile: AdjustmentTile): { status?: AdjustmentStatus[]; direction?: AdjustmentDirection } {
  const params = tileParams(tile);
  return {
    ...(params.estado ? { status: [params.estado] } : {}),
    ...(params.direccion ? { direction: params.direccion } : {})
  };
}

/** A filter of the URL that must be one of [values], or null. */
export function oneOf<T extends string>(values: readonly T[], text: string | undefined): T | null {
  return (values as readonly string[]).includes(text ?? '') ? (text as T) : null;
}

/** BR-APR-002 (UC-INV-033 E3, UC-INV-034 E4): the requester never decides its own adjustment; the actions show disabled with the reason. */
export function adjustmentBarred(
  adjustment: Pick<StockAdjustmentSummary, 'status' | 'requestedBy'>,
  me: string | null
): 'REQUESTER' | null {
  if (adjustment.status !== 'PENDIENTE' || me === null) return null;
  return adjustment.requestedBy.id === me ? 'REQUESTER' : null;
}

/** UC-INV-031 A1: a pending exit above the branch's stock now; the approval will be refused until stock enters (UC-INV-033 E4). */
export function exitShort(
  status: AdjustmentStatus,
  line: Pick<StockAdjustmentLineResponse, 'direction' | 'quantity' | 'available'>
): boolean {
  return (
    status === 'PENDIENTE' &&
    line.direction === 'SALIDA' &&
    line.available !== null &&
    line.available !== undefined &&
    line.available < line.quantity
  );
}

/** The entry lines the approver must value (UC-INV-033 A1): those with none. */
export function linesToValue(adjustment: Pick<StockAdjustmentResponse, 'lines'>): StockAdjustmentLineResponse[] {
  return adjustment.lines.filter((line) => line.direction === 'ENTRADA' && (line.value === null || line.value === undefined));
}

/** The approval's pre-fill of an entry with no value (UC-INV-033 A1): the product's average at the branch times the quantity. */
export function approvalPrefill(line: Pick<StockAdjustmentLineResponse, 'averageCost' | 'quantity'>): number | null {
  return valueAt(line.averageCost, line.quantity);
}

/** The approval's body (UC-INV-033): the values of the entry lines that had none, and nothing else (A1: any other is refused). */
export function approveBody(
  adjustment: Pick<StockAdjustmentResponse, 'lines'>,
  values: ReadonlyMap<number, number | null>
): { lines: StockAdjustmentValueRequest[] } | undefined {
  const lines = linesToValue(adjustment)
    .map((line) => ({ lineNo: line.lineNo, value: values.get(line.lineNo) ?? null }))
    .filter((line): line is StockAdjustmentValueRequest => line.value !== null);
  return lines.length > 0 ? { lines } : undefined;
}

/** The texts the round's stepper needs, given by the page (translated). */
export interface RoundTexts {
  readonly requested: string;
  readonly approval: string;
  readonly by: (name: string | null | undefined, at: string | null | undefined) => string;
  readonly waiting: string;
}

/**
 * The adjustment's round as `bba-stepper` shows it (ADR-0017 amendment 8: one step after the submission): "Solicitud", done by the
 * requester, then "Aprobación": done by the approver, rejected with the reason, or waiting. People and times come from the round's
 * steps, and from the adjustment's own fields when a step is missing.
 */
export function adjustmentTimeline(
  adjustment: Pick<StockAdjustmentResponse, 'round' | 'requestedBy' | 'createdAt' | 'decidedBy' | 'decidedAt' | 'rejectionReason'>,
  texts: RoundTexts
): StepperStep[] {
  const steps = adjustment.round.steps;
  const submit = steps.find((step) => step.kind === 'SUBMIT');
  const decision = steps.find((step) => step.kind === 'APPROVE' || step.kind === 'REJECT');
  const requested: StepperStep = {
    label: texts.requested,
    state: 'done',
    detail: texts.by(submit?.by.name ?? adjustment.requestedBy.name, submit?.at ?? adjustment.createdAt)
  };
  const decided = texts.by(decision?.by.name ?? adjustment.decidedBy?.name, decision?.at ?? adjustment.decidedAt);
  let approval: StepperStep;
  if (adjustment.round.status === 'APPROVED') approval = { label: texts.approval, state: 'done', detail: decided };
  else if (adjustment.round.status === 'REJECTED')
    approval = { label: texts.approval, state: 'rejected', detail: decided, note: decision?.reason ?? adjustment.rejectionReason ?? null };
  else approval = { label: texts.approval, state: 'current', detail: texts.waiting };
  return [requested, approval];
}
