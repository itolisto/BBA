import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { BannerComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import type { BelowCostRow } from './pricing-rules';

/**
 * The question of `INV_PRICE_BELOW_COST` (BR-INV-026, UC-INV-024 E5, UC-INV-025 E5) inside the price dialogs: the associate price
 * net of IVA falls below the average cost at these branches, with the price, the net and the cost of each (the last two "—"
 * without `stock_cost.read`). The dialog's primary button then reads "Guardar de todos modos" and sends `confirmBelowCost`.
 */
@Component({
  selector: 'bba-below-cost-notice',
  imports: [BannerComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-banner tone="warning" data-testid="below-cost">
      <p class="lead">{{ 'inventory.pricing.belowCost.question' | translate }}</p>
      @if (rows().length > 0) {
        <bba-table [label]="'inventory.pricing.belowCost.table' | translate">
          <thead>
            <tr>
              <th scope="col">{{ 'inventory.common.branch' | translate }}</th>
              <th scope="col" class="num">{{ 'inventory.pricing.belowCost.price' | translate }}</th>
              <th scope="col" class="num">{{ 'inventory.pricing.belowCost.net' | translate }}</th>
              <th scope="col" class="num">{{ 'inventory.common.averageCost' | translate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (row of rows(); track row.branch) {
              <tr [attr.data-branch]="row.branch">
                <th scope="row" class="mono">{{ row.branch }}</th>
                <td class="num cell-nowrap">{{ money(row.unitPrice) }}</td>
                <td class="num cell-nowrap">{{ money(row.netPrice) }}</td>
                <td class="num cell-nowrap">{{ money(row.averageCost) }}</td>
              </tr>
            }
          </tbody>
        </bba-table>
      }
    </bba-banner>
  `,
  styles: `
    .lead {
      margin: 0 0 var(--space-2);
    }
  `
})
export class BelowCostNotice {
  readonly rows = input.required<readonly BelowCostRow[]>();

  protected money(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }
}
