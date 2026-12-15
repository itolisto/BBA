import type {
  BenefitAccountResponse,
  BenefitApplicationRequest,
  BenefitApplicationResponse,
  BenefitBalanceItem,
  BenefitBalanceReportResponse,
  BenefitBalanceTotals,
  BenefitDays,
  BenefitOpeningRequest,
  BenefitOpeningResponse,
  BenefitPaymentInfo,
  BenefitPaymentRequest,
  BenefitsResponse,
  FileRef,
  PayrollEventItem,
  PayrollEventPage,
  ProvisionGroup,
  ProvisionReportResponse,
  ProvisionRow,
  ProvisionTotals,
  SalaryBookEmployee,
  SalaryBookMonth,
  SalaryBookResponse
} from '@bba/api';

/**
 * The shapes of T-PRL P4's endpoints (UC-PRL-060..073, UC-PRL-033's yearly page): the generated models of `@bba/api` under the names
 * the screens use, and the value lists a screen needs at run time (the contract's enums are types only).
 */
export type {
  BenefitBalanceItem,
  BenefitDays,
  BenefitPaymentInfo,
  BenefitsResponse,
  FileRef,
  PayrollEventItem,
  PayrollEventPage,
  ProvisionGroup,
  ProvisionRow,
  SalaryBookEmployee,
  SalaryBookMonth
};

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

export type BenefitOpening = BenefitOpeningResponse;
export type BenefitApplication = BenefitApplicationResponse;
export type BenefitAccount = BenefitAccountResponse;
export type OpeningRequest = BenefitOpeningRequest;
export type ApplicationRequest = BenefitApplicationRequest;
export type PaymentRequest = BenefitPaymentRequest;
export type ProvisionFigures = ProvisionTotals;
export type ProvisionReport = ProvisionReportResponse;
export type BenefitBalanceFigures = BenefitBalanceTotals;
export type BenefitBalanceReport = BenefitBalanceReportResponse;
export type SalaryBookYear = SalaryBookResponse;
