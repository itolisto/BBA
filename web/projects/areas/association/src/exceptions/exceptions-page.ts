import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { AssociationExceptionResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  ReasonComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ButtonComponent,
  formatDate,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { EXCEPTION_STATUSES, EXCEPTION_TONE, type ExceptionStatus, mayDecideExceptions } from '../collections/collections-rules';
import { ExceptionActions } from '../collections/exception-actions';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: AssociationExceptionResponse[]; hasNext: boolean };

const SIZE = 50;

/** The status a query value names, or null for none or an unknown one. */
export const exceptionStatusOf = (value: string | null | undefined): ExceptionStatus | null =>
  (EXCEPTION_STATUSES as readonly string[]).includes(value ?? '') ? (value as ExceptionStatus) : null;

/**
 * "Excepciones" (UC-ASO-073, BR-ASO-028): the instalment exceptions of the company's loans, the pending ones first; each opens its loan,
 * and a holder of an approval code authorises or rejects a pending one and revokes an authorised one (UC-ASO-072, UC-ASO-077). The
 * route (Gerencia or Junta) and the bar on the requester are the server's; the page shows its refusal. The status filter and the page
 * are in the URL (`?estado=&pagina=`).
 */
@Component({
  selector: 'bba-exceptions-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    PageHeaderComponent,
    ReasonComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.exceptions.title' | translate" [subtitle]="'association.exceptions.subtitle' | translate" />

    <bba-filters-bar [active]="!!status()" (clear)="clearFilters()">
      <bba-select
        class="filter"
        data-testid="status-filter"
        [label]="'association.lots.list.status' | translate"
        [control]="statusControl"
        [options]="statusOptions"
        [emptyLabel]="'association.lots.list.allStatuses' | translate"
      />
    </bba-filters-bar>
    @if (pendingBarred()) {
      <bba-reason data-testid="decide-barred" text="association.exceptions.barred" />
    }
    @if (conflict()) {
      <bba-banner tone="warning" data-testid="exceptions-conflict">{{ 'association.exceptions.conflict' | translate }}</bba-banner>
    }

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.exceptions.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="error()!" (retry)="reload()" />
      }
      @default {
        @if (items().length === 0) {
          @if (status()) {
            <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
          } @else {
            <bba-empty-state
              icon="rule"
              data-testid="exceptions-empty"
              [title]="'association.exceptions.emptyTitle' | translate"
              [body]="'association.exceptions.emptyBody' | translate"
            />
          }
        } @else {
          <bba-table
            data-testid="exceptions-queue"
            [stickyFirstColumn]="true"
            [label]="'association.exceptions.title' | translate"
            [paged]="true"
            [page]="page()"
            [hasNext]="hasNext()"
            (pageChange)="goToPage($event)"
          >
            <thead>
              <tr>
                <th scope="col">{{ 'association.collections.exception.number' | translate }}</th>
                <th scope="col">{{ 'association.lots.fields.loan' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.lots.fields.instalment' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.lots.fields.dueOn' | translate }}</th>
                <th scope="col" class="num">{{ 'association.exceptions.pays' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.collections.exception.reason' | translate }}</th>
                <th scope="col">{{ 'association.lots.fields.status' | translate }}</th>
                @if (mayDecide()) {
                  <th scope="col">{{ 'association.disbursements.fields.actions' | translate }}</th>
                }
              </tr>
            </thead>
            <tbody>
              @for (item of items(); track item.id) {
                <tr [attr.data-exception]="item.number" [attr.data-status]="item.status">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="link mono"
                      data-testid="exception-link"
                      [routerLink]="['/asociacion/solicitudes', item.loanId]"
                      fragment="sec-collections"
                      [state]="origin.from()"
                      >{{ item.number }}</a
                    >
                  </th>
                  <td>
                    <a
                      class="link mono"
                      data-testid="exception-loan"
                      [routerLink]="['/asociacion/solicitudes', item.loanId]"
                      [state]="origin.from()"
                      >{{ item.loanNumber }}</a
                    >
                    <div class="text-secondary">{{ item.memberName }}</div>
                  </td>
                  <td class="hide-sm">{{ item.instalment }}</td>
                  <td class="hide-sm cell-nowrap">{{ day(item.dueOn) }}</td>
                  <td class="num cell-nowrap">
                    {{ 'association.exceptions.paysOf' | translate: { amount: money(item.amount), planned: money(item.planned) } }}
                  </td>
                  <td class="hide-sm">{{ 'association.collections.exception.reasons.' + item.reason | translate }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="exception-status"
                      [tone]="tone(item.status)"
                      [label]="'association.collections.exceptionStatus.' + item.status | translate"
                    />
                    @if (item.status === 'PENDIENTE' && item.route) {
                      <div class="text-secondary" data-testid="exception-route">
                        {{ 'association.exceptions.route.' + item.route | translate }}
                      </div>
                    }
                  </td>
                  @if (mayDecide()) {
                    <td>
                      <div class="actions">
                        @if (item.status === 'PENDIENTE') {
                          <bba-button
                            variant="filled"
                            icon="check"
                            data-testid="decide"
                            [label]="'association.collections.decide.open' | translate"
                            [disabled]="dialogLock.running()"
                            (clicked)="decide(item)"
                          />
                        }
                        @if (item.status === 'AUTORIZADA') {
                          <bba-button
                            variant="outlined"
                            icon="block"
                            data-testid="revoke"
                            [label]="'association.collections.revoke.open' | translate"
                            [disabled]="dialogLock.running()"
                            (clicked)="revoke(item)"
                          />
                        }
                      </div>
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
      gap: var(--space-4);
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class ExceptionsPage {
  readonly estado = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly actions = inject(ExceptionActions);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly conflict = signal(false);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = EXCEPTION_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`association.collections.exceptionStatus.${value}`) as string
  }));
  private generation = 0;

  protected readonly status = computed(() => exceptionStatusOf(this.estado()));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly mayDecide = computed(() => mayDecideExceptions((code) => this.session.can(code)));
  /** Someone who cannot decide, with a decision waiting: the queue says why it offers no action. */
  protected readonly pendingBarred = computed(() => !this.mayDecide() && this.items().some((item) => item.status === 'PENDIENTE'));
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });
  protected readonly hasNext = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.hasNext;
  });
  protected readonly error = computed(() => {
    const load = this.load();
    return load.state === 'error' ? load.error : null;
  });

  constructor() {
    effect(() => {
      this.status();
      this.page();
      untracked(() => void this.reload());
    });
    effect(() => {
      const status = this.status();
      untracked(() => {
        if (this.statusControl.value !== status) this.statusControl.setValue(status, { emitEvent: false });
      });
    });
    this.statusControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.navigate({ estado: value || null, pagina: null }));
  }

  protected tone(status: string): 'warning' | 'success' | 'danger' | 'neutral' {
    return EXCEPTION_TONE[status as ExceptionStatus] ?? 'neutral';
  }
  protected money(cents: number): string {
    return formatMoney(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected goToPage(page: number): void {
    this.navigate({ pagina: page > 1 ? String(page) : null });
  }
  protected clearFilters(): void {
    this.navigate({ estado: null, pagina: null });
  }
  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationExceptions({
          query: { ...(this.status() ? { status: [this.status()!] } : {}), page: this.page(), size: SIZE }
        })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async decide(item: AssociationExceptionResponse): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const outcome = await this.actions.decide(item, () => this.reload());
      this.conflict.set(outcome === 'conflict');
    });
  }

  protected async revoke(item: AssociationExceptionResponse): Promise<void> {
    const outcome = await this.actions.revoke(item, () => this.reload());
    this.conflict.set(outcome === 'conflict');
  }
}
