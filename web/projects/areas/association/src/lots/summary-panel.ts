import { ChangeDetectionStrategy, Component, effect, input, output, signal, untracked, inject } from '@angular/core';
import type { DeductionSummaryResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  KeyValueComponent,
  type KeyValueItem,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatAmount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LOT_TONE, type LotStatus } from './lot-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; summary: DeductionSummaryResponse };

/**
 * "Resumen para RR. HH." (UC-ASO-086, BR-ASO-026): a month's lots but the cancelled ones, each with what the association asked HR to
 * deduct and what HR took, member by member, the differences and their reasons. Nothing is recomputed: the figures are the lot's
 * frozen rows and the stored payments (or, before the lot is applied, its last return's). The totals are the applied lots' alone.
 * The month is the page's: this panel asks for another with [monthChange].
 */
@Component({
  selector: 'bba-lots-summary',
  imports: [
    ButtonComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    KeyValueComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="panel" data-testid="summary-panel" [attr.aria-label]="'association.lots.summary.title' | translate">
      <div class="month-bar">
        <bba-button
          variant="outlined"
          icon="chevron_left"
          data-testid="summary-previous"
          [label]="'association.lots.month.previous' | translate"
          (clicked)="monthChange.emit(shifted(-1))"
        />
        <h2 class="month-name" data-testid="summary-month">{{ monthName() }}</h2>
        <bba-button
          variant="outlined"
          icon="chevron_right"
          data-testid="summary-next"
          [label]="'association.lots.month.next' | translate"
          (clicked)="monthChange.emit(shifted(1))"
        />
      </div>

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'association.lots.summary.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (summary(); as summary) {
            @if (summary.lots.length === 0) {
              <bba-empty-state
                icon="receipt_long"
                data-testid="summary-empty"
                [title]="'association.lots.summary.emptyTitle' | translate"
                [body]="'association.lots.summary.emptyBody' | translate"
              />
            } @else {
              <bba-key-value data-testid="summary-totals" [items]="totalItems(summary)" />
              @for (lot of summary.lots; track lot.id) {
                <article class="lot" data-testid="summary-lot" [attr.data-lot]="lot.number" [attr.data-source]="lot.source">
                  <h3 class="lot-title">
                    <span class="mono">{{ lot.number }}</span>
                    <bba-status-tag [tone]="tone(lot.status)" [label]="'association.lots.status.' + lot.status | translate" />
                  </h3>
                  <p class="text-secondary" data-testid="summary-source">
                    {{ 'association.lots.summary.source.' + lot.source | translate }}
                    @if (lot.sentReference) {
                      · {{ 'association.lots.fields.sentReference' | translate }}
                      <span class="mono">{{ lot.sentReference }}</span>
                    }
                  </p>
                  <bba-table data-testid="summary-rows" [label]="'association.lots.summary.rows' | translate">
                    <thead>
                      <tr>
                        <th scope="col">{{ 'association.lots.fields.member' | translate }}</th>
                        <th scope="col" class="hide-sm">{{ 'association.lots.fields.loan' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.lots.summary.expected' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.lots.summary.deducted' | translate }}</th>
                        <th scope="col" class="num">{{ 'association.lots.summary.difference' | translate }}</th>
                        <th scope="col">{{ 'association.lots.summary.reason' | translate }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (row of lot.rows; track row.loanId) {
                        <tr [attr.data-loan]="row.loanNumber" [attr.data-difference]="row.difference ? 'true' : 'false'">
                          <th scope="row">
                            {{ row.memberName }} <span class="text-secondary mono">{{ row.memberCode }}</span>
                          </th>
                          <td class="mono cell-nowrap hide-sm">{{ row.loanNumber }}</td>
                          <td class="num cell-nowrap">{{ money(row.expected) }}</td>
                          <td class="num cell-nowrap" data-testid="row-deducted">
                            @if (row.deducted != null) {
                              {{ money(row.deducted) }}
                            } @else {
                              <span class="text-secondary">—</span>
                            }
                          </td>
                          <td class="num cell-nowrap" data-testid="row-difference">
                            @if (row.difference) {
                              <bba-status-tag tone="warning" [label]="money(row.difference)" />
                            } @else if (row.difference === 0) {
                              {{ money(0) }}
                            }
                          </td>
                          <td data-testid="row-reason">{{ row.reason ?? '' }}</td>
                        </tr>
                      }
                    </tbody>
                    <tfoot>
                      <tr>
                        <th scope="row" colspan="2">{{ 'association.lots.summary.lotTotal' | translate }}</th>
                        <td class="num cell-nowrap">{{ money(lot.expectedTotal) }}</td>
                        <td class="num cell-nowrap">
                          @if (lot.deductedTotal != null) {
                            {{ money(lot.deductedTotal) }}
                          }
                        </td>
                        <td colspan="2"></td>
                      </tr>
                    </tfoot>
                  </bba-table>
                </article>
              }
            }
          }
        }
      }
    </section>
  `,
  styles: `
    @use 'breakpoints' as bp;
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
    .month-name,
    .lot-title {
      margin: 0;
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .lot {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .lot p {
      margin: 0;
    }
    .lot-title {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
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
export class LotsSummary {
  /** The month the page names, `YYYY-MM`. */
  readonly month = input.required<string>();
  readonly monthName = input.required<string>();
  /** The month before or after the page's, `YYYY-MM`, computed by the page. */
  readonly previousMonth = input.required<string>();
  readonly nextMonth = input.required<string>();
  readonly monthChange = output<string>();

  private readonly api = inject(AsoApi);
  private readonly translate = inject(TranslateService);
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  constructor() {
    effect(() => {
      this.month();
      untracked(() => void this.reload());
    });
  }

  protected summary(): DeductionSummaryResponse | null {
    const load = this.load();
    return load.state === 'ready' ? load.summary : null;
  }
  protected shifted(step: number): string {
    return step < 0 ? this.previousMonth() : this.nextMonth();
  }
  protected money(cents: number): string {
    return formatAmount(cents);
  }
  protected tone(status: string) {
    return LOT_TONE[status as LotStatus] ?? 'neutral';
  }
  protected totalItems(summary: DeductionSummaryResponse): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.lots.summary.totals.${key}`) as string;
    return [
      { label: t('expected'), value: formatAmount(summary.totals.expected) },
      { label: t('deducted'), value: formatAmount(summary.totals.deducted) },
      { label: t('difference'), value: formatAmount(summary.totals.difference) },
      { label: t('rowsWithDifference'), value: String(summary.totals.rowsWithDifference) }
    ];
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const summary = await firstValueFrom(this.api.getAssociationDeductionSummary({ query: { month: this.month() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', summary });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
