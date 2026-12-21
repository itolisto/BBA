import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import type { EntryDimensionRow } from '@bba/api';
import { BannerComponent, StatusTagComponent, TableComponent, formatMoney } from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { TUPLE_TONE, dimensionName, readoutMark, tupleMark, unbalancedCount } from './dimension-rules';

/**
 * "Neteo por dimensión" (V338 V3-C11; UC-PRL-019, BR-PRL-041): for the NOM and the PROV the run would post, the net of every branch x
 * cost centre x business line x project tuple, a tuple that does not net marked "No cuadra" in words and a warning tone. A readout
 * only: nothing is refused and the run is sent all the same (the split of a guard's lines by project is built with the posting).
 */
@Component({
  selector: 'bba-dimension-readout',
  imports: [BannerComponent, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (rows().length > 0) {
      <section class="readout" data-testid="dimension-readout" [attr.data-balanced]="mark() === 'BALANCED'">
        <div class="head">
          <h3 class="heading">{{ 'payroll.runs.dimensions.title' | translate }}</h3>
          <bba-status-tag
            data-testid="dimension-summary"
            [tone]="tone(mark())"
            [label]="'payroll.runs.dimensions.summary.' + mark() | translate: { count: unbalanced() }"
          />
        </div>
        @if (mark() === 'UNBALANCED') {
          <bba-banner tone="warning" data-testid="dimension-note">{{ 'payroll.runs.dimensions.note' | translate }}</bba-banner>
        }
        <bba-table data-testid="dimension-table" [label]="'payroll.runs.dimensions.title' | translate">
          <thead>
            <tr>
              <th scope="col">{{ 'payroll.runs.dimensions.columns.document' | translate }}</th>
              <th scope="col" class="hide-sm">{{ 'payroll.runs.dimensions.columns.branch' | translate }}</th>
              <th scope="col">{{ 'payroll.runs.dimensions.columns.costCenter' | translate }}</th>
              <th scope="col">{{ 'payroll.runs.dimensions.columns.businessLine' | translate }}</th>
              <th scope="col" class="hide-sm">{{ 'payroll.runs.dimensions.columns.project' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.runs.columns.debit' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.runs.columns.credit' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.runs.dimensions.columns.net' | translate }}</th>
              <th scope="col">{{ 'payroll.runs.dimensions.columns.mark' | translate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (row of rows(); track $index) {
              <tr data-testid="dimension-row" [attr.data-document]="row.document" [attr.data-balanced]="row.balanced">
                <th scope="row">{{ 'payroll.runs.dimensions.document.' + row.document | translate }}</th>
                <td class="hide-sm">{{ name('branches', row.branchId) }}</td>
                <td>{{ name('cost-centers', row.costCenterId) }}</td>
                <td>{{ name('business-lines', row.businessLineId) }}</td>
                <td class="hide-sm" data-testid="dimension-project">
                  {{ row.projectId ? name('projects', row.projectId) : ('payroll.runs.dimensions.noProject' | translate) }}
                </td>
                <td class="num">{{ money(row.debit) }}</td>
                <td class="num">{{ money(row.credit) }}</td>
                <td class="num" data-testid="dimension-net">{{ money(row.net) }}</td>
                <td class="cell-nowrap">
                  <bba-status-tag
                    data-testid="dimension-mark"
                    [tone]="tone(markOf(row))"
                    [label]="'payroll.runs.dimensions.mark.' + markOf(row) | translate"
                  />
                </td>
              </tr>
            }
          </tbody>
        </bba-table>
      </section>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .readout {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-body);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class DimensionReadout {
  /** The run's `dimensionBalance`: NOM rows first, then PROV, each sorted by branch, cost centre, business line and project. */
  readonly rows = input.required<readonly EntryDimensionRow[]>();
  /** The names of the dimension values; with none (a person without `dimension.read`) a tuple shows a dash. */
  readonly options = input<DimensionOptions>(NO_DIMENSIONS);

  protected readonly mark = computed(() => readoutMark(this.rows()));
  protected readonly unbalanced = computed(() => unbalancedCount(this.rows()));
  protected readonly tone = (mark: 'BALANCED' | 'UNBALANCED') => TUPLE_TONE[mark];
  protected readonly markOf = tupleMark;

  protected name(kind: 'branches' | 'cost-centers' | 'business-lines' | 'projects', id: string | null | undefined): string {
    return dimensionName(this.options(), kind, id) ?? '—';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
}
