import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { PettyCashFundResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  type ToggleOption,
  ToastService,
  dialogSize,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DEFAULT_FUND_SORT, FUND_SORTS, FUND_STATUSES, FUND_TONE, type FundStatus, fundListQuery, fundStatusOf } from './fund-rules';
import { FundDialog } from './fund-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: PettyCashFundResponse[]; hasNext: boolean };

const SIZE = 50;

/**
 * "Fondos de caja chica" (UC-TRE-032): the company's boxes with what each should hold, what the ledger says it holds and the vouchers
 * still open. The active ones by default, `?estado=CERRADO` or `?estado=todos` for the rest, sortable by name and amount, all in the
 * URL (`?estado=&orden=&pagina=`). A row opens the fund's page; "Nuevo fondo" (UC-TRE-034) for who holds `petty_cash.configure`.
 */
@Component({
  selector: 'bba-petty-cash-funds-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    TableComponent,
    InfoTipComponent,
    SortHeaderComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'treasury.funds.title' | translate" [subtitle]="'treasury.funds.subtitle' | translate">
      <div actions>
        @if (canConfigure) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-fund"
            [label]="'treasury.funds.new' | translate"
            [disabled]="acting.running()"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-button-toggle-group
      data-testid="fund-status-chips"
      [label]="'treasury.funds.status' | translate"
      [options]="statusOptions"
      [selected]="selected()"
      (selectedChange)="pickStatuses($event)"
    />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.funds.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if ($any(load()).items.length === 0 && page() === 1) {
          <bba-empty-state
            icon="savings"
            [title]="'treasury.funds.emptyTitle' | translate"
            [body]="'treasury.funds.emptyBody' | translate"
          />
        } @else {
          <bba-table
            data-testid="funds"
            [stickyFirstColumn]="true"
            [label]="'treasury.funds.title' | translate"
            [sort]="sort()"
            [paged]="true"
            [page]="page()"
            [hasNext]="$any(load()).hasNext"
            (sortChange)="sortBy($event)"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th bba-sort-header="name" [label]="'treasury.funds.name' | translate"></th>
                <th scope="col" class="hide-xs">{{ 'treasury.funds.branch' | translate }}</th>
                <th scope="col">{{ 'treasury.funds.custodian' | translate }}</th>
                <th class="num" bba-sort-header="amount" [label]="'treasury.funds.amount' | translate"></th>
                <th class="num hide-xs" scope="col">
                  {{ 'treasury.funds.balance' | translate }}
                  <bba-info-tip text="treasury.fundPage.tip.balance" [topic]="'treasury.funds.balance' | translate" />
                </th>
                <th class="num hide-sm" scope="col">{{ 'treasury.funds.openVouchers' | translate }}</th>
                <th scope="col">{{ 'treasury.funds.statusColumn' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (fund of $any(load()).items; track fund.id) {
                <tr [attr.data-id]="fund.id" [attr.data-name]="fund.name">
                  <th scope="row">
                    <a class="link" data-testid="fund-link" [routerLink]="['/tesoreria/cajas-chicas', fund.id]" [state]="origin.from()">{{
                      fund.name
                    }}</a>
                  </th>
                  <td class="hide-xs">{{ fund.branch.name }}</td>
                  <td>{{ fund.custodian.name }}</td>
                  <td class="num cell-nowrap" data-testid="fund-amount">{{ money(fund.amount) }}</td>
                  <td class="num cell-nowrap hide-xs" data-testid="fund-balance">{{ money(fund.ledgerBalance) }}</td>
                  <td class="num cell-nowrap hide-sm">{{ money(fund.openVouchers) }}</td>
                  <td>
                    <bba-status-tag data-testid="fund-status" [tone]="tone(fund.status)" [label]="statusLabel(fund.status)" />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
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
  `
})
export class PettyCashFundsPage {
  protected readonly acting = new ActionLock();
  readonly estado = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  protected readonly origin = inject(OriginNav);

  protected readonly canConfigure = this.session.can('petty_cash.configure');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly statusOptions: ToggleOption[] = FUND_STATUSES.map((value) => ({
    value,
    label: this.label(`fundStatus.${value}`, value)
  }));
  private generation = 0;

  /** No `estado` is the active funds; `todos` (or any unknown value) is both. */
  private readonly status = computed<FundStatus | null>(() => fundStatusOf(this.estado()));
  protected readonly selected = computed<FundStatus[]>(() => {
    const status = this.status();
    return status ? [status] : [];
  });
  protected readonly sort = computed(() =>
    (FUND_SORTS as readonly string[]).includes(this.orden() ?? '') ? this.orden()! : DEFAULT_FUND_SORT
  );
  protected readonly page = computed(() => fundListQuery({ pagina: this.pagina() }, SIZE).page);

  constructor() {
    effect(() => {
      this.estado();
      this.orden();
      this.pagina();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: FundStatus) {
    return FUND_TONE[status] ?? 'neutral';
  }

  protected statusLabel(status: string): string {
    return this.label(`fundStatus.${status}`, status);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** One chip is that status; none or both is every status. */
  protected pickStatuses(statuses: readonly string[]): void {
    const one = FUND_STATUSES.filter((status) => statuses.includes(status));
    this.navigate({ estado: one.length === 1 ? one[0] : 'todos', pagina: null });
  }

  protected sortBy(sort: string): void {
    this.navigate({ orden: sort === DEFAULT_FUND_SORT ? null : sort, pagina: null });
  }

  protected goToPage(page: number): void {
    this.navigate({ pagina: page === 1 ? null : page });
  }

  /** UC-TRE-034: the dialog creates the fund and its page opens. */
  protected create(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<FundDialog, { fund: PettyCashFundResponse | null }, PettyCashFundResponse>(FundDialog, {
            ...dialogSize('md'),
            autoFocus: 'first-tabbable',
            data: { fund: null }
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('treasury.fundDialog.created', { name: saved.name });
      await this.origin.open(`/tesoreria/cajas-chicas/${saved.id}`);
    });
  }

  private navigate(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const query = fundListQuery({ estado: this.estado(), orden: this.orden(), pagina: this.pagina() }, SIZE);
      const answer = await firstValueFrom(this.api.listPettyCashFunds({ query }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private label(key: string, raw: string): string {
    const full = `treasury.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }
}
