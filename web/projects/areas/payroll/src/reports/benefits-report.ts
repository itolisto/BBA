import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { type ApiError, FileDownload, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from '../benefits/benefits-api';
import type { BenefitBalanceReport } from '../benefits/benefits-models';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: BenefitBalanceReport };

const FILE_STATUSES = ['ACTIVO', 'BAJA'] as const;

/**
 * "Saldos de prestaciones" (UC-PRL-065, BR-PRL-048; T-PRL P4): at a date (today by default) the balance of each employee's aguinaldo,
 * Bono 14, vacation (money and days) and severance, with the totals of the whole filter, from the benefit accounts. "Descargar CSV"
 * is the same `GET` as a file.
 */
@Component({
  selector: 'bba-benefits-report',
  imports: [
    ButtonComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    SelectComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-filters-bar>
      <bba-date-input data-testid="benefits-report-date" name="date" [label]="'payroll.reports.asOf' | translate" [control]="dateControl" />
      <bba-select
        data-testid="benefits-report-status"
        [label]="'payroll.reports.columns.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'payroll.reports.anyStatus' | translate"
      />
      <bba-button
        variant="outlined"
        icon="download"
        data-testid="download-csv"
        [label]="'payroll.reports.download' | translate"
        [loading]="downloading()"
        (clicked)="download()"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.reports.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @let report = $any(load()).report;
        @if (report.items.length === 0) {
          <bba-empty-state
            icon="description"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.benefits.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="benefits-report" [label]="'payroll.reports.kind.BENEFITS' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.reports.columns.status' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitAguinaldo' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitBono14' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitVacation' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.vacationDays' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitSeverance' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (item of report.items; track item.employee.id) {
                <tr data-testid="benefit-balance-row" [attr.data-code]="item.employee.code">
                  <td class="mono">{{ item.employee.code }}</td>
                  <td class="hide-sm">{{ 'payroll.status.' + item.status | translate }}</td>
                  <td class="num">{{ money(item.aguinaldo) }}</td>
                  <td class="num">{{ money(item.bono14) }}</td>
                  <td class="num">{{ money(item.vacation) }}</td>
                  <td class="num">{{ qty(item.vacationDays) }}</td>
                  <td class="num">{{ money(item.severance) }}</td>
                </tr>
              }
              <tr class="total" data-testid="benefits-total">
                <th scope="row" colspan="2">{{ 'payroll.reports.total' | translate }}</th>
                <td class="num">{{ money(report.totals.aguinaldo) }}</td>
                <td class="num">{{ money(report.totals.bono14) }}</td>
                <td class="num">{{ money(report.totals.vacation) }}</td>
                <td class="num">{{ qty(report.totals.vacationDays) }}</td>
                <td class="num" data-testid="benefits-severance-total">{{ money(report.totals.severance) }}</td>
              </tr>
            </tbody>
          </bba-table>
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
export class BenefitsReportComponent implements OnInit {
  private readonly api = inject(BenefitApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly dateControl = new FormControl(todayInGuatemala(), { nonNullable: true });
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = FILE_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`payroll.status.${value}`) as string
  }));

  ngOnInit(): void {
    for (const control of [this.dateControl, this.statusControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch());
    }
    void this.fetch();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected qty(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  private filter(): { date: string; status?: string[] } {
    const status = this.statusControl.value;
    return { date: this.dateControl.value, ...(status ? { status: [status] } : {}) };
  }

  protected async fetch(): Promise<void> {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(this.dateControl.value)) return;
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', report: await firstValueFrom(this.api.balances({ ...this.filter(), size: 200 })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async download(): Promise<void> {
    const f = this.filter();
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/payroll/reports/benefits',
        { date: f.date, ...(f.status ? { status: f.status } : {}) },
        'text/csv',
        `saldos-prestaciones-${f.date}.csv`
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
