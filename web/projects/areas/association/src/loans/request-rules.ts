import type { AssociationLoanResponse, LoanDocumentResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** A loan request's statuses, in the order of its path (BR-ASO-015); `PAGADO` is slice S5's and never listed before it exists. */
export const LOAN_STATUSES = [
  'COTIZACION',
  'EN_APROBACION',
  'APROBADO',
  'EN_LIBERACION',
  'AUTORIZADO',
  'VIGENTE',
  'RECHAZADO',
  'DESCARTADO'
] as const;
export type LoanStatus = (typeof LOAN_STATUSES)[number];

/** The tones of the status tags (components.md, "Status tone table"): a status the table lacks shows `neutral`. */
export const LOAN_STATUS_TONE: Record<LoanStatus, StatusTone> = {
  COTIZACION: 'neutral',
  EN_APROBACION: 'warning',
  APROBADO: 'info',
  EN_LIBERACION: 'warning',
  AUTORIZADO: 'success',
  VIGENTE: 'success',
  RECHAZADO: 'danger',
  DESCARTADO: 'neutral'
};

export const toneOfStatus = (status: string): StatusTone => LOAN_STATUS_TONE[status as LoanStatus] ?? 'neutral';

/** The sorts the list accepts (UC-ASO-042); the default is the newest folio first. */
export const LOAN_SORTS = [
  'folio',
  '-folio',
  'status',
  '-status',
  'product',
  '-product',
  'amount',
  '-amount',
  'disbursedOn',
  '-disbursedOn',
  'memberName',
  '-memberName',
  'createdAt',
  '-createdAt'
] as const;
export const DEFAULT_LOAN_SORT = '-folio';

/** The three documents the browser prints (UC-ASO-048) and the segment each has in the route. */
export const DOCUMENT_KINDS = ['SOLICITUD', 'CONTRATO', 'PAGARE'] as const;
export type DocumentKind = (typeof DOCUMENT_KINDS)[number];

export const documentSlug = (kind: DocumentKind): string => kind.toLowerCase();

/** The kind a route segment names, or null for an unknown one. */
export function documentKindOf(slug: string | null | undefined): DocumentKind | null {
  const found = DOCUMENT_KINDS.find((kind) => kind.toLowerCase() === (slug ?? '').toLowerCase());
  return found ?? null;
}

/** Statuses that go ahead from the approval (it stores the plan; UC-ASO-048's `STORED_PLAN_STATUSES`, BR-ASO-018). */
const FROM_APPROVAL = ['APROBADO', 'EN_LIBERACION', 'AUTORIZADO', 'VIGENTE', 'PAGADO'];

/** What the screen needs to know of a loan to decide what it offers. */
export interface LoanFacts {
  /** Any status: the contract's enum lags the API's (`VIGENTE` is stage 3's). */
  readonly status: string;
  readonly promissory?: unknown;
  readonly signedPromissory?: unknown;
  /** The credit's route read live while the loan waits for its decision (UC-ASO-043). */
  readonly route?: string | null;
  /** The seats that signed the release, in order (UC-ASO-050). */
  readonly signatures?: readonly { readonly seat: string }[] | null;
}

/** Every action a loan's page may offer. */
export type LoanAction =
  | 'EDIT'
  | 'DISCARD'
  | 'RECEIVE'
  | 'ISSUE_PROMISSORY'
  | 'FILE_SIGNED'
  | 'APPROVE_CREDIT'
  | 'REJECT_CREDIT'
  | 'SIGN_RELEASE'
  | 'REJECT_RELEASE'
  | 'PLAN_XLSX'
  | 'PRINT_SOLICITUD'
  | 'PRINT_CONTRATO'
  | 'PRINT_PAGARE';

/** The codes of the credit's two deciders (UC-ASO-045) and of the release's three seats (UC-ASO-050). */
export const CREDIT_APPROVE = 'association_credit.approve';
export const CREDIT_APPROVE_UNLIMITED = 'association_credit.approve_unlimited';
export const RELEASE_SEATS = ['PRESIDENCIA', 'VICEPRESIDENCIA', 'TESORERIA'] as const;
export type ReleaseSeat = (typeof RELEASE_SEATS)[number];
export const SEAT_CODE: Record<ReleaseSeat, string> = {
  PRESIDENCIA: 'association_release.sign_presidency',
  VICEPRESIDENCIA: 'association_release.sign_vice_presidency',
  TESORERIA: 'association_release.sign_treasury'
};

/**
 * The permission each action needs, any one of the codes listed: the server is the control, the screen only hides what the person
 * cannot do. A credit's decision is offered to a holder of either credit code here and narrowed by the route in [loanActions]; a
 * release's to a holder of any seat code, narrowed to the seats not yet signed.
 */
export const ACTION_PERMISSION: Record<LoanAction, readonly string[]> = {
  EDIT: ['association_loan.create'],
  DISCARD: ['association_loan.create'],
  RECEIVE: ['association_loan.analyze'],
  ISSUE_PROMISSORY: ['association_loan.create'],
  FILE_SIGNED: ['association_loan.create'],
  APPROVE_CREDIT: [CREDIT_APPROVE, CREDIT_APPROVE_UNLIMITED],
  REJECT_CREDIT: [CREDIT_APPROVE, CREDIT_APPROVE_UNLIMITED],
  SIGN_RELEASE: Object.values(SEAT_CODE),
  REJECT_RELEASE: Object.values(SEAT_CODE),
  PLAN_XLSX: ['association_loan.read'],
  PRINT_SOLICITUD: ['association_loan.read'],
  PRINT_CONTRATO: ['association_loan.read'],
  PRINT_PAGARE: ['association_loan.read']
};

/** The seats a person holds that have not signed this release yet: the ones they may sign as (UC-ASO-050). */
export function freeSeats(signed: readonly { readonly seat: string }[] | null | undefined, can: (code: string) => boolean): ReleaseSeat[] {
  const done = new Set((signed ?? []).map((signature) => signature.seat));
  return RELEASE_SEATS.filter((seat) => can(SEAT_CODE[seat]) && !done.has(seat));
}

/**
 * The actions open to a person on a loan (BR-ASO-015, BR-ASO-016, BR-ASO-018..020): the status and the loan's own facts say which
 * exist, the permission which of them the person sees. A document is offered only from the status UC-ASO-048 allows it: the
 * request from `EN_APROBACION` on (not once rejected or discarded), the contract from the approval, the pagaré once issued. The
 * credit's decision is the route's (the Junta's `approve_unlimited` only above the limit); the release's signature needs a seat
 * not signed yet, and its rejection any seat code. Who the engine bars (the creator, the analyst, the first signer) is the
 * server's answer, shown when the action is tried.
 */
export function loanActions(loan: LoanFacts, can: (code: string) => boolean): ReadonlySet<LoanAction> {
  const status = loan.status;
  const exists = new Set<LoanAction>(['PLAN_XLSX']);
  if (status === 'COTIZACION') {
    exists.add('EDIT');
    exists.add('DISCARD');
    exists.add('RECEIVE');
  }
  if (status === 'EN_APROBACION') {
    exists.add('APPROVE_CREDIT');
    exists.add('REJECT_CREDIT');
  }
  if (status === 'EN_LIBERACION') {
    exists.add('SIGN_RELEASE');
    exists.add('REJECT_RELEASE');
  }
  if (status === 'APROBADO' && !loan.promissory) exists.add('ISSUE_PROMISSORY');
  if (status === 'APROBADO' && loan.promissory && !loan.signedPromissory) exists.add('FILE_SIGNED');
  if (status !== 'COTIZACION' && status !== 'RECHAZADO' && status !== 'DESCARTADO') exists.add('PRINT_SOLICITUD');
  // UC-ASO-048: the contract and the pagaré are of a loan that goes ahead; a loan rejected at the release prints none.
  const approved = FROM_APPROVAL.includes(status);
  if (approved) exists.add('PRINT_CONTRATO');
  if (approved && loan.promissory) exists.add('PRINT_PAGARE');
  const allowed = (action: LoanAction): boolean => {
    if (action === 'APPROVE_CREDIT' || action === 'REJECT_CREDIT')
      return loan.route === 'JUNTA' ? can(CREDIT_APPROVE_UNLIMITED) : can(CREDIT_APPROVE) || can(CREDIT_APPROVE_UNLIMITED);
    if (action === 'SIGN_RELEASE') return freeSeats(loan.signatures, can).length > 0;
    return ACTION_PERMISSION[action].some((code) => can(code));
  };
  return new Set([...exists].filter(allowed));
}

/** The route of the decision a loan takes, for the "who decides" line: `GERENCIA` or `JUNTA`, or none yet. */
export function routeOf(
  loan: Pick<AssociationLoanResponse, 'route' | 'approvalRoute'> & { readonly status: string }
): 'GERENCIA' | 'JUNTA' | null {
  if (loan.status === 'EN_APROBACION') return loan.route ?? null;
  return loan.approvalRoute ?? null;
}

/** A file the signed pagaré may be (BR-ASO-019): PDF, JPEG or PNG, at most 8 000 000 bytes (V338's 8 MB). */
export const PROMISSORY_TYPES = ['application/pdf', 'image/jpeg', 'image/png'] as const;
export const PROMISSORY_EXTENSIONS = ['.pdf', '.jpg', '.jpeg', '.png'] as const;
export const PROMISSORY_MAX_BYTES = 8_000_000;

export const promissoryTypeAllowed = (type: string): boolean => (PROMISSORY_TYPES as readonly string[]).includes(type);

/** The longest texts the API keeps (UC-ASO-040, UC-ASO-044, UC-ASO-047, UC-ASO-049). */
export const PURPOSE_MAX = 200;
export const REFERENCE_MAX = 40;
export const ANALYSIS_MAX = 1000;
export const PLACE_MAX = 100;

/** The terms a loan is hashed by (BR-ASO-018): every field of the canonical object, in the response's names. */
export type HashedTerms = Pick<
  AssociationLoanResponse,
  | 'amount'
  | 'band'
  | 'dayBase'
  | 'disbursedOn'
  | 'fee'
  | 'maturityOn'
  | 'memberId'
  | 'method'
  | 'customInstalments'
  | 'policy'
  | 'product'
  | 'rateBps'
  | 'termMonths'
>;

/**
 * The canonical text of the approved terms (UC-ASO-048): a compact JSON object with the keys in alphabetical order, integers as
 * digits, dates as ISO, an absent value as `null`, the overrides by number. The free texts and the numbers are not in it.
 */
export function canonicalTerms(terms: HashedTerms): string {
  const text = (value: string) => JSON.stringify(value);
  const integer = (value: number | null | undefined) => (value == null ? 'null' : String(value));
  const overrides = [...terms.customInstalments]
    .sort((a, b) => a.number - b.number)
    .map((item) => `{"number":${item.number},"payment":${item.payment}}`)
    .join(',');
  return (
    `{"amount":${terms.amount},"band":${text(terms.band)},"dayBase":${integer(terms.dayBase)},"disbursedOn":${text(terms.disbursedOn)},` +
    `"fee":${integer(terms.fee)},"maturityOn":${terms.maturityOn ? text(terms.maturityOn) : 'null'},"memberId":${text(terms.memberId)},` +
    `"method":${text(terms.method)},"overrides":[${overrides}],"policy":${text(terms.policy)},"product":${text(terms.product)},` +
    `"rateBps":${terms.rateBps},"termMonths":${integer(terms.termMonths)}}`
  );
}

/** Lowercase hexadecimal SHA-256 of [text]'s UTF-8 bytes. */
export async function sha256Hex(text: string): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
  return Array.from(digest, (byte) => byte.toString(16).padStart(2, '0')).join('');
}

export const termsHashOf = (terms: HashedTerms): Promise<string> => sha256Hex(canonicalTerms(terms));

/**
 * Whether a document may be printed (BR-ASO-018): its `termsHash` is the one the loan's own terms give. A printed document never
 * differs from the approved terms; when it would, the view refuses and says so.
 */
export async function documentMatchesLoan(document: Pick<LoanDocumentResponse, 'termsHash'>, loan: HashedTerms): Promise<boolean> {
  return document.termsHash === (await termsHashOf(loan));
}

/** The whole days between two ISO dates (`from` to `to`), by calendar dates and integers: the days a single payment accrues. */
export function daysBetween(from: string, to: string): number {
  const parse = (iso: string) => {
    const [year, month, day] = iso.split('-').map(Number);
    return Date.UTC(year, month - 1, day);
  };
  return Math.round((parse(to) - parse(from)) / 86_400_000);
}

/** The text of one value of a history row's detail: codes, numbers, dates and amounts only (UC-ASO-043), shown as they are. */
export function detailText(detail: unknown): string {
  if (detail === null || typeof detail !== 'object') return '';
  return Object.entries(detail as Record<string, unknown>)
    .filter(([, value]) => value !== null && value !== undefined && typeof value !== 'object')
    .map(([key, value]) => `${key}: ${String(value)}`)
    .join(' · ');
}

/** What the "Cambiar condiciones" form holds, as the loan's own fields (UC-ASO-041). */
export interface QuoteValues {
  readonly amount: number;
  readonly disbursedOn: string;
  readonly termMonths: number | null;
  readonly method: string;
  readonly fee: number | null;
  readonly policy: string;
  readonly vehicleNote: string;
  readonly maturity: string;
  readonly dayBase: number | null;
  readonly purpose: string;
}

/** The values a loan holds, for the form to start from. */
export function quoteValuesOf(loan: AssociationLoanResponse): QuoteValues {
  return {
    amount: loan.amount,
    disbursedOn: loan.disbursedOn,
    termMonths: loan.termMonths ?? null,
    method: loan.method,
    fee: loan.fee ?? null,
    policy: loan.policy,
    vehicleNote: loan.vehicleNote ?? '',
    maturity: loan.maturityOn ?? '',
    dayBase: loan.dayBase ?? null,
    purpose: loan.purpose
  };
}

/**
 * The merge patch of UC-ASO-041: only the fields that changed (an absent one keeps its value). The product never changes here (a
 * changed product is a new quote). A variable plan's fee is sent with that method only and cleared when the method leaves it; the
 * vehicle note is cleared when the policy leaves the vehicle's. An empty result means nothing changed.
 */
export function quotePatch(before: QuoteValues, after: QuoteValues, single: boolean): Record<string, unknown> {
  const patch: Record<string, unknown> = {};
  if (after.amount !== before.amount) patch['amount'] = after.amount;
  if (after.disbursedOn !== before.disbursedOn) patch['disbursedOn'] = after.disbursedOn;
  if (after.purpose.trim() !== before.purpose) patch['purpose'] = after.purpose.trim();
  if (after.policy !== before.policy) patch['policy'] = after.policy;
  const note = after.policy === 'VEHICULO' ? after.vehicleNote.trim() : '';
  if (note !== before.vehicleNote.trim()) patch['vehicleNote'] = note === '' ? null : note;
  if (single) {
    if (after.maturity !== before.maturity) patch['maturity'] = after.maturity === '' ? null : after.maturity;
    if (after.dayBase !== before.dayBase) patch['dayBase'] = after.dayBase;
    return patch;
  }
  if (after.termMonths !== before.termMonths) patch['termMonths'] = after.termMonths;
  if (after.method !== before.method) patch['method'] = after.method;
  const fee = after.method === 'PLAN_VARIABLE' ? after.fee : null;
  if (fee !== before.fee) patch['fee'] = fee;
  return patch;
}

/** The four stages of V338's header bar, in order (ASOC338 L42382-42387): the request and its analysis, the approval, the documents and signatures, the disbursement. */
export const PROGRESS_STAGES = ['REQUEST', 'APPROVAL', 'DOCUMENTS', 'DISBURSEMENT'] as const;
export type ProgressStage = (typeof PROGRESS_STAGES)[number];
export type ProgressState = 'done' | 'current' | 'pending' | 'rejected';

const ORDER: Record<string, number> = {
  COTIZACION: 0,
  EN_APROBACION: 1,
  APROBADO: 2,
  EN_LIBERACION: 2,
  AUTORIZADO: 3,
  VIGENTE: 4,
  PAGADO: 4
};

/**
 * Where the loan stands on the four stages: the stages before its status are done, the stage it is in is current, the others wait.
 * A rejected loan ends at the stage that refused it: the analysis (unfavourable), the credit (no approver) or the release (it had
 * been approved); a discarded quote has no progress.
 */
export function progressOf(
  loan: Pick<AssociationLoanResponse, 'analysisResult' | 'approvedBy'> & { readonly status: string }
): readonly { readonly stage: ProgressStage; readonly state: ProgressState }[] {
  let reached: number;
  let rejectedAt = -1;
  if (loan.status === 'DESCARTADO') reached = -1;
  else if (loan.status === 'RECHAZADO') {
    rejectedAt = loan.analysisResult === 'DESFAVORABLE' ? 0 : loan.approvedBy ? 2 : 1;
    reached = rejectedAt;
  } else reached = ORDER[loan.status] ?? 0;
  return PROGRESS_STAGES.map((stage, index) => ({
    stage,
    state: index === rejectedAt ? 'rejected' : index < reached ? 'done' : index === reached && rejectedAt < 0 ? 'current' : 'pending'
  }));
}
