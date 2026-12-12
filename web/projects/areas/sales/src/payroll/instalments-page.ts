import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { PayrollInstalmentItem, PayrollInstalmentsResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SelectComponent,
  type SelectOption,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { INSTALMENT_TONE, instalmentMonths } from './instalment-rules';
import { PlanDialog, type PlanDialogResult } from './plan-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: PayrollInstalmentsResponse };

/**
 * "Cuotas de nómina" (UC-SAL-047, BR-PRL-034; V231's "Cuotas de nómina"): every associate's credit sale with its plan, what payroll
 * deducted so far, the balance, the instalments left and the next one, for a month. A holder of `customer.approve` changes a plan
 * ("Cambiar plan", UC-SAL-048). A sale whose customer has no active labour file is listed "Sin expediente" and nothing is taken.
 */
@Component({
  selector: 'bba-instalments-page',
  imports: [
    RouterLink,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    KpiTileComponent,
    PageHeaderComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.payroll.title' | translate" [subtitle]="'sales.payroll.intro' | translate" />

    <div class="filters">
      <bba-select data-testid="instalments-month" [label]="'sales.payroll.month' | translate" [control]="month" [options]="months" />
    </div>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.payroll.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <div class="tiles">
          <bba-kpi-tile data-testid="tile-due" [label]="'sales.payroll.tiles.due' | translate" [value]="'Q ' + money(due())" />
          <bba-kpi-tile data-testid="tile-sales" [label]="'sales.payroll.tiles.sales' | translate" [value]="'' + items().length" />
          <bba-kpi-tile
            data-testid="tile-unmatched"
            [label]="'sales.payroll.tiles.unmatched' | translate"
            [value]="'' + unmatched()"
            [caption]="unmatched() > 0 ? ('sales.payroll.tiles.unmatchedHint' | translate) : null"
          />
        </div>
        @if (items().length === 0) {
          <bba-empty-state icon="payments" data-testid="instalments-empty" [title]="'sales.payroll.empty' | translate" />
        } @else {
          <bba-table data-testid="instalments-table" [label]="'sales.payroll.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'sales.payroll.cols.partner' | translate }}</th>
                <th scope="col">{{ 'sales.payroll.cols.sale' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'sales.payroll.cols.date' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'sales.payroll.cols.total' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.payroll.cols.deducted' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.payroll.cols.balance' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.payroll.cols.left' | translate }}</th>
                <th scope="col">{{ 'sales.payroll.cols.next' | translate }}</th>
                <th scope="col">{{ 'sales.payroll.cols.state' | translate }}</th>
                @if (canPlan) {
                  <th scope="col">
                    <span class="sr-only">{{ 'sales.payroll.cols.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (item of items(); track item.sale.id) {
                <tr [attr.data-sale]="item.sale.number">
                  <th scope="row">
                    {{ item.customer.legalName }}
                    <span class="caption text-secondary mono">{{ item.customer.employeeCode ?? '—' }}</span>
                  </th>
                  <td class="mono cell-nowrap">
                    <a class="link" [routerLink]="['/ventas', item.sale.id]">{{ item.sale.number }}</a>
                  </td>
                  <td class="cell-nowrap hide-sm">{{ date(item.sale.saleDate) }}</td>
                  <td class="num hide-sm">Q {{ money(item.sale.total) }}</td>
                  <td class="num">Q {{ money(item.deducted) }}</td>
                  <td class="num strong">Q {{ money(item.balance) }}</td>
                  <td class="num" data-testid="instalments-left">{{ item.instalmentsLeft }}</td>
                  <td class="cell-nowrap" data-testid="next-instalment">
                    @if (item.next; as next) {
                      Q {{ money(next.amount) }}
                      <span class="caption text-secondary">{{ date(next.periodEnd) }}</span>
                    } @else {
                      —
                    }
                  </td>
                  <td>
                    <bba-status-tag [tone]="tone[item.state]" [label]="'sales.payroll.states.' + item.state | translate" />
                  </td>
                  @if (canPlan) {
                    <td class="actions">
                      @if (item.state !== 'SALDADA') {
                        <bba-button
                          variant="text"
                          size="sm"
                          icon="edit"
                          data-testid="change-plan"
                          [label]="'sales.payroll.changePlan' | translate"
                          (clicked)="changePlan(item)"
                        />
                      }
                    </td>
                  }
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
      gap: var(--space-5);
    }
    .filters {
      max-width: 16rem;
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(14rem, 1fr));
      gap: var(--space-4);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .strong {
      font-weight: var(--font-weight-semibold);
    }
    .caption {
      display: block;
    }
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .actions {
      text-align: end;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class InstalmentsPage implements OnInit {
  private readonly api = inject(SalApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly store = inject(SessionStore);
  protected readonly canPlan = this.store.can('customer.approve');
  protected readonly tone = INSTALMENT_TONE;

  private readonly today = new Date().toLocaleDateString('en-CA', { timeZone: 'America/Guatemala' });
  protected readonly months: SelectOption[] = instalmentMonths(this.today).map((value) => ({ value, label: value }));
  protected readonly month = new FormControl<string | null>(this.today.slice(0, 7));
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = computed<PayrollInstalmentItem[]>(() => {
    const current = this.load();
    return current.state === 'ready' ? current.answer.items : [];
  });
  protected readonly due = computed(() => {
    const current = this.load();
    return current.state === 'ready' ? current.answer.summary.periods.reduce((sum, period) => sum + period.amount, 0) : 0;
  });
  protected readonly unmatched = computed(() => {
    const current = this.load();
    return current.state === 'ready' ? current.answer.summary.unmatched.sales : 0;
  });

  ngOnInit(): void {
    this.month.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => void this.reload());
    void this.reload();
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listPayrollInstalments({ query: { month: this.month.value ?? undefined } }));
      this.load.set({ state: 'ready', answer });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected changePlan(item: PayrollInstalmentItem): void {
    this.dialog
      .open<PlanDialog, PayrollInstalmentItem, PlanDialogResult>(PlanDialog, { ...dialogSize('sm'), data: item })
      .afterClosed()
      .subscribe((result) => {
        if (!result) return;
        if (result.stale) this.toast.error('sales.payroll.plan.conflict');
        else this.toast.success('sales.payroll.plan.saved');
        void this.reload();
      });
  }
}
