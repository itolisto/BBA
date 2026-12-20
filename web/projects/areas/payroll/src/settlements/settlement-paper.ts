import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import type { SettlementDraftResponse, SettlementLineResponse } from '@bba/api';
import { BannerComponent, formatDate, formatMoney, formatQuantity, todayInGuatemala } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { computationErrorText, totalLabelKey } from './settlements-rules';

/**
 * The finiquito's paper (UC-PRL-037; V338's "Proyecto de finiquito laboral", ASTRA338 L39008-39014): the employee, the file's reference,
 * the table of concepts (base or period, earned, paid, pending) exactly as the API computed it, the total (a subtotal while the
 * severance is pending), and, only on paper, the lines to complete at payment and the signatures. It says on its face that it is a
 * draft that posts and pays nothing, and it carries no figure the answer does not (BR-PRL-082). A draft that no longer computes shows
 * why and no table. Printing is the browser's (`.no-print` and `.print-only`, the print layout of `@bba/ui`).
 */
@Component({
  selector: 'bba-settlement-paper',
  imports: [BannerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <article class="paper" data-testid="settlement-paper">
      <header class="print-only" data-testid="print-head">
        <p class="company">{{ company() }}</p>
      </header>
      <h2 class="title" data-testid="paper-title">{{ 'payroll.settlements.paper.title' | translate }}</h2>
      <p class="draft" data-testid="paper-draft">{{ 'payroll.settlements.paper.draft' | translate }}</p>
      <p data-testid="paper-employee">
        <span class="mono">{{ draft().employeeCode }}</span> · {{ draft().employeeName }}
      </p>
      <p class="text-secondary" data-testid="paper-dates">
        {{
          'payroll.settlements.paper.dates'
            | translate
              : {
                  hire: date(draft().hireDate),
                  last: date(draft().lastDay),
                  cause: 'payroll.settlements.cause.' + draft().cause | translate
                }
        }}
        · {{ 'payroll.settlements.paper.on' | translate: { date: today } }}
      </p>
      <p class="text-secondary" data-testid="paper-basis">{{ 'payroll.settlements.paper.basis' | translate: { basis: draft().basis } }}</p>

      @if (draft().computationError; as error) {
        <bba-banner tone="danger" data-testid="paper-error">
          {{ errorText(error).key | translate: errorParams(error) }}
        </bba-banner>
      } @else if (draft().computation; as computation) {
        @if (computation.needsReview) {
          <bba-banner tone="warning" data-testid="paper-review">{{ 'payroll.settlements.paper.review' | translate }}</bba-banner>
        }
        <table class="lines" data-testid="paper-table">
          <caption class="sr-only">
            {{
              'payroll.settlements.paper.title' | translate
            }}
          </caption>
          <thead>
            <tr>
              <th scope="col">{{ 'payroll.settlements.columns.concept' | translate }}</th>
              <th scope="col">{{ 'payroll.settlements.columns.detail' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.settlements.columns.earned' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.settlements.columns.paid' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.settlements.columns.pending' | translate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (line of computation.lines; track line.concept) {
              <tr data-testid="paper-line" [attr.data-concept]="line.concept">
                <th scope="row">{{ 'payroll.settlements.concepts.' + line.concept | translate }}</th>
                @let d = detail(line);
                <td class="text-secondary" data-testid="line-detail">{{ d.key | translate: d.params }}</td>
                <td class="num" data-testid="line-earned">{{ money(line.earned) }}</td>
                <td class="num" data-testid="line-paid">{{ money(line.paid) }}</td>
                <td class="num" data-testid="line-pending" [class.negative]="line.pending < 0">{{ money(line.pending) }}</td>
              </tr>
            }
          </tbody>
          <tfoot>
            <tr>
              <th scope="row" colspan="4" data-testid="paper-total-label">{{ totalLabel(computation.subtotal) | translate }}</th>
              <td class="num total" data-testid="paper-total" [class.negative]="computation.total < 0">{{ money(computation.total) }}</td>
            </tr>
          </tfoot>
        </table>
        @if (computation.severanceCashPaid + computation.severancePaidOutside > 0) {
          <p class="text-secondary" data-testid="paper-severance-paid">
            {{
              'payroll.settlements.paper.severancePaid'
                | translate: { cash: money(computation.severanceCashPaid), outside: money(computation.severancePaidOutside) }
            }}
          </p>
        }
        <p class="text-secondary">{{ 'payroll.settlements.paper.benefitsOnly' | translate }}</p>

        <div class="print-only sign" data-testid="paper-sign">
          <p>{{ 'payroll.settlements.paper.atPayment' | translate }}</p>
          <p>{{ 'payroll.settlements.paper.blanks' | translate }}</p>
          <div class="signatures">
            <span>{{ 'payroll.settlements.paper.workerSignature' | translate }}</span>
            <span>{{ 'payroll.settlements.paper.employerSignature' | translate }}</span>
          </div>
          <p>{{ 'payroll.settlements.paper.notary' | translate }}</p>
        </div>
      }
    </article>
  `,
  styles: `
    :host {
      display: block;
    }
    .paper {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    p {
      margin: 0;
    }
    .company {
      font-weight: var(--font-weight-semibold);
      text-align: center;
    }
    .title {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .draft {
      font-weight: var(--font-weight-semibold);
    }
    .lines {
      width: 100%;
      border-collapse: collapse;
    }
    .lines th,
    .lines td {
      padding: var(--space-2);
      text-align: start;
      border-bottom: 1px solid var(--border);
      vertical-align: top;
    }
    .lines thead th {
      color: var(--text-secondary);
      font-weight: var(--font-weight-semibold);
    }
    .lines .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .total {
      font-weight: var(--font-weight-semibold);
    }
    .negative {
      color: var(--danger);
    }
    // No display rule here: .print-only hides the block on screen and the print layout shows it (a rule here would win over it).
    .sign > * + * {
      margin-top: var(--space-3);
    }
    .signatures {
      display: flex;
      gap: var(--space-8);
      margin-top: var(--space-8);
    }
    .signatures span {
      flex: 1;
      padding-top: var(--space-2);
      border-top: 1px solid var(--text-primary);
    }
    @media print {
      .paper {
        border: 0;
        padding: 0;
      }
    }
  `
})
export class SettlementPaper {
  readonly draft = input.required<SettlementDraftResponse>();
  /** The company's name, for the heading of the sheet. */
  readonly company = input('');

  private readonly translate = inject(TranslateService);
  protected readonly today = formatDate(todayInGuatemala());

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected totalLabel(subtotal: boolean): string {
    return totalLabelKey(subtotal);
  }

  protected errorText(error: NonNullable<SettlementDraftResponse['computationError']>): { key: string } {
    return computationErrorText(error);
  }

  protected errorParams(error: NonNullable<SettlementDraftResponse['computationError']>): Record<string, string> {
    return error.concept ? { concept: this.translate.instant(`payroll.settlements.concepts.${error.concept}`) as string } : {};
  }

  /** What a line says of its base or period: the cycle and the days counted of it, the pending days, the service and the monthly base. */
  protected detail(line: SettlementLineResponse): { key: string; params: Record<string, string | number> } {
    const params: Record<string, string | number> = {
      from: formatDate(line.periodStart),
      to: formatDate(line.periodEnd),
      days: line.days,
      cycleDays: line.cycleDays,
      base: line.base == null ? '' : formatMoney(line.base),
      quantity: formatQuantity(line.quantity ?? 0),
      years: line.years ?? 0
    };
    if (line.concept === 'INDEMNIZACION' && line.base == null) {
      return { key: `payroll.settlements.detail.INDEMNIZACION_${this.draft().severanceDecision}`, params };
    }
    return { key: `payroll.settlements.detail.${line.concept}`, params };
  }
}
