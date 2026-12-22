import { OriginNav } from '@bba/core';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { ByLineTable } from '@bba/api';
import { StatusTagComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { type BoardPeriod, periodUrl } from './board-period';
import { marginText } from './figures';

/**
 * The table by business line (UC-REP-018's matrix cut to five columns, BR-REP-023) the four boards share: "Actividad por línea de
 * negocio" on the Panel, "Resumen por línea de negocio" on "Inicio ejecutivo", "Desempeño por línea de negocio" on the Junta,
 * "Rentabilidad por línea de negocio" on Gerencia (V231 `rowsByLine` L28853-28856). Each line's name opens the matrix of the same
 * period filtered to it (`?linea=`); "Sin línea asignada" has no line to filter to and is plain text. The footer is "Total".
 */
@Component({
  selector: 'bba-business-line-table',
  imports: [TableComponent, RouterLink, StatusTagComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-table [stickyFirstColumn]="true" data-testid="by-line" [label]="label()">
      <thead>
        <tr>
          <th scope="col" class="line">{{ 'reporting.byLine.line' | translate }}</th>
          <th scope="col" class="num">{{ 'reporting.figures.netSales' | translate }}</th>
          <th scope="col" class="num">{{ 'reporting.figures.costOfSales' | translate }}</th>
          <th scope="col" class="num">{{ 'reporting.byLine.operatingExpenses' | translate }}</th>
          <th scope="col" class="num">{{ 'reporting.figures.operatingResult' | translate }}</th>
          <th scope="col" class="num">{{ 'reporting.byLine.margin' | translate }}</th>
        </tr>
      </thead>
      <tbody>
        @for (row of table().rows; track row.line?.id ?? 'unassigned') {
          <tr [attr.data-line]="row.line?.code ?? 'unassigned'">
            <th scope="row" class="line">
              @if (row.line; as line) {
                <a class="link" data-testid="line-link" [state]="origin.from()" [routerLink]="matrix" [queryParams]="linkQuery(line.id)"
                  ><span class="mono code">{{ line.code }}</span
                  >{{ line.name }}</a
                >
                @if (!line.active) {
                  <bba-status-tag class="tag" tone="neutral" [label]="'reporting.board.inactive' | translate" />
                }
              } @else {
                <span class="unassigned">{{ 'reporting.byLine.unassigned' | translate }}</span>
              }
            </th>
            <td class="num cell-nowrap" data-testid="row-net-sales">{{ money(row.netSales) }}</td>
            <td class="num cell-nowrap">{{ money(row.costOfSales) }}</td>
            <td class="num cell-nowrap">{{ money(row.operatingExpenses) }}</td>
            <td class="num cell-nowrap" [class.negative]="row.operatingResult < 0">{{ money(row.operatingResult) }}</td>
            <td class="num cell-nowrap">{{ margin(row.operatingMarginBp) }}</td>
          </tr>
        }
      </tbody>
      <tfoot>
        <tr class="footer" data-testid="by-line-total">
          <th scope="row">{{ 'reporting.byLine.total' | translate }}</th>
          <td class="num cell-nowrap" data-testid="total-net-sales">{{ money(table().total.netSales) }}</td>
          <td class="num cell-nowrap">{{ money(table().total.costOfSales) }}</td>
          <td class="num cell-nowrap">{{ money(table().total.operatingExpenses) }}</td>
          <td class="num cell-nowrap">{{ money(table().total.operatingResult) }}</td>
          <td class="num cell-nowrap">{{ margin(table().total.operatingMarginBp) }}</td>
        </tr>
      </tfoot>
    </bba-table>
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    .line {
      min-width: 12rem;
    }
    tbody .line {
      font-weight: var(--font-weight-regular);
    }
    .code {
      margin-right: var(--space-2);
      color: var(--text-secondary);
    }
    .unassigned {
      font-style: italic;
    }
    .tag {
      display: inline-block;
      margin-left: var(--space-2);
    }
    .negative {
      color: var(--danger);
    }
    a {
      color: var(--text-primary);
    }
    .footer th,
    .footer td {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      background: var(--bg-sunken);
      border-top: 2px solid var(--text-primary);
    }
    @media print {
      a {
        text-decoration: none;
      }
    }
  `
})
export class BusinessLineTableComponent {
  protected readonly origin = inject(OriginNav);
  readonly table = input.required<ByLineTable>();
  readonly period = input.required<BoardPeriod>();
  /** The section's heading, which names the table for assistive technology. */
  readonly label = input.required<string>();

  protected readonly matrix = '/tableros/lineas-de-negocio';
  private readonly query = computed(() => periodUrl(this.period()));
  protected readonly money = formatMoney;
  protected readonly margin = marginText;

  protected linkQuery(lineId: string): Record<string, string> {
    return { ...this.query(), linea: lineId };
  }
}
