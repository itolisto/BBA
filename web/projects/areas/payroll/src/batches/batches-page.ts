import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import type { PayrollBatchItem } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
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
  ToastService,
  dialogSize,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from '../benefits/benefits-api';
import type { BenefitApplication } from '../benefits/benefits-models';
import { type RowAction, applicationActions } from '../benefits/benefits-rules';
import { PayApplicationDialog, type PayApplicationDialogData } from '../benefits/pay-application-dialog';
import { BenefitRowActions } from '../benefits/row-actions';
import { RUN_KINDS, type RunKind } from '../runs/runs-rules';
import {
  BATCH_STATUSES,
  type BatchStatus,
  batchNumber,
  batchPage,
  batchRoute,
  batchSort,
  batchTone,
  batchYears,
  isWaiting
} from './batches-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PayrollBatchItem[]; hasNext: boolean };

/**
 * "Lotes de nómina" (UC-PRL-050; RUN-1): treasury's list of the payment lots, the ones that wait (`POR_PAGAR`) and the paid ones, and
 * the runs built before the lots, with the net, how it splits between one transfer and the cheques, the bank, the transfer's reference,
 * the payment's date, its entries (NOM and PROV) and the employees of released cases the lot pays. The filters (`?estado=&tipo=&anio=`),
 * the sort (`?orden=`, number or period start) and the page (`?pagina=`) are in the URL. A lot's number opens the lot (UC-PRL-074); a
 * waiting one opens its run's page, where "Pagar" is (UC-PRL-026).
 */
@Component({
  selector: 'bba-payroll-batches-page',
  imports: [
    RouterLink,
    BenefitRowActions,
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

    @if (queueState() === 'ready' && queue().length === 0) {
      <p class="text-secondary queue-none" data-testid="queue-empty">{{ 'payroll.batches.applications.empty' | translate }}</p>
    } @else {
      <section class="queue" data-testid="application-queue">
        <h2 class="heading">
          {{ 'payroll.batches.applications.title' | translate }}
          <span class="text-secondary" data-testid="queue-count">({{ queue().length }})</span>
        </h2>
        @switch (queueState()) {
          @case ('loading') {
            <bba-spinner [label]="'payroll.batches.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="queueError()!" (retry)="fetchQueue()" />
          }
          @default {
            @if (queue().length > 0) {
              <bba-table data-testid="application-queue-table" [label]="'payroll.batches.applications.title' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.benefit' | translate }}</th>
                    <th scope="col">{{ 'payroll.benefits.columns.date' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.benefits.columns.amount' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.benefits.columns.reference' | translate }}</th>
                    <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (application of queue(); track application.id) {
                    <tr data-testid="queue-row" [attr.data-code]="application.employee.code" [attr.data-benefit]="application.benefit">
                      <td class="cell-nowrap mono">{{ application.employee.code }}</td>
                      <td>{{ 'payroll.benefits.kind.' + application.benefit | translate }}</td>
                      <td class="cell-nowrap">{{ date(application.date) }}</td>
                      <td class="num" data-testid="queue-amount">{{ money(application.amount) }}</td>
                      <td class="hide-sm">{{ application.reference }}</td>
                      <td>
                        <bba-benefit-row-actions
                          kind="application"
                          [actions]="queueSteps(application)"
                          [busy]="dialogLock.running()"
                          (act)="payApplication(application)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      </section>
    }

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
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.provision' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.batches.columns.cases' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (batch of items; track batch.lotId ?? batch.runId) {
                <tr data-testid="batch-row" [attr.data-number]="number(batch)" [attr.data-status]="batch.status">
                  <td class="cell-nowrap">
                    <a class="link mono" data-testid="batch-link" [routerLink]="linkOf(batch)" [state]="origin.from()">{{
                      number(batch)
                    }}</a>
                  </td>
                  <td class="cell-nowrap">{{ date(batch.period.start) }} - {{ date(batch.period.end) }}</td>
                  <td class="hide-sm">{{ 'payroll.runs.kind.' + batch.kind | translate }}</td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(batch.status)" [label]="'payroll.batches.status.' + batch.status | translate" />
                    @if (waiting(batch.status) && session.can('payroll.pay')) {
                      <a
                        class="link pay"
                        data-testid="batch-pay"
                        [routerLink]="['/nomina/planillas', batch.runId]"
                        [state]="origin.from()"
                        >{{ 'payroll.batches.pay' | translate }}</a
                      >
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
                  <td class="hide-sm bank">{{ batch.bankAccount?.name ?? '—' }}</td>
                  <td class="hide-sm mono">{{ batch.transferReference ?? '—' }}</td>
                  <td class="hide-sm cell-nowrap">{{ batch.paymentDate ? date(batch.paymentDate) : '—' }}</td>
                  <td class="hide-sm mono cell-nowrap" data-testid="batch-entry">{{ batch.entryNumber ?? '—' }}</td>
                  <td class="hide-sm mono cell-nowrap" data-testid="batch-provision">{{ batch.provisionEntryNumber ?? '—' }}</td>
                  <td class="hide-sm mono" data-testid="batch-cases">{{ batch.heldCases.join(', ') || '—' }}</td>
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
    .queue {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .bank {
      max-inline-size: 11rem;
    }
    .queue-none {
      margin: 0;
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
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly benefits = inject(BenefitApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  /** T-PRL P4 (UC-PRL-068): the authorised benefit applications Treasury pays, oldest first. */
  protected readonly queue = signal<BenefitApplication[]>([]);
  protected readonly queueState = signal<'loading' | 'ready' | 'error'>('loading');
  protected readonly queueError = signal<ApiError | null>(null);
  protected readonly sort = signal(batchSort(null));
  protected readonly page = signal(1);
  protected readonly filtered = signal(false);
  protected readonly String = String;

  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly kindControl = new FormControl<string | null>(null);
  protected readonly yearControl = new FormControl<string | null>(null);

  protected readonly statusOptions: SelectOption[] = BATCH_STATUSES.map((status) => ({
    value: status,
    label: this.translate.instant(`payroll.batches.status.${status}`)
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
    void this.fetchQueue();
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

  protected async fetchQueue(): Promise<void> {
    if (this.queueState() !== 'ready') this.queueState.set('loading');
    try {
      const answer = await firstValueFrom(this.benefits.listApplications({ status: ['AUTORIZADA'], sort: 'createdAt', size: 200 }));
      this.queue.set(answer.items);
      this.queueState.set('ready');
    } catch (error) {
      this.queueError.set(toApiError(error));
      this.queueState.set('error');
    }
  }

  protected queueSteps(application: BenefitApplication): RowAction[] {
    return applicationActions(application, this.session.me()?.user?.id, this.session);
  }

  /** UC-PRL-071: the bank, the date and the voucher; the application leaves the queue once paid. */
  protected async payApplication(application: BenefitApplication): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const paid = await firstValueFrom(
        this.dialog
          .open<PayApplicationDialog, PayApplicationDialogData, BenefitApplication>(PayApplicationDialog, {
            ...dialogSize('md'),
            data: { application },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (paid) {
        this.toast.success('payroll.benefits.done.paid');
        await this.fetchQueue();
      }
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
    return batchTone(status);
  }

  protected waiting(status: string): boolean {
    return isWaiting(status);
  }

  protected number(batch: PayrollBatchItem): string {
    return batchNumber(batch);
  }

  protected linkOf(batch: PayrollBatchItem): string[] {
    return batchRoute(batch);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
