import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, FileDownload, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  KeyValueComponent,
  type KeyValueItem,
  PrintHeaderComponent,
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
import { BenefitApi } from '../benefits-api';
import type { SalaryBookEmployee, SalaryBookYear } from '../benefits-models';
import { SALARY_COLUMNS, bookFileName, bookQuery, bookYears } from './salary-book-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; book: SalaryBookYear };

/**
 * "Libro de salarios" (UC-PRL-033; entry `salary-book`, T-PRL P4): the book of a year as the Labour Inspectorate's yearly page, per
 * employee: the employer's heading (name, NIT, IGSS number), the employee's identity, the twelve months of sixteen columns and the
 * year's totals, with the folio the page holds. One employee or all; the year and the employee are in the URL (`?anio=&empleado=`).
 * Prints in landscape (`.print-landscape`) and downloads as CSV (the same `GET` with `Accept: text/csv`). The per-run view of the
 * same book stays in "Reportes de nómina".
 */
@Component({
  selector: 'bba-salary-book-page',
  imports: [
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    KeyValueComponent,
    PrintHeaderComponent,
    SelectComponent,
    SpinnerComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      class="print-landscape"
      [title]="'payroll.salaryBook.title' | translate"
      [subtitle]="'payroll.salaryBook.subtitle' | translate"
      [cut]="cut()"
      [printable]="load().state === 'ready'"
    >
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="download-csv"
        [label]="'payroll.reports.download' | translate"
        [loading]="downloading()"
        (clicked)="download()"
      />
    </bba-print-header>

    <bba-filters-bar class="no-print">
      <bba-select data-testid="book-year" [label]="'payroll.reports.year' | translate" [control]="yearControl" [options]="yearOptions" />
      <bba-select
        data-testid="book-employee"
        [label]="'payroll.reports.employee' | translate"
        [control]="employeeControl"
        [options]="employeeOptions()"
        [emptyLabel]="'payroll.salaryBook.allEmployees' | translate"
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
        @let book = $any(load()).book;
        <bba-key-value data-testid="book-employer" [items]="employer()" />
        @if (book.employees.length === 0) {
          <bba-empty-state
            icon="menu_book"
            [title]="'payroll.reports.emptyTitle' | translate"
            [body]="'payroll.reports.emptyBody' | translate"
          />
        } @else {
          @for (person of book.employees; track person.fileId) {
            <section class="page" data-testid="book-page" [attr.data-code]="person.employeeCode">
              <h2 class="heading">
                <span class="mono">{{ person.employeeCode }}</span>
                @if (person.name) {
                  <span> · {{ person.name }}</span>
                }
                @if (person.folio) {
                  <span class="text-secondary" data-testid="book-folio">
                    · {{ 'payroll.salaryBook.folio' | translate: { folio: person.folio } }}</span
                  >
                }
              </h2>
              <bba-key-value [items]="identity(person)" />
              <bba-table data-testid="book-months" [label]="'payroll.salaryBook.title' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.reports.columns.month' | translate }}</th>
                    @for (column of columns; track column) {
                      <th scope="col" class="num">{{ 'payroll.salaryBook.columns.' + column | translate }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (month of person.months; track month.month) {
                    <tr data-testid="book-month" [attr.data-month]="month.month">
                      <th scope="row">{{ monthName(month.month) }}</th>
                      @for (column of columns; track column) {
                        <td class="num">{{ money(month[column]) }}</td>
                      }
                    </tr>
                  }
                  <tr class="total" data-testid="book-total">
                    <th scope="row">{{ 'payroll.reports.total' | translate }}</th>
                    @for (column of columns; track column) {
                      <td class="num" [attr.data-column]="column">{{ money(person.yearTotals[column]) }}</td>
                    }
                  </tr>
                </tbody>
              </bba-table>
            </section>
          }
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .page {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      break-inside: avoid-page;
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class SalaryBookPage implements OnInit {
  private readonly api = inject(BenefitApi);
  private readonly prl = inject(PrlApi);
  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);

  protected readonly columns = SALARY_COLUMNS;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly downloading = signal(false);
  protected readonly employeeOptions = signal<SelectOption[]>([]);
  private readonly today = todayInGuatemala();
  protected readonly yearControl = new FormControl<string | null>(this.today.slice(0, 4));
  protected readonly employeeControl = new FormControl<string | null>(null);
  protected readonly yearOptions: SelectOption[] = bookYears(this.today).map((year) => ({ value: year, label: year }));

  protected readonly cut = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? (this.translate.instant('payroll.salaryBook.cut', { year: load.book.year }) as string) : '';
  });
  protected readonly employer = computed<KeyValueItem[]>(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    const e = load.book.employer;
    const text = (value: string | null | undefined) => value ?? '—';
    return [
      { label: this.t('employer.name'), value: text(e.name) },
      { label: this.t('employer.nit'), value: text(e.nit), mono: !!e.nit },
      { label: this.t('employer.igssNumber'), value: text(e.igssNumber), mono: !!e.igssNumber }
    ];
  });

  ngOnInit(): void {
    const query = this.route.snapshot.queryParamMap;
    const year = query.get('anio');
    if (year && /^\d{4}$/.test(year)) this.yearControl.setValue(year, { emitEvent: false });
    const employee = query.get('empleado');
    if (employee) this.employeeControl.setValue(employee, { emitEvent: false });
    for (const control of [this.yearControl, this.employeeControl]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => {
        void this.router.navigate([], {
          queryParams: { anio: this.yearControl.value, empleado: this.employeeControl.value },
          queryParamsHandling: 'merge',
          replaceUrl: true
        });
        void this.fetch();
      });
    }
    void this.loadEmployees();
    void this.fetch();
  }

  private t(key: string): string {
    return this.translate.instant(`payroll.salaryBook.${key}`) as string;
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected monthName(month: number): string {
    return this.translate.instant(`payroll.salaryBook.months.${month}`) as string;
  }

  /** The identity block of one employee's page (the DPI shows only when a single file was asked for, by the API). */
  protected identity(person: SalaryBookEmployee): KeyValueItem[] {
    const i = person.identity;
    const text = (value: string | null | undefined) => value ?? '—';
    const dim = (value: { code: string } | null | undefined) => value?.code ?? '—';
    const items: KeyValueItem[] = [
      { label: this.t('identity.position'), value: text(i.position) },
      { label: this.t('identity.hireDate'), value: formatDate(i.hireDate) },
      { label: this.t('identity.terminationDate'), value: i.terminationDate ? formatDate(i.terminationDate) : '—' },
      { label: this.t('identity.igssNumber'), value: text(i.igssNumber), mono: !!i.igssNumber },
      { label: this.t('identity.birthDate'), value: i.birthDate ? formatDate(i.birthDate) : '—' },
      { label: this.t('identity.gender'), value: text(i.gender) },
      { label: this.t('identity.nationality'), value: text(i.nationality) },
      { label: this.t('identity.department'), value: text(i.department) },
      { label: this.t('identity.section'), value: text(i.section) },
      { label: this.t('identity.branch'), value: dim(i.branch) },
      { label: this.t('identity.costCentre'), value: dim(i.costCentre) },
      { label: this.t('identity.businessLine'), value: dim(i.businessLine) }
    ];
    if (i.dpi) items.push({ label: this.t('identity.dpi'), value: i.dpi, mono: true });
    return items;
  }

  private async loadEmployees(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.prl.listLabourFiles({ query: { sort: 'employeeCode', size: 200 } }));
      this.employeeOptions.set(answer.items.map((file) => ({ value: file.id, label: `${file.employeeCode} · ${file.employee.name}` })));
    } catch {
      this.employeeOptions.set([]);
    }
  }

  protected async fetch(): Promise<void> {
    const year = this.yearControl.value;
    if (!year) return;
    this.load.set({ state: 'loading' });
    try {
      this.load.set({
        state: 'ready',
        book: await firstValueFrom(this.api.salaryBook(Number(year), this.employeeControl.value ?? undefined))
      });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async download(): Promise<void> {
    const year = this.yearControl.value;
    if (!year) return;
    const picked = this.employeeOptions().find((option) => option.value === this.employeeControl.value);
    const code = picked ? String(picked.label).split(' · ')[0] : null;
    this.downloading.set(true);
    try {
      await this.files.get(
        '/api/v1/payroll/reports/salary-book',
        bookQuery(year, this.employeeControl.value),
        'text/csv',
        bookFileName(year, code)
      );
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }
}
