import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { AssociationLotPreviewResponse, AssociationLotSummaryResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, IdempotencyKey, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  FiltersBarComponent,
  PageHeaderComponent,
  type TabLink,
  TabsComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LotsSummary } from './summary-panel';
import { formatMonth } from '../members/member-rules';
import { LOT_CREATE, LOT_STATUSES, LOT_TONE, type LotStatus, monthOf, shiftMonth, statusOf } from './lot-rules';

type Load<T> = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; value: T };

const SIZE = 50;

/**
 * "Descuentos para RR. HH." (UC-ASO-060, 061, 062; BR-ASO-024): the month's due instalments as the preview shows them, with the
 * authorised exceptions applied and what blocks the issue, and "Emitir lote" for a holder of `association_lot.create`; below, the
 * lots with their status, filterable by status and by the cancellations waiting. A lot opens its own page (send, return, apply,
 * cancel). The month, the filters and the page are in the URL (`?mes=&estado=&cancelacion=&pagina=`). Who may issue is the
 * server's: the page only leaves out the button for who lacks the code.
 */
@Component({
  selector: 'bba-lots-page',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FiltersBarComponent,
    PageHeaderComponent,
    SelectComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TabsComponent,
    LotsSummary,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.lots.title' | translate" [subtitle]="'association.lots.subtitle' | translate" />

    <bba-tabs [label]="'association.lots.views' | translate" [tabs]="tabs()">
      @if (vista() === 'resumen') {
        <bba-lots-summary
          [month]="month()"
          [monthName]="monthName()"
          [previousMonth]="shift(-1)"
          [nextMonth]="shift(1)"
          (monthChange)="goToMonth($event)"
        />
      } @else {
        <section class="panel" data-testid="month-panel" [attr.aria-label]="'association.lots.month.title' | translate">
          <div class="month-bar">
            <bba-button
              variant="outlined"
              icon="chevron_left"
              data-testid="month-previous"
              [label]="'association.lots.month.previous' | translate"
              (clicked)="goToMonth(shift(-1))"
            />
            <h2 class="month-name" data-testid="month-name">{{ monthName() }}</h2>
            <bba-button
              variant="outlined"
              icon="chevron_right"
              data-testid="month-next"
              [label]="'association.lots.month.next' | translate"
              (clicked)="goToMonth(shift(1))"
            />
          </div>

          @switch (preview().state) {
            @case ('loading') {
              <bba-spinner [label]="'association.lots.month.loading' | translate" />
            }
            @case ('error') {
              <bba-error-state [error]="previewError()!" (retry)="loadPreview()" />
            }
            @default {
              @if (previewValue(); as month) {
                @if (month.openLot; as open) {
                  <bba-banner tone="info" data-testid="open-lot">
                    {{
                      'association.lots.month.openLot'
                        | translate: { number: open.number, status: ('association.lots.status.' + open.status | translate) }
                    }}
                    <a
                      class="link"
                      data-testid="open-lot-link"
                      [routerLink]="['/asociacion/descuentos', open.id]"
                      [state]="origin.from()"
                      >{{ 'association.lots.month.openLotLink' | translate }}</a
                    >
                  </bba-banner>
                }
                @if (month.pendingExceptions.length > 0) {
                  <bba-banner tone="warning" data-testid="pending-exceptions">
                    {{ 'association.lots.month.pendingExceptions' | translate: { count: month.pendingExceptions.length } }}
                    @for (exception of month.pendingExceptions; track exception.id) {
                      <span class="chip mono">{{ exception.number }} · {{ exception.loanNumber }}</span>
                    }
                    <a
                      class="link"
                      [routerLink]="['/asociacion/excepciones']"
                      [queryParams]="{ estado: 'PENDIENTE' }"
                      [state]="origin.from()"
                      >{{ 'association.lots.month.pendingExceptionsLink' | translate }}</a
                    >
                  </bba-banner>
                }

                @if (month.rows.length === 0) {
                  <bba-empty-state
                    icon="payments"
                    data-testid="month-empty"
                    [title]="'association.lots.month.emptyTitle' | translate"
                    [body]="'association.lots.month.emptyBody' | translate"
                  />
                } @else {
                  <p class="summary" data-testid="month-summary">
                    {{ 'association.lots.month.summary' | translate: { count: month.rowCount, total: money(month.expectedTotal) } }}
                  </p>
                  <bba-table data-testid="month-rows" [stickyFirstColumn]="true" [label]="'association.lots.month.rowsLabel' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'association.lots.fields.member' | translate }}</th>
                        <th scope="col">{{ 'association.lots.fields.loan' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'association.lots.fields.instalment' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'association.lots.fields.dueOn' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.lots.fields.planned' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.lots.fields.expected' | translate }}</th>
                        <th scope="col">{{ 'association.lots.fields.notes' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (row of month.rows; track row.loanId) {
                        <tr [attr.data-loan]="row.loanNumber">
                          <th scope="row">
                            {{ row.memberName }} <span class="text-secondary mono">{{ row.memberCode }}</span>
                          </th>
                          <td class="mono cell-nowrap">{{ row.loanNumber }}</td>
                          <td class="hide-sm">{{ row.instalment }}</td>
                          <td class="hide-sm cell-nowrap">{{ day(row.dueOn) }}</td>
                          <td class="num cell-nowrap">Q {{ money(row.planned) }}</td>
                          <td class="num cell-nowrap" data-testid="row-expected">Q {{ money(row.expected) }}</td>
                          <td>
                            @for (warning of row.warnings; track warning) {
                              <bba-status-tag tone="warning" [label]="'association.lots.warning.' + warning | translate" />
                            }
                          </td>
                        </tr>
                      }
                    </tbody>
                  </bba-table>
                }

                @if (month.skipped.length > 0) {
                  <details class="skipped" data-testid="month-skipped">
                    <summary>{{ 'association.lots.month.skipped' | translate: { count: month.skipped.length } }}</summary>
                    <ul>
                      @for (skip of month.skipped; track skip.loanId) {
                        <li>
                          <span class="mono">{{ skip.loanNumber }}</span> · {{ skip.memberName }} ·
                          {{ 'association.lots.skip.' + skip.reason | translate: { date: day(skip.dueOn) } }}
                        </li>
                      }
                    </ul>
                  </details>
                }

                @if (session.can(createCode)) {
                  <div class="issue">
                    <bba-button
                      variant="filled"
                      icon="description"
                      data-testid="issue"
                      [label]="'association.lots.issue.open' | translate"
                      [disabled]="!month.canIssue"
                      (clicked)="issue(month)"
                    />
                    @if (!month.canIssue && month.rows.length > 0) {
                      <span class="text-secondary" data-testid="issue-blocked">{{ 'association.lots.issue.blocked' | translate }}</span>
                    }
                  </div>
                }
              }
            }
          }
        </section>

        <h2 class="section">{{ 'association.lots.list.title' | translate }}</h2>
        <bba-filters-bar [active]="filtered()" (clear)="clearFilters()">
          <bba-select
            class="filter"
            data-testid="status-filter"
            [label]="'association.lots.list.status' | translate"
            [control]="statusControl"
            [options]="statusOptions"
            [emptyLabel]="'association.lots.list.allStatuses' | translate"
          />
        </bba-filters-bar>
        @if (cancelacion()) {
          <bba-banner tone="info" data-testid="cancel-filter-note">{{ 'association.lots.list.onlyCancellations' | translate }}</bba-banner>
        }

        @switch (list().state) {
          @case ('loading') {
            <bba-spinner [label]="'association.lots.list.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="listError()!" (retry)="loadList()" />
          }
          @default {
            @if (shownLots().length === 0) {
              @if (filtered()) {
                <bba-empty-state variant="filtered" (clearFilters)="clearFilters()" />
              } @else {
                <bba-empty-state
                  icon="description"
                  data-testid="lots-empty"
                  [title]="'association.lots.list.emptyTitle' | translate"
                  [body]="'association.lots.list.emptyBody' | translate"
                />
              }
            } @else {
              <bba-table
                data-testid="lots"
                [stickyFirstColumn]="true"
                [label]="'association.lots.list.title' | translate"
                [paged]="true"
                [page]="page()"
                [hasNext]="hasNext()"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.lots.fields.number' | translate }}</th>
                    <th scope="col">{{ 'association.lots.fields.month' | translate }}</th>
                    <th scope="col">{{ 'association.lots.fields.status' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.lots.fields.rows' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.lots.fields.expected' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.lots.fields.sentReference' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (lot of shownLots(); track lot.id) {
                    <tr [attr.data-lot]="lot.number" [attr.data-status]="lot.status">
                      <th scope="row" class="cell-nowrap">
                        <a class="link" data-testid="lot-link" [routerLink]="['/asociacion/descuentos', lot.id]" [state]="origin.from()">{{
                          lot.number
                        }}</a>
                      </th>
                      <td class="cell-nowrap">{{ monthText(lot.month) }}</td>
                      <td>
                        <bba-status-tag
                          data-testid="lot-status"
                          [tone]="tone(lot.status)"
                          [label]="'association.lots.status.' + lot.status | translate"
                        />
                        @if (lot.cancelPending) {
                          <bba-status-tag
                            data-testid="lot-cancel-pending"
                            tone="warning"
                            [label]="'association.lots.cancelPending' | translate"
                          />
                        }
                      </td>
                      <td class="num hide-sm">{{ lot.rowCount }}</td>
                      <td class="num cell-nowrap">Q {{ money(lot.expectedTotal) }}</td>
                      <td class="hide-sm mono">{{ lot.sentReference ?? '' }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .panel {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      background: var(--bg-surface);
    }
    .month-bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .month-name {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .section {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .summary {
      font-weight: var(--font-weight-semibold);
    }
    .chip {
      display: inline-block;
      margin-inline: var(--space-1);
    }
    .issue {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .skipped ul {
      margin-top: var(--space-2);
      padding-inline-start: var(--space-5);
    }
    .filter {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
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
export class LotsPage {
  readonly mes = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly cancelacion = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  /** `resumen` opens the HR summary of the month (UC-ASO-086); any other value is the month's home and the lots. */
  readonly vista = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly createCode = LOT_CREATE;

  protected readonly preview = signal<Load<AssociationLotPreviewResponse>>({ state: 'loading' });
  protected readonly list = signal<Load<AssociationLotSummaryResponse[]>>({ state: 'loading' });
  protected readonly hasNext = signal(false);
  protected readonly statusControl = new FormControl<string | null>(null);
  protected readonly statusOptions: SelectOption[] = LOT_STATUSES.map((value) => ({
    value,
    label: this.translate.instant(`association.lots.status.${value}`) as string
  }));
  private readonly key = new IdempotencyKey();
  private previewGeneration = 0;
  private listGeneration = 0;

  protected monthText(month: string): string {
    return formatMonth(month);
  }

  protected readonly month = computed(() => monthOf(this.mes()) ?? todayInGuatemala().slice(0, 7));
  protected readonly status = computed(() => statusOf(this.estado()));
  protected readonly page = computed(() => Math.max(1, Number(this.pagina()) || 1));
  protected readonly filtered = computed(() => !!(this.status() || this.cancelacion()));
  protected readonly monthName = computed(() => {
    const [year, number] = this.month().split('-');
    return `${this.translate.instant(`association.lots.months.${Number(number)}`) as string} ${year}`;
  });
  protected readonly previewValue = computed(() => {
    const preview = this.preview();
    return preview.state === 'ready' ? preview.value : null;
  });
  protected readonly previewError = computed(() => {
    const preview = this.preview();
    return preview.state === 'error' ? preview.error : null;
  });
  protected readonly listError = computed(() => {
    const list = this.list();
    return list.state === 'error' ? list.error : null;
  });
  /** The lots the list shows: with `?cancelacion=si` only those with a cancellation waiting (the API has no filter for it). */
  protected readonly shownLots = computed(() => {
    const list = this.list();
    if (list.state !== 'ready') return [];
    return this.cancelacion() ? list.value.filter((lot) => lot.cancelPending) : list.value;
  });

  protected readonly tabs = computed<TabLink[]>(() => {
    const summary = this.vista() === 'resumen';
    return [
      {
        id: 'descuentos',
        label: this.translate.instant('association.lots.tabs.descuentos') as string,
        route: '/asociacion/descuentos',
        queryParams: { vista: null, pagina: null },
        active: !summary
      },
      {
        id: 'resumen',
        label: this.translate.instant('association.lots.tabs.resumen') as string,
        route: '/asociacion/descuentos',
        queryParams: { vista: 'resumen', pagina: null },
        active: summary
      }
    ];
  });

  constructor() {
    effect(() => {
      if (this.vista() === 'resumen') return;
      this.month();
      untracked(() => void this.loadPreview());
    });
    effect(() => {
      if (this.vista() === 'resumen') return;
      this.status();
      this.page();
      untracked(() => void this.loadList());
    });
    effect(() => {
      const status = this.status();
      untracked(() => {
        if (this.statusControl.value !== status) this.statusControl.setValue(status, { emitEvent: false });
      });
    });
    this.statusControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.navigate({ estado: value || null, pagina: null }));
  }

  protected tone(status: string): 'info' | 'warning' | 'success' | 'neutral' {
    return LOT_TONE[status as LotStatus] ?? 'neutral';
  }
  protected money(cents: number): string {
    return formatMoney(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected shift(step: number): string {
    return shiftMonth(this.month(), step);
  }

  protected goToMonth(month: string): void {
    this.navigate({ mes: month });
  }
  protected goToPage(page: number): void {
    this.navigate({ pagina: page > 1 ? String(page) : null });
  }
  protected clearFilters(): void {
    this.navigate({ estado: null, cancelacion: null, pagina: null });
  }
  private navigate(params: Record<string, string | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }

  protected async loadPreview(): Promise<void> {
    const generation = ++this.previewGeneration;
    this.preview.set({ state: 'loading' });
    try {
      const value = await firstValueFrom(this.api.previewAssociationLot({ query: { month: this.month() } }));
      if (generation === this.previewGeneration) this.preview.set({ state: 'ready', value });
    } catch (error) {
      if (generation === this.previewGeneration) this.preview.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected async loadList(): Promise<void> {
    const generation = ++this.listGeneration;
    this.list.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(
        this.api.listAssociationLots({ query: { ...(this.status() ? { status: [this.status()!] } : {}), page: this.page(), size: SIZE } })
      );
      if (generation !== this.listGeneration) return;
      this.hasNext.set(answer.page.hasNext);
      this.list.set({ state: 'ready', value: answer.items });
    } catch (error) {
      if (generation === this.listGeneration) this.list.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Issues the month's lot with what the preview showed; the server refuses it when a loan changed since (`ASO_LOT_LOANS_CHANGED`). */
  protected async issue(month: AssociationLotPreviewResponse): Promise<void> {
    let created: { id: string; number: string } | null = null;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.lots.issue.title',
        message: 'association.lots.issue.message',
        warning: 'association.lots.issue.warning',
        params: { month: this.monthName(), count: month.rowCount, total: formatMoney(month.expectedTotal) },
        confirmLabel: 'association.lots.issue.confirm',
        icon: 'description',
        // The lot's page comes next: the confirmation waits for it to show.
        refresh: async () => {
          if (created) await this.origin.open(`/asociacion/descuentos/${(created as { id: string }).id}`);
        },
        action: async () => {
          created = await firstValueFrom(
            this.api.createAssociationLot(
              { header: { 'Idempotency-Key': this.key.current() } },
              {
                month: month.month,
                loans: month.rows.map((row) => ({
                  loanId: row.loanId,
                  version: row.loanVersion,
                  instalment: row.instalment,
                  expected: row.expected
                }))
              }
            )
          );
          this.key.renew();
        }
      })
    );
    if (done && created) {
      this.toast.success('association.lots.issue.done', { number: (created as { number: string }).number });
    } else {
      // A refusal shows in the dialog; the preview may have moved under it (a loan changed), so it is read again.
      void this.loadPreview();
    }
  }
}
