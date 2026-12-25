/**
 * How a field of an audit or history payload is shown (components.md, "Events"; UX-6). The payloads are the backend's (each use case's
 * "Audit actions" and the association log's `detail`): an amount is integer cents, a day an ISO date, a rate basis points, so the
 * kind of a field cannot be guessed from its value. A field the table does not list falls back to its name's shape (`*Id` is hidden,
 * `*At` is an instant) and otherwise to `text`, shown as stored.
 */
export type EventValueKind =
  /** Integer cents: `Q 1,234.56`. */
  | 'money'
  /** Integer thousandths: `1,234.567`. */
  | 'quantity'
  /** An ISO day: `DD/MM/YYYY`. */
  | 'date'
  /** An ISO instant: `DD/MM/YYYY HH:mm`. */
  | 'instant'
  /** An ISO month `YYYY-MM`: `MM/YYYY`. */
  | 'month'
  /** Basis points: `8.50 %`. */
  | 'percent'
  /** `true` / `false`: Sí / No. */
  | 'boolean'
  /** A code with a Spanish label (`widgets.event.enum.<group>.<VALUE>`); an unlabelled value shows as stored. */
  | 'enum'
  /** A person's id: the name the caller can give, else the row is left out. */
  | 'person'
  /** A business identifier the user knows (a folio, a NIT, a DTE's authorization): shown as stored, even when it looks like a UUID. */
  | 'code'
  /** Never shown: an internal id, a hash. */
  | 'hidden'
  /** Anything else: shown as stored (a name, a reference, a whole number). */
  | 'text';

export interface EventFieldDef {
  readonly kind: EventValueKind;
  /** The enum group of an `enum` field, when it is not the field's own name. */
  readonly group?: string;
}

const kinds = (kind: EventValueKind, names: string): Record<string, EventFieldDef> =>
  Object.fromEntries(names.split(' ').map((name) => [name, { kind }]));

/** The fields the catalogue knows, by the name the payload gives them. */
export const EVENT_FIELDS: Readonly<Record<string, EventFieldDef>> = {
  ...kinds(
    'money',
    'accumulated bookValue cost unitPrice averageCost amount total base vat net bankAmount cardAmount cashAmount creditedAmount difference creditLimit discount minimumReserve ' +
      'balanceBefore advanceApplied advanceIsr interest interestDue planned requested fee limit balance arrears capital vatWithheld fileVat'
  ),
  ...kinds('percent', 'generalRateBp rateBps rateBp previousBps marginBp'),
  ...kinds('month', 'month'),
  ...kinds(
    'date',
    'dateFrom dateTo orderDate requiredDate saleDate voucherDate invoiceDate periodStart periodEnd workDate refundDate noteDate ' +
      'effectiveFrom effectiveTo validFrom validTo effectiveDate authorizedUntil asOf certificateDate advanceDate expectedDate dueDate confirmationDate effectiveOn disbursedOn issuedOn signedOn paidOn lastOn maturityOn fundsReleasedOn date today'
  ),
  ...kinds(
    'boolean',
    'active budgetable bankVerified conflictOfInterestReviewed dueDiligenceDone fiscalVerified independentOfAdvance isrPaidDirectly ' +
      'belowCost clean legalDocsReviewed requireBusinessLine requireCostCenter requireProject restartsApproval vatDiffers vatWithholdingAgent flagged'
  ),
  ...kinds(
    'enum',
    'status fromStatus kind method mode source state direction condition taxType isrRegime vatRegime route band policy reasonKind ' +
      'segment costSource refundForm paymentMethod bankAccountType frequency role type felStatus satStatus severity product result seat decision channel'
  ),
  ...kinds(
    'person',
    'custodianUserId owner analystId approvedBy requestedBy setBy postedBy by createdBy actorId decidedBy reviewedBy confirmedBy'
  ),
  ...kinds(
    'code',
    'uuid folio number nit member loanNumber contractNumber promissoryNumber orderNumber dteNumber ducaNumber employeeCode code'
  ),
  ...kinds('hidden', 'id version tenantId sha256 fileSha256 hash fingerprint identityHash')
};

/** Shaped like a UUID: an internal id, never shown to a person. */
export const UUID_SHAPE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** What a field is, by the table and then by the shape of its name. */
export function fieldDef(field: string): EventFieldDef {
  const known = EVENT_FIELDS[field];
  if (known) return known;
  if (/(^|[a-z])Ids?$/.test(field) || field === 'id') return { kind: 'hidden' };
  if (/[a-z]At$/.test(field)) return { kind: 'instant' };
  return { kind: 'text' };
}
