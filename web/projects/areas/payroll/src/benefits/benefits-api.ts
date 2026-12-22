import { Injectable, inject } from '@angular/core';
import { PrlApi } from '@bba/api/prl';
import type { Observable } from 'rxjs';
import type {
  ApplicationRequest,
  ApplicationStatus,
  BenefitApplication,
  BenefitBalanceReport,
  BenefitOpening,
  BenefitsResponse,
  OpeningRequest,
  OpeningStatus,
  PayrollEventPage,
  PaymentRequest,
  ProvisionReport,
  SalaryBookYear
} from './benefits-models';

const quoted = (version: number): string => `"${version}"`;

/** The page shape of a list of this area (`items` and `page`). */
export interface Listed<T> {
  readonly items: T[];
  readonly page: { readonly size: number; readonly hasNext: boolean; readonly nextCursor?: string | null };
}

/**
 * The calls of T-PRL P4's screens (UC-PRL-060..073, UC-PRL-064..066 and the salary book's yearly page) over the generated `PrlApi`,
 * with the arguments the screens hold (the version they show as `If-Match`, the `Idempotency-Key` of one intention). It adds no
 * request of its own.
 */
@Injectable({ providedIn: 'root' })
export class BenefitApi {
  private readonly api = inject(PrlApi);

  /** UC-PRL-060: the file's accounts, openings and applications at a date (today when absent). */
  accounts(fileId: string, date?: string): Observable<BenefitsResponse> {
    return this.api.getEmployeeBenefits({ path: { id: fileId }, query: { date } });
  }

  /** UC-PRL-061. */
  recordOpening(fileId: string, key: string, body: OpeningRequest): Observable<BenefitOpening> {
    // write-lock-ignore: a wrapper; OpeningDialog.save() holds `saving`
    return this.api.recordBenefitOpening({ path: { id: fileId }, header: { 'Idempotency-Key': key } }, body);
  }

  /** UC-PRL-062. */
  approveOpening(id: string, version: number): Observable<BenefitOpening> {
    // write-lock-ignore: a wrapper; only called as a confirmation's action (BenefitActions)
    return this.api.approveBenefitOpening({ path: { id }, header: { 'If-Match': quoted(version) } });
  }

  /** UC-PRL-063. */
  rejectOpening(id: string, version: number, reason: string): Observable<BenefitOpening> {
    // write-lock-ignore: a wrapper; only called as a confirmation's action (BenefitActions)
    return this.api.rejectBenefitOpening({ path: { id }, header: { 'If-Match': quoted(version) } }, { reason });
  }

  /** UC-PRL-073: newest first. */
  listOpenings(filter: { status?: readonly OpeningStatus[]; employeeId?: string; size?: number }): Observable<Listed<BenefitOpening>> {
    return this.api.listBenefitOpenings({
      query: { status: filter.status ? [...filter.status] : undefined, employeeId: filter.employeeId, size: filter.size }
    });
  }

  /** UC-PRL-067. */
  requestApplication(fileId: string, key: string, body: ApplicationRequest): Observable<BenefitApplication> {
    // write-lock-ignore: a wrapper; ApplicationDialog.save() holds `saving`
    return this.api.requestBenefitApplication({ path: { id: fileId }, header: { 'Idempotency-Key': key } }, body);
  }

  /** UC-PRL-068. */
  listApplications(filter: {
    status?: readonly ApplicationStatus[];
    employeeId?: string;
    sort?: string;
    size?: number;
  }): Observable<Listed<BenefitApplication>> {
    return this.api.listBenefitApplications({
      query: { status: filter.status ? [...filter.status] : undefined, employeeId: filter.employeeId, sort: filter.sort, size: filter.size }
    });
  }

  /** UC-PRL-069. */
  approveApplication(id: string, version: number): Observable<BenefitApplication> {
    // write-lock-ignore: a wrapper; only called as a confirmation's action (BenefitActions)
    return this.api.approveBenefitApplication({ path: { id }, header: { 'If-Match': quoted(version) } });
  }

  /** UC-PRL-070. */
  rejectApplication(id: string, version: number, reason: string): Observable<BenefitApplication> {
    // write-lock-ignore: a wrapper; only called as a confirmation's action (BenefitActions)
    return this.api.rejectBenefitApplication({ path: { id }, header: { 'If-Match': quoted(version) } }, { reason });
  }

  /** UC-PRL-071: treasury pays an authorised application. */
  payApplication(id: string, key: string, body: PaymentRequest): Observable<BenefitApplication> {
    // write-lock-ignore: a wrapper; PayApplicationDialog.save() holds `saving`
    return this.api.payBenefitApplication({ path: { id }, header: { 'Idempotency-Key': key } }, body);
  }

  /** UC-PRL-072. */
  voidApplication(id: string, version: number, reason: string): Observable<BenefitApplication> {
    // write-lock-ignore: a wrapper; only called as a confirmation's action (BenefitActions)
    return this.api.voidBenefitApplication({ path: { id }, header: { 'If-Match': quoted(version) } }, { reason });
  }

  /** UC-PRL-064. */
  provisions(filter: { month: string; groupBy?: string }): Observable<ProvisionReport> {
    return this.api.getPayrollProvisions({ query: { month: filter.month, groupBy: filter.groupBy as never } });
  }

  /** UC-PRL-065. */
  balances(filter: { date?: string; status?: readonly string[]; size?: number }): Observable<BenefitBalanceReport> {
    return this.api.getPayrollBenefitBalances({
      query: { date: filter.date, status: filter.status ? ([...filter.status] as never) : undefined, size: filter.size }
    });
  }

  /** UC-PRL-066: cursor-paged, newest first. */
  events(filter: {
    dateFrom?: string;
    dateTo?: string;
    entityType?: readonly string[];
    cursor?: string | null;
    size?: number;
  }): Observable<PayrollEventPage> {
    return this.api.getPayrollEvents({
      query: {
        dateFrom: filter.dateFrom,
        dateTo: filter.dateTo,
        entityType: filter.entityType ? [...filter.entityType] : undefined,
        cursor: filter.cursor ?? undefined,
        size: filter.size
      }
    });
  }

  /** UC-PRL-033: the book's yearly page; `employeeId` narrows it to one file (and adds the DPI to its identity). */
  salaryBook(year: number, employeeId?: string): Observable<SalaryBookYear> {
    return this.api.getPayrollSalaryBook({ query: { year, employeeId } });
  }
}
