import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { type ApiError, FileDownload, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from '../benefits/benefits-api';
import type { ProvisionReport } from '../benefits/benefits-models';
import { monthChoices, monthLabel, previousMonth } from '../contributions/contributions-rules';
import { PROVISION_GROUPS } from './reports-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; report: ProvisionReport };

/**
 * "Provisiones" (UC-PRL-064, BR-PRL-029; T-PRL P4): a month's four provisions (aguinaldo, Bono 14, vacation and severance) of each
 * employee, from the month's closed and paid ordinary and complementary runs, with the employee's branch, cost centre and business
 * line, the totals, and, with "Agrupar por", the same four figures summed by a dimension. The month and the grouping are in the URL's
 * query (`?mes=&agrupar=`) of the page; "Descargar CSV" is the same `GET` as a file.
 */
@Component({
  selector: 'bba-provisions-report',
  imports: [
    ButtonComponent,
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
      <bba-select
        data-testid="provisions-month"
        [label]="'payroll.reports.month' | translate"
        [control]="monthControl"
        [options]="monthOptions"
      />
      <bba-select
        data-testid="provisions-group"
        [label]="'payroll.reports.provisions.groupBy' | translate"
        [control]="groupControl"
        [options]="groupOptions"
        [emptyLabel]="'payroll.reports.provisions.noGroup' | translate"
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
        @if (report.rows.length === 0) {
          <bba-empty-state
            icon="description"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.provisions.emptyBody' | translate"
          />
        } @else {
          <bba-table data-testid="provisions-report" [label]="'payroll.reports.kind.PROVISIONS' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.reports.columns.employee' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.fields.branch' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.fields.costCentre' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.fields.businessLine' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitAguinaldo' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitBono14' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitVacation' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitSeverance' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.reports.columns.benefitTotal' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of report.rows; track row.employee.id) {
                <tr data-testid="provision-row" [attr.data-code]="row.employee.code">
                  <td class="mono">{{ row.employee.code }}</td>
                  <td class="hide-sm">{{ row.branch?.code ?? '—' }}</td>
                  <td class="hide-sm">{{ row.costCentre?.code ?? '—' }}</td>
                  <td class="hide-sm">{{ row.businessLine?.code ?? '—' }}</td>
                  <td class="num">{{ money(row.aguinaldo) }}</td>
                  <td class="num">{{ money(row.bono14) }}</td>
                  <td class="num">{{ money(row.vacation) }}</td>
                  <td class="num">{{ money(row.severance) }}</td>
                  <td class="num">{{ money(row.total) }}</td>
                </tr>
              }
              <tr class="total" data-testid="provisions-total">
                <th scope="row" colspan="4">{{ 'payroll.reports.total' | translate }}</th>
                <td class="num">{{ money(report.totals.aguinaldo) }}</td>
                <td class="num">{{ money(report.totals.bono14) }}</td>
                <td class="num">{{ money(report.totals.vacation) }}</td>
                <td class="num">{{ money(report.totals.severance) }}</td>
                <td class="num" data-testid="provisions-grand-total">{{ money(report.totals.total) }}</td>
              </tr>
            </tbody>
          </bba-table>
          @if (report.groups) {
            <bba-table data-testid="provisions-groups" [label]="'payroll.reports.provisions.groups' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.reports.provisions.group.' + report.groups[0]?.dimension | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.reports.columns.benefitAguinaldo' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.reports.columns.benefitBono14' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.reports.columns.benefitVacation' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.reports.columns.benefitSeverance' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.reports.columns.benefitTotal' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (group of report.groups; track group.id ?? 'none') {
                  <tr data-testid="provision-group" [attr.data-code]="group.code ?? ''">
                    <td class="mono">{{ group.code ?? ('payroll.reports.provisions.noDimension' | translate) }}</td>
                    <td class="num">{{ money(group.aguinaldo) }}</td>
                    <td class="num">{{ money(group.bono14) }}</td>
                    <td class="num">{{ money(group.vacation) }}</td>
                    <td class="num">{{ money(group.severance) }}</td>
                    <td class="num">{{ money(group.total) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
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
export class ProvisionsReportComponent implements OnInit {
  private readonly api = inject(BenefitApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  private readonly today = todayInGuatemala();
  protected readonly monthControl = new FormControl<string | null>(previousMonth(this.today));
  protected readonly groupControl = new FormControl<string | null>(null);
  protected readonly monthOptions: SelectOption[] = monthChoices(this.today).map((month) => ({ value: month, label: monthLabel(month) }));
  protected readonly groupOptions: SelectOption[] = PROVISION_GROUPS.map((value) => ({
    value,
    label: this.translate.instant(`payroll.reports.provisions.group.${value}`) as string
  }));

  ngOnInit(): void {
    for (const control of [this.monthControl, this.groupControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.fetch());
    }
    void this.fetch();
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async fetch(): Promise<void> {
    const month = this.monthControl.value;
    if (!month) return;
    this.load.set({ state: 'loading' });
    try {
      const groupBy = this.groupControl.value ?? undefined;
      this.load.set({ state: 'ready', report: await firstValueFrom(this.api.provisions({ month, groupBy })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The same `GET` as a file (`Accept: text/csv`), audited `report.export`. */
  protected async download(): Promise<void> {
    const month = this.monthControl.value;
    if (!month) return;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/payroll/reports/provisions',
        { month, ...(this.groupControl.value ? { groupBy: this.groupControl.value } : {}) },
        'text/csv',
        `provisiones-nomina-${month}.csv`
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
