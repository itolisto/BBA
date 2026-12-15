import { HttpClient, HttpHeaders, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { versionedBy } from '@bba/api';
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
  Page,
  PaymentRequest,
  PayrollEventPage,
  ProvisionReport,
  SalaryBookYear
} from './benefits-models';

const BASE = '/api/v1/payroll';

type Scalar = string | number | boolean;

function query(values: Record<string, Scalar | readonly Scalar[] | null | undefined>): HttpParams {
  let params = new HttpParams();
  for (const [name, value] of Object.entries(values)) {
    if (value === undefined || value === null) continue;
    for (const item of Array.isArray(value) ? (value as readonly Scalar[]) : [value as Scalar]) params = params.append(name, String(item));
  }
  return params;
}

function guard(version: number): HttpHeaders {
  return new HttpHeaders({ 'If-Match': `"${version}"` });
}

function once(key: string): HttpHeaders {
  return new HttpHeaders({ 'Idempotency-Key': key });
}

/**
 * The client of T-PRL P4's endpoints (UC-PRL-060..073, UC-PRL-064..066 and the salary book's yearly page). **Hand-written** because
 * `backend/openapi.json` was not regenerated when the stage was built (`web/CLAUDE.md`, "API client": a generated client is the rule):
 * once it is, each method is one call of `PrlApi` (`getEmployeeBenefits`, `recordBenefitOpening`, `approveBenefitOpening`,
 * `rejectBenefitOpening`, `listBenefitOpenings`, `requestBenefitApplication`, `listBenefitApplications`, `approveBenefitApplication`,
 * `rejectBenefitApplication`, `payBenefitApplication`, `voidBenefitApplication`, `getPayrollProvisions`, `getPayrollBenefitBalances`,
 * `getPayrollEvents`; the salary book's `getPayrollSalaryBook` gains `employeeId`) and this file goes. Every write sends the version
 * the screen holds as `If-Match`, as the other payroll screens do, and a payment or a request its `Idempotency-Key`.
 */
@Injectable({ providedIn: 'root' })
export class BenefitApi {
  private readonly http = inject(HttpClient);

  /** UC-PRL-060: the file's accounts, openings and applications at a date (today when absent). */
  accounts(fileId: string, date?: string): Observable<BenefitsResponse> {
    return this.http.get<BenefitsResponse>(`${BASE}/employees/${encodeURIComponent(fileId)}/benefits`, { params: query({ date }) });
  }

  /** UC-PRL-061. */
  recordOpening(fileId: string, key: string, body: OpeningRequest): Observable<BenefitOpening> {
    return this.http.post<BenefitOpening>(`${BASE}/employees/${encodeURIComponent(fileId)}/benefit-openings`, body, { headers: once(key) });
  }

  /** UC-PRL-062. */
  approveOpening(id: string, version: number): Observable<BenefitOpening> {
    return this.http.post<BenefitOpening>(`${BASE}/benefit-openings/${encodeURIComponent(id)}/approve`, null, {
      headers: guard(version),
      context: versionedBy(id)
    });
  }

  /** UC-PRL-063. */
  rejectOpening(id: string, version: number, reason: string): Observable<BenefitOpening> {
    return this.http.post<BenefitOpening>(
      `${BASE}/benefit-openings/${encodeURIComponent(id)}/reject`,
      { reason },
      { headers: guard(version), context: versionedBy(id) }
    );
  }

  /** UC-PRL-073: the openings, the pending ones oldest first by default. */
  listOpenings(filter: { status?: readonly OpeningStatus[]; employeeId?: string; size?: number }): Observable<Page<BenefitOpening>> {
    return this.http.get<Page<BenefitOpening>>(`${BASE}/benefit-openings`, { params: query({ ...filter }) });
  }

  /** UC-PRL-067. */
  requestApplication(fileId: string, key: string, body: ApplicationRequest): Observable<BenefitApplication> {
    return this.http.post<BenefitApplication>(`${BASE}/employees/${encodeURIComponent(fileId)}/benefit-applications`, body, {
      headers: once(key)
    });
  }

  /** UC-PRL-068: the applications; Treasury's queue is `status=AUTORIZADA`. */
  listApplications(filter: {
    status?: readonly ApplicationStatus[];
    employeeId?: string;
    sort?: string;
    page?: number;
    size?: number;
  }): Observable<Page<BenefitApplication>> {
    return this.http.get<Page<BenefitApplication>>(`${BASE}/benefit-applications`, { params: query({ ...filter }) });
  }

  /** UC-PRL-069. */
  approveApplication(id: string, version: number): Observable<BenefitApplication> {
    return this.http.post<BenefitApplication>(`${BASE}/benefit-applications/${encodeURIComponent(id)}/approve`, null, {
      headers: guard(version),
      context: versionedBy(id)
    });
  }

  /** UC-PRL-070. */
  rejectApplication(id: string, version: number, reason: string): Observable<BenefitApplication> {
    return this.http.post<BenefitApplication>(
      `${BASE}/benefit-applications/${encodeURIComponent(id)}/reject`,
      { reason },
      { headers: guard(version), context: versionedBy(id) }
    );
  }

  /** UC-PRL-071. */
  payApplication(id: string, key: string, body: PaymentRequest): Observable<BenefitApplication> {
    return this.http.post<BenefitApplication>(`${BASE}/benefit-applications/${encodeURIComponent(id)}/payment`, body, {
      headers: once(key)
    });
  }

  /** UC-PRL-072. */
  voidApplication(id: string, version: number, reason: string): Observable<BenefitApplication> {
    return this.http.post<BenefitApplication>(
      `${BASE}/benefit-applications/${encodeURIComponent(id)}/void`,
      { reason },
      { headers: guard(version), context: versionedBy(id) }
    );
  }

  /** UC-PRL-064. */
  provisions(filter: { month: string; groupBy?: string; sort?: string }): Observable<ProvisionReport> {
    return this.http.get<ProvisionReport>(`${BASE}/reports/provisions`, { params: query({ ...filter }) });
  }

  /** UC-PRL-065. */
  balances(filter: {
    date?: string;
    status?: readonly string[];
    sort?: string;
    page?: number;
    size?: number;
  }): Observable<BenefitBalanceReport> {
    return this.http.get<BenefitBalanceReport>(`${BASE}/reports/benefits`, { params: query({ ...filter }) });
  }

  /** UC-PRL-066: cursor-paged, newest first. */
  events(filter: {
    dateFrom?: string;
    dateTo?: string;
    entityType?: readonly string[];
    action?: readonly string[];
    cursor?: string | null;
    size?: number;
  }): Observable<PayrollEventPage> {
    return this.http.get<PayrollEventPage>(`${BASE}/reports/events`, { params: query({ ...filter }) });
  }

  /** UC-PRL-033, T-PRL P4: the book's yearly page; `employeeId` narrows it to one file (and adds the DPI to its identity). */
  salaryBook(year: number, employeeId?: string): Observable<SalaryBookYear> {
    return this.http.get<SalaryBookYear>(`${BASE}/reports/salary-book`, { params: query({ year, employeeId }) });
  }
}
