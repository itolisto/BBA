import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import type { IgssReportResponse, IsrCertificateResponse, IsrReportResponse, SalaryBookResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, FileDownload, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { monthChoices, monthLabel, previousMonth } from '../contributions/contributions-rules';
import { AdvancesReportComponent } from './advances-report';
import { BenefitsReportComponent } from './benefits-report';
import { EventsReportComponent } from './events-report';
import { LoansReportComponent } from './loans-report';
import { PaymentControlReportComponent } from './payment-control-report';
import { ProvisionsReportComponent } from './provisions-report';
import { type ReportKind, isInsight, kindsFor, yearChoices } from './reports-rules';

type Data =
  | { kind: 'SALARY_BOOK'; book: SalaryBookResponse }
  | { kind: 'IGSS'; igss: IgssReportResponse }
  | { kind: 'ISR'; isr: IsrReportResponse }
  | { kind: 'CERTIFICATE'; certificate: IsrCertificateResponse };
type Load = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; data: Data };

/**
 * "Reportes de nómina" (UC-PRL-033, UC-PRL-034, UC-PRL-035, UC-PRL-044; slice 20g): the salary book of a year, the month's IGSS payroll,
 * the ISR withheld in a month and an employee's yearly ISR certificate, from the approved runs. The first three download as CSV.
 */
@Component({
  selector: 'bba-payroll-reports-page',
  imports: [
    PageHeaderComponent,
    ReasonComponent,
    ButtonComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    AdvancesReportComponent,
    BenefitsReportComponent,
    EventsReportComponent,
    LoansReportComponent,
    PaymentControlReportComponent,
    ProvisionsReportComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.reports.title' | translate" [subtitle]="'payroll.reports.subtitle' | translate">
      <div actions>
        @if (kindControl.value !== 'CERTIFICATE' && !insight()) {
          <bba-button
            variant="outlined"
            icon="download"
            data-testid="download-csv"
            [label]="'payroll.reports.download' | translate"
            [loading]="downloading()"
            [disabled]="kindControl.value === null"
            (clicked)="download()"
          />
          @if (kindControl.value === null) {
            <bba-reason data-testid="download-reason" text="payroll.reports.downloadReason" />
          }
        }
      </div>
    </bba-page-header>

    <bba-filters-bar>
      <bba-select
        data-testid="report-kind"
        [label]="'payroll.reports.report' | translate"
        [control]="kindControl"
        [options]="kindOptions"
      />
      @if (!insight() && (kindControl.value === 'SALARY_BOOK' || kindControl.value === 'CERTIFICATE')) {
        <bba-select
          data-testid="report-year"
          [label]="'payroll.reports.year' | translate"
          [control]="yearControl"
          [options]="yearOptions"
        />
      }
      @if (kindControl.value === 'IGSS' || kindControl.value === 'ISR') {
        <bba-select
          data-testid="report-month"
          [label]="'payroll.reports.month' | translate"
          [control]="monthControl"
          [options]="monthOptions"
        />
      }
      @if (kindControl.value === 'CERTIFICATE') {
        <bba-select
          data-testid="report-employee"
          [label]="'payroll.reports.employee' | translate"
          [control]="employeeControl"
          [options]="employeeOptions()"
        />
      }
    </bba-filters-bar>

    @if (insight()) {
      @switch (kindControl.value) {
        @case ('PROVISIONS') {
          <bba-provisions-report />
        }
        @case ('BENEFITS') {
          <bba-benefits-report />
        }
        @case ('EVENTS') {
          <bba-events-report />
        }
        @case ('LOANS') {
          <bba-loans-report />
        }
        @case ('ADVANCES') {
          <bba-advances-report />
        }
        @case ('PAYMENT_CONTROL') {
          <bba-payment-control-report />
        }
      }
    } @else {
      @switch (load().state) {
        @case ('idle') {
          <bba-empty-state
            icon="description"
            [title]="'payroll.reports.pickTitle' | translate"
            [body]="'payroll.reports.pickBody' | translate"
          />
        }
        @case ('loading') {
          <bba-spinner [label]="'payroll.reports.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @let d = $any(load()).data;
          @switch (d.kind) {
            @case ('SALARY_BOOK') {
              @if (d.book.employees.length === 0) {
                <bba-empty-state
                  icon="description"
                  [title]="'payroll.reports.emptyTitle' | translate"
                  [body]="'payroll.reports.emptyBody' | translate"
                />
              } @else {
                <bba-table data-testid="salary-book" [stickyFirstColumn]="true" [label]="'payroll.reports.kind.SALARY_BOOK' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
                      <th scope="col">{{ 'payroll.reports.columns.run' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.gross' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.igss' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.isr' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.net' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (person of d.book.employees; track person.fileId) {
                      @for (row of person.rows; track row.runId) {
                        <tr data-testid="salary-row" [attr.data-code]="person.employeeCode">
                          <td>
                            <span class="mono">{{ person.employeeCode }}</span> {{ person.name }}
                          </td>
                          <td class="cell-nowrap">{{ row.runNumber }} · {{ date(row.periodStart) }} - {{ date(row.periodEnd) }}</td>
                          <td class="num">{{ money(row.figures.gross) }}</td>
                          <td class="num">{{ money(row.figures.igss) }}</td>
                          <td class="num">{{ money(row.figures.isr) }}</td>
                          <td class="num">{{ money(row.figures.net) }}</td>
                        </tr>
                      }
                    }
                    <tr class="total" data-testid="salary-total">
                      <th scope="row" colspan="2">{{ 'payroll.reports.total' | translate }}</th>
                      <td class="num">{{ money(d.book.totals.gross) }}</td>
                      <td class="num">{{ money(d.book.totals.igss) }}</td>
                      <td class="num">{{ money(d.book.totals.isr) }}</td>
                      <td class="num">{{ money(d.book.totals.net) }}</td>
                    </tr>
                  </tbody>
                </bba-table>
              }
            }
            @case ('IGSS') {
              @if (d.igss.rows.length === 0) {
                <bba-empty-state
                  icon="description"
                  [title]="'payroll.reports.emptyTitle' | translate"
                  [body]="'payroll.reports.emptyBody' | translate"
                />
              } @else {
                <bba-table data-testid="igss-report" [stickyFirstColumn]="true" [label]="'payroll.reports.kind.IGSS' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
                      <th scope="col" class="hide-sm">{{ 'payroll.reports.columns.igssNumber' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.base' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.worker' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.employer' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.intecap' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.irtra' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of d.igss.rows; track row.fileId) {
                      <tr data-testid="igss-row" [attr.data-code]="row.employeeCode">
                        <td>
                          <span class="mono">{{ row.employeeCode }}</span> {{ row.name }}
                        </td>
                        <td class="hide-sm">{{ row.igssNumber }}</td>
                        <td class="num">{{ money(row.base) }}</td>
                        <td class="num">{{ money(row.worker) }}</td>
                        <td class="num">{{ money(row.employer) }}</td>
                        <td class="num">{{ money(row.intecap) }}</td>
                        <td class="num">{{ money(row.irtra) }}</td>
                      </tr>
                    }
                    @if (d.igss.totals; as totals) {
                      <tr class="total" data-testid="igss-total">
                        <th scope="row" colspan="2">{{ 'payroll.reports.total' | translate }}</th>
                        <td class="num">{{ money(totals.base) }}</td>
                        <td class="num">{{ money(totals.worker) }}</td>
                        <td class="num">{{ money(totals.employer) }}</td>
                        <td class="num">{{ money(totals.intecap) }}</td>
                        <td class="num">{{ money(totals.irtra) }}</td>
                      </tr>
                    }
                  </tbody>
                </bba-table>
              }
            }
            @case ('ISR') {
              @if (d.isr.rows.length === 0) {
                <bba-empty-state
                  icon="description"
                  [title]="'payroll.reports.emptyTitle' | translate"
                  [body]="'payroll.reports.emptyBody' | translate"
                />
              } @else {
                <bba-table data-testid="isr-report" [stickyFirstColumn]="true" [label]="'payroll.reports.kind.ISR' | translate">
                  <thead>
                    <tr>
                      <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
                      <th scope="col" class="hide-sm">{{ 'payroll.reports.columns.nit' | translate }}</th>
                      <th scope="col" class="num">{{ 'payroll.reports.columns.isr' | translate }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (row of d.isr.rows; track row.fileId) {
                      <tr data-testid="isr-row" [attr.data-code]="row.employeeCode">
                        <td>
                          <span class="mono">{{ row.employeeCode }}</span> {{ row.name }}
                        </td>
                        <td class="hide-sm">{{ row.nit }}</td>
                        <td class="num">{{ money(row.isr) }}</td>
                      </tr>
                    }
                    <tr class="total" data-testid="isr-total">
                      <th scope="row" colspan="2">{{ 'payroll.reports.total' | translate }}</th>
                      <td class="num">{{ money(d.isr.total) }}</td>
                    </tr>
                  </tbody>
                </bba-table>
              }
            }
            @case ('CERTIFICATE') {
              <bba-table data-testid="certificate" [label]="'payroll.reports.kind.CERTIFICATE' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.reports.columns.month' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.columns.earnings' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.columns.bonus' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.columns.aguinaldo' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.columns.igss' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.reports.columns.isr' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of d.certificate.months; track row.month) {
                    <tr data-testid="certificate-row">
                      <td class="cell-nowrap">{{ monthText(row.month) }}</td>
                      <td class="num">{{ money(row.earnings) }}</td>
                      <td class="num">{{ money(row.bonus) }}</td>
                      <td class="num">{{ money(row.aguinaldoBono14) }}</td>
                      <td class="num">{{ money(row.igss) }}</td>
                      <td class="num">{{ money(row.isr) }}</td>
                    </tr>
                  }
                  <tr class="total" data-testid="certificate-total">
                    <th scope="row">{{ 'payroll.reports.total' | translate }}</th>
                    <td class="num">{{ money(d.certificate.totals.earnings) }}</td>
                    <td class="num">{{ money(d.certificate.totals.bonus) }}</td>
                    <td class="num">{{ money(d.certificate.totals.aguinaldoBono14) }}</td>
                    <td class="num">{{ money(d.certificate.totals.igss) }}</td>
                    <td class="num">{{ money(d.certificate.totals.isr) }}</td>
                  </tr>
                </tbody>
              </bba-table>
            }
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: var(--font-weight-semibold);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollReportsPage implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'idle' });
  protected readonly downloading = signal(false);
  protected readonly employeeOptions = signal<SelectOption[]>([]);

  private readonly today = todayInGuatemala();
  protected readonly kindControl = new FormControl<ReportKind | null>(null);
  protected readonly yearControl = new FormControl<string | null>(this.today.slice(0, 4));
  protected readonly monthControl = new FormControl<string | null>(previousMonth(this.today));
  protected readonly employeeControl = new FormControl<string | null>(null);

  /** The reports the person may open: payment control needs `payroll.payment_control`, the others `payroll.read` (UC-PRL-094). */
  private readonly kinds = kindsFor((code) => this.session.can(code));
  protected readonly kindOptions: SelectOption[] = this.kinds.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.reports.kind.${kind}`)
  }));
  protected readonly yearOptions: SelectOption[] = yearChoices(this.today).map((year) => ({ value: year, label: year }));
  protected readonly monthOptions: SelectOption[] = monthChoices(this.today).map((month) => ({ value: month, label: monthLabel(month) }));

  /** The four reports of T-PRL P3 and P4 have components of their own: the page shows them and keeps its own filters out. */
  protected insight(): boolean {
    return isInsight(this.kindControl.value);
  }

  ngOnInit(): void {
    // `?informe=` opens a report (a link to the provisions, the balances or the event log).
    const wanted = this.route.snapshot.queryParamMap.get('informe');
    if (wanted && (this.kinds as readonly string[]).includes(wanted)) this.kindControl.setValue(wanted as ReportKind, { emitEvent: false });
    this.kindControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((kind) => {
      void this.router.navigate([], { queryParams: { informe: kind }, replaceUrl: true });
    });
    for (const control of [this.kindControl, this.yearControl, this.monthControl, this.employeeControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => void this.fetch());
    }
    void this.loadEmployees();
    if (this.kindControl.value && !isInsight(this.kindControl.value)) void this.fetch();
  }

  protected reload(): void {
    void this.fetch();
  }

  private async loadEmployees(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listLabourFiles({ query: { sort: 'employeeCode', size: 200 } }));
      this.employeeOptions.set(answer.items.map((file) => ({ value: file.id, label: `${file.employeeCode} · ${file.employee.name}` })));
    } catch {
      this.employeeOptions.set([]);
    }
  }

  private async fetch(): Promise<void> {
    const kind = this.kindControl.value;
    const year = Number(this.yearControl.value);
    const month = this.monthControl.value;
    if (!kind || isInsight(kind)) {
      this.load.set({ state: 'idle' });
      return;
    }
    if (kind === 'CERTIFICATE' && !this.employeeControl.value) {
      this.load.set({ state: 'idle' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      let data: Data;
      switch (kind) {
        case 'SALARY_BOOK':
          data = { kind, book: await firstValueFrom(this.api.getPayrollSalaryBook({ query: { year } })) };
          break;
        case 'IGSS':
          data = { kind, igss: await firstValueFrom(this.api.getPayrollIgss({ query: { month: month as string } })) };
          break;
        case 'ISR':
          data = { kind, isr: await firstValueFrom(this.api.getPayrollIsr({ query: { month: month as string } })) };
          break;
        case 'CERTIFICATE':
          data = {
            kind,
            certificate: await firstValueFrom(
              this.api.getPayrollIsrCertificate({ query: { employeeId: this.employeeControl.value as string, year } })
            )
          };
          break;
        default:
          // The reports of T-PRL P4 load themselves.
          this.load.set({ state: 'idle' });
          return;
      }
      this.load.set({ state: 'ready', data });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The CSV of the report on screen: the same `GET` with `Accept: text/csv`. */
  protected async download(): Promise<void> {
    const kind = this.kindControl.value;
    if (!kind || isInsight(kind)) return;
    const year = this.yearControl.value as string;
    const month = this.monthControl.value as string;
    const target: { path: string; query: Record<string, string>; name: string } =
      kind === 'SALARY_BOOK'
        ? { path: 'salary-book', query: { year }, name: `libro-de-salarios-${year}.csv` }
        : kind === 'IGSS'
          ? { path: 'igss', query: { month }, name: `planilla-igss-${month}.csv` }
          : { path: 'isr', query: { month }, name: `isr-asalariados-${month}.csv` };
    this.downloading.set(true);
    try {
      await this.files.get(`/api/v1/payroll/reports/${target.path}`, target.query, 'text/csv', target.name);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected monthText(month: string): string {
    return monthLabel(month);
  }
}
