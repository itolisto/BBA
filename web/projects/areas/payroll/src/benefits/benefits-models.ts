/**
 * The shapes of T-PRL P4's endpoints (UC-PRL-060..073, UC-PRL-033's yearly page, the file's extra fields, the employer's IGSS number),
 * written by hand from the backend's response classes (`benefit/BenefitModels.kt`, `PayrollInsightReports.kt`, `PayrollReportModels.kt`)
 * because `backend/openapi.json` was not regenerated when this stage was built. Once it is, the generated models of `@bba/api` replace
 * them (`BenefitOpeningResponse` and the like) and `benefits-api.ts` becomes calls to `PrlApi`.
 */

export const BENEFITS = ['AGUINALDO', 'BONO14', 'VACACION', 'INDEMNIZACION'] as const;
export type Benefit = (typeof BENEFITS)[number];

/** The benefits a cash application takes: vacation has none (BR-PRL-050). */
export const CASH_BENEFITS = ['AGUINALDO', 'BONO14', 'INDEMNIZACION'] as const;
export type CashBenefit = (typeof CASH_BENEFITS)[number];

export const OPENING_STATUSES = ['PENDIENTE', 'APROBADO', 'RECHAZADO'] as const;
export type OpeningStatus = (typeof OPENING_STATUSES)[number];

export const APPLICATION_STATUSES = ['PENDIENTE', 'AUTORIZADA', 'PAGADA', 'RECHAZADA', 'ANULADA'] as const;
export type ApplicationStatus = (typeof APPLICATION_STATUSES)[number];

export type PayMethod = 'TRANSFERENCIA' | 'CHEQUE';

export interface FileRef {
  readonly id: string;
  readonly code: string;
}

export interface DimensionCode {
  readonly id: string;
  readonly code: string;
}

export interface BenefitOpening {
  readonly id: string;
  readonly employeeId: string;
  readonly employee: FileRef;
  readonly benefit: Benefit;
  readonly cycleStart: string;
  readonly amount: number;
  readonly days: number | null;
  readonly reference: string;
  readonly status: OpeningStatus;
  readonly recordedBy: string;
  readonly resolvedBy: string | null;
  readonly resolvedAt: string | null;
  readonly rejectReason: string | null;
  readonly version: number;
  readonly createdAt: string;
}

export interface BenefitPaymentInfo {
  readonly method: PayMethod;
  readonly reference: string;
  readonly date: string;
  readonly entryId: string;
}

export interface BenefitApplication {
  readonly id: string;
  readonly employee: FileRef;
  readonly benefit: CashBenefit;
  readonly cycleStart: string;
  readonly amount: number;
  readonly date: string;
  readonly reference: string;
  readonly status: ApplicationStatus;
  readonly proposedBy: string;
  readonly approvedBy: string | null;
  readonly approvedAt: string | null;
  readonly rejectedBy: string | null;
  readonly rejectedAt: string | null;
  readonly rejectReason: string | null;
  readonly paidBy: string | null;
  readonly paidAt: string | null;
  readonly bankAccountId: string | null;
  readonly payment: BenefitPaymentInfo | null;
  readonly voidedBy: string | null;
  readonly voidedAt: string | null;
  readonly voidReason: string | null;
  readonly nettedRunId: string | null;
  readonly version: number;
  readonly createdAt: string;
}

/** A vacation account's days, thousandths of a day. */
export interface BenefitDays {
  readonly opening: number;
  readonly earned: number;
  readonly taken: number;
  readonly balance: number;
}

/** One benefit's account for one cycle at a date, in cents (UC-PRL-060). */
export interface BenefitAccount {
  readonly benefit: Benefit;
  readonly cycleStart: string;
  /** Null for severance, whose one cycle never closes. */
  readonly cycleEnd: string | null;
  readonly opening: number;
  readonly accrued: number;
  readonly paid: number;
  readonly applied: number;
  readonly authorised: number;
  readonly balance: number;
  readonly available: number;
  readonly days: BenefitDays | null;
}

export interface BenefitsResponse {
  readonly employeeId: string;
  readonly date: string;
  readonly accounts: BenefitAccount[];
  readonly openings: BenefitOpening[];
  readonly applications: BenefitApplication[];
}

export interface PageInfo {
  readonly size: number;
  readonly hasNext: boolean;
  readonly nextCursor?: string | null;
}

export interface Page<T> {
  readonly items: T[];
  readonly page: PageInfo;
}

export interface OpeningRequest {
  readonly benefit: Benefit;
  readonly cycleStart: string;
  readonly amount: number;
  readonly days: number | null;
  readonly reference: string;
}

export interface ApplicationRequest {
  readonly benefit: CashBenefit;
  readonly amount: number;
  readonly date: string;
  readonly reference: string;
}

export interface PaymentRequest {
  readonly bankAccountId: string;
  readonly date: string;
  readonly method: PayMethod;
  readonly reference: string;
}

// ---- UC-PRL-064..066 --------------------------------------------------------------------------------------------------------------

export interface ProvisionFigures {
  readonly aguinaldo: number;
  readonly bono14: number;
  readonly vacation: number;
  readonly severance: number;
  readonly total: number;
}

export interface ProvisionRow extends ProvisionFigures {
  readonly employee: FileRef;
  readonly branch: DimensionCode | null;
  readonly costCentre: DimensionCode | null;
  readonly businessLine: DimensionCode | null;
}

export interface ProvisionGroup extends ProvisionFigures {
  readonly dimension: 'BRANCH' | 'COST_CENTRE' | 'BUSINESS_LINE';
  readonly id: string | null;
  readonly code: string | null;
}

export interface ProvisionReport {
  readonly month: string;
  readonly rows: ProvisionRow[];
  readonly groups: ProvisionGroup[] | null;
  readonly totals: ProvisionFigures;
}

export interface BenefitBalanceFigures {
  readonly aguinaldo: number;
  readonly bono14: number;
  readonly vacation: number;
  readonly vacationDays: number;
  readonly severance: number;
}

export interface BenefitBalanceItem extends BenefitBalanceFigures {
  readonly employee: FileRef;
  readonly status: string;
}

export interface BenefitBalanceReport {
  readonly date: string;
  readonly items: BenefitBalanceItem[];
  readonly totals: BenefitBalanceFigures;
  readonly page: PageInfo;
}

export interface PayrollEventItem {
  readonly id: string;
  readonly occurredAt: string;
  readonly severity: string;
  readonly action: string;
  readonly entityType: string;
  readonly entityId: string | null;
  readonly actor: { readonly type: string; readonly id: string | null; readonly name: string | null };
  readonly summary: Readonly<Record<string, unknown>>;
}

export interface PayrollEventPage {
  readonly items: PayrollEventItem[];
  readonly page: PageInfo;
}

// ---- UC-PRL-033: the yearly page --------------------------------------------------------------------------------------------------

export interface SalaryBookEmployer {
  readonly name: string | null;
  readonly nit: string | null;
  readonly igssNumber: string | null;
}

export interface SalaryBookIdentity {
  readonly code: string;
  readonly name: string | null;
  readonly position: string;
  readonly hireDate: string;
  readonly terminationDate: string | null;
  readonly igssNumber: string | null;
  readonly birthDate: string | null;
  readonly gender: string | null;
  readonly nationality: string | null;
  readonly department: string | null;
  readonly section: string | null;
  readonly branch: DimensionCode | null;
  readonly costCentre: DimensionCode | null;
  readonly businessLine: DimensionCode | null;
  readonly dpi: string | null;
}

/** One month of the yearly page, the sixteen columns of V270's, in cents; `month` 0 in the year's totals. */
export interface SalaryBookMonth {
  readonly month: number;
  readonly ordinary: number;
  readonly overtime: number;
  readonly otherSalaries: number;
  readonly vacation: number;
  readonly incentive: number;
  readonly aguinaldo: number;
  readonly bono14: number;
  readonly severance: number;
  readonly totalIncome: number;
  readonly igss: number;
  readonly isr: number;
  readonly otherDeductions: number;
  readonly totalDeductions: number;
  readonly net: number;
  readonly advance: number;
  readonly balance: number;
}

export interface SalaryBookEmployee {
  readonly fileId: string;
  readonly employeeCode: string;
  readonly name: string | null;
  readonly position: string;
  readonly identity: SalaryBookIdentity;
  readonly months: SalaryBookMonth[];
  readonly yearTotals: SalaryBookMonth;
  readonly folio: string | null;
}

export interface SalaryBookYear {
  readonly year: number;
  readonly employer: SalaryBookEmployer;
  readonly employees: SalaryBookEmployee[];
}

// ---- The file's and the settings' new fields -------------------------------------------------------------------------------------

/** The eight fields UC-PRL-003, UC-PRL-005 and UC-PRL-006 add to a labour file (each null while empty). */
export interface FileExtraFields {
  readonly address?: string | null;
  readonly phone?: string | null;
  readonly department?: string | null;
  readonly section?: string | null;
  readonly licenceNumber?: string | null;
  readonly birthDate?: string | null;
  readonly gender?: string | null;
  readonly nationality?: string | null;
}

/** UC-PRL-005: the link to the file's accounts and the counts of what waits for a decision. */
export interface FileBenefitsLink {
  readonly benefits?: { readonly href: string; readonly pendingOpenings: number; readonly pendingApplications: number };
}

/** UC-PRL-041: the employer's number at IGSS, which the settings' whole-body PUT must always carry. */
export interface SettingsExtra {
  readonly employerIgssNumber?: string | null;
}
