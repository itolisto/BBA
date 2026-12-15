import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import type { PayrollBatchItem } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { RUN_KINDS, RUN_STATUS_TONE, type RunKind, type RunStatus } from '../runs/runs-rules';
import { BATCH_STATUSES, type BatchStatus, batchPage, batchSort, batchYears, isWaiting } from './batches-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PayrollBatchItem[]; hasNext: boolean };

/**
 * "Lotes de nómina" (UC-PRL-050; T-PRL P1): treasury's list of the payroll batches, the closed runs that wait for their payment and the
 * paid ones, with the net, how it splits between one transfer and the cheques, the bank, the transfer's reference, the payment's date
 * and its entry. The filters (`?estado=&tipo=&anio=`), the sort (`?orden=`, number or period start) and the page (`?pagina=`) are in the
 * URL. A waiting run opens its page, where "Pagar" is (UC-PRL-026).
 */
@Component({
  selector: 'bba-payroll-batches-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    FiltersBarComponent,
    SelectComponent,
    TableComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.batches.title' | translate" [subtitle]="'payroll.batches.subtitle' | translate" />

    <bba-filters-bar>
      <bba-select
        data-testid="filter-status"
        [label]="'payroll.runs.filters.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
      <bba-select
        data-testid="filter-kind"
        [label]="'payroll.runs.filters.kind' | translate"
        [control]="kindControl"
        [options]="kindOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
      <bba-select
        data-testid="filter-year"
        [label]="'payroll.batches.filters.year' | translate"
        [control]="yearControl"
        [options]="yearOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
    </bba-filters-bar>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.batches.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @let items = $any(load()).items;
        @if (items.length === 0) {
          <bba-empty-state
            icon="payments"
            [variant]="filtered() ? 'filtered' : 'default'"
            [title]="(filtered() ? 'payroll.batches.emptyFilteredTitle' : 'payroll.batches.emptyTitle') | translate"
            [body]="(filtered() ? 'payroll.batches.emptyFilteredBody' : 'payroll.batches.emptyBody') | translate"
          />
        } @else {
          <bba-table
            data-testid="batches"
            [label]="'payroll.batches.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="go({ orden: $event })"
            (pageChange)="go({ pagina: $event === 1 ? null : String($event) }, false)"
          >
            <thead>
              <tr>
                <th bba-sort-header="number" [label]="'payroll.runs.columns.number' | translate"></th>
                <th bba-sort-header="periodStart" [label]="'payroll.runs.columns.period' | translate"></th>
                <th scope="col" class="hide-sm">{{ 'payroll.runs.columns.kind' | translate }}</th>
                <th scope="col">{{ 'payroll.runs.columns.status' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.batches.columns.net' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.batches.columns.transfer' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.batches.columns.cheques' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.bank' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.reference' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.paymentDate' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.entry' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (batch of items; track batch.runId) {
                <tr data-testid="batch-row" [attr.data-number]="batch.number" [attr.data-status]="batch.status">
                  <td class="cell-nowrap">
                    <a class="mono" data-testid="batch-link" [routerLink]="['/nomina/planillas', batch.runId]">{{ batch.number }}</a>
                  </td>
                  <td class="cell-nowrap">{{ date(batch.period.start) }} - {{ date(batch.period.end) }}</td>
                  <td class="hide-sm">{{ 'payroll.runs.kind.' + batch.kind | translate }}</td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(batch.status)" [label]="'payroll.runs.status.' + batch.status | translate" />
                    @if (waiting(batch.status, batch.kind) && session.can('payroll.pay')) {
                      <a class="pay" data-testid="batch-pay" [routerLink]="['/nomina/planillas', batch.runId]">{{
                        'payroll.batches.pay' | translate
                      }}</a>
                    }
                  </td>
                  <td class="num">{{ money(batch.netTotal) }}</td>
                  <td class="num hide-sm" data-testid="batch-transfer">
                    {{ money(batch.transferTotal) }}
                    <span class="text-secondary">({{ batch.transferCount }})</span>
                  </td>
                  <td class="num hide-sm" data-testid="batch-cheques">
                    {{ money(batch.chequeTotal) }}
                    <span class="text-secondary">({{ batch.chequeCount }})</span>
                  </td>
                  <td class="hide-sm">{{ batch.bankAccount?.name ?? '—' }}</td>
                  <td class="hide-sm mono">{{ batch.transferReference ?? '—' }}</td>
                  <td class="hide-sm cell-nowrap">{{ batch.paymentDate ? date(batch.paymentDate) : '—' }}</td>
                  <td class="hide-sm mono cell-nowrap" data-testid="batch-entry">{{ batch.entryNumber ?? '—' }}</td>
                </tr>
              }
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
    .pay {
      margin-inline-start: var(--space-2);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollBatchesPage implements OnInit {
  protected readonly session = inject(SessionStore);
  private readonly api = inject(PrlApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly sort = signal(batchSort(null));
  protected readonly page = signal(1);
  protected readonly filtered = signal(false);
  protected readonly String = String;

  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly kindControl = new FormControl<string | null>(null);
  protected readonly yearControl = new FormControl<string | null>(null);

  protected readonly statusOptions: SelectOption[] = BATCH_STATUSES.map((status) => ({
    value: status,
    label: this.translate.instant(`payroll.runs.status.${status}`)
  }));
  protected readonly kindOptions: SelectOption[] = RUN_KINDS.map((kind) => ({
    value: kind,
    label: this.translate.instant(`payroll.runs.kind.${kind}`)
  }));
  protected readonly yearOptions: SelectOption[] = batchYears(Number(todayInGuatemala().slice(0, 4))).map((year) => ({
    value: String(year),
    label: String(year)
  }));

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      this.statusControl.setValue(params.get('estado'), { emitEvent: false });
      this.kindControl.setValue(params.get('tipo'), { emitEvent: false });
      this.yearControl.setValue(params.get('anio'), { emitEvent: false });
      this.sort.set(batchSort(params.get('orden')));
      this.page.set(batchPage(params.get('pagina')));
      void this.fetch();
    });
    for (const [control, key] of [
      [this.statusControl, 'estado'],
      [this.kindControl, 'tipo'],
      [this.yearControl, 'anio']
    ] as const) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((value) => this.go({ [key]: value || null }));
    }
  }

  /** Changes the URL's state; a new filter or sort starts at the first page. */
  protected go(change: Record<string, string | null>, firstPage = true): void {
    void this.router.navigate([], {
      queryParams: { ...(firstPage ? { pagina: null } : {}), ...change },
      queryParamsHandling: 'merge'
    });
  }

  protected reload(): void {
    void this.fetch();
  }

  private async fetch(): Promise<void> {
    const params = this.route.snapshot.queryParamMap;
    const status = params.get('estado');
    const kind = params.get('tipo');
    const year = params.get('anio');
    this.filtered.set(Boolean(status || kind || year));
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listPayrollBatches({
          query: {
            ...(status && (BATCH_STATUSES as readonly string[]).includes(status) ? { status: [status as BatchStatus] } : {}),
            ...(kind ? { kind: [kind as RunKind] } : {}),
            ...(year && Number.isInteger(Number(year)) ? { year: Number(year) } : {}),
            sort: this.sort(),
            page: this.page(),
            size: 50
          }
        })
      );
      this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected tone(status: string) {
    return RUN_STATUS_TONE[status as RunStatus];
  }

  protected waiting(status: string, kind: string): boolean {
    return isWaiting(status, kind);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
