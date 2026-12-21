import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import type { StatementResponse } from '@bba/api';
import { KeyValueComponent, type KeyValueItem, StatusTagComponent, TableComponent, formatAmount, formatDate } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { bpsToPercent } from '../members/member-rules';

/**
 * The member's statement as at a date (UC-ASO-083, BR-ASO-030), rendered from the API's answer alone and laid out as a page that
 * prints (BR-ASO-034: staff make it; there is no member sign-in): the member's block, the totals, the savings with their running
 * balances and each loan with its terms, payments, what is owed and the instalments to come. "Imprimir / PDF" is the browser's print
 * (ADR-0024). The texts are the web's; the API sends codes and data.
 */
@Component({
  selector: 'bba-statement-view',
  imports: [KeyValueComponent, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let s = statement();
    <article class="paper" data-testid="statement">
      <header class="head">
        <h2 class="doc-title">{{ 'association.statement.document' | translate }}</h2>
        <p class="text-secondary" data-testid="statement-asof">
          {{ s.association }} · {{ 'association.statement.asOf' | translate: { date: day(s.asOf) } }}
        </p>
      </header>

      <bba-key-value data-testid="statement-member" [items]="memberItems()" />

      <section [attr.aria-label]="'association.statement.totals.title' | translate">
        <h3 class="section">{{ 'association.statement.totals.title' | translate }}</h3>
        <bba-key-value data-testid="statement-totals" [items]="totalItems()" />
      </section>

      <section [attr.aria-label]="'association.statement.savings.title' | translate">
        <h3 class="section">{{ 'association.statement.savings.title' | translate }}</h3>
        <bba-key-value data-testid="statement-balances" [items]="balanceItems()" />
        @if (s.savings.items.length === 0) {
          <p class="text-secondary" data-testid="savings-empty">{{ 'association.statement.savings.empty' | translate }}</p>
        } @else {
          <bba-table data-testid="savings-items" [label]="'association.statement.savings.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'association.statement.savings.number' | translate }}</th>
                <th scope="col">{{ 'association.statement.savings.date' | translate }}</th>
                <th scope="col">{{ 'association.statement.savings.kind' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.statement.savings.reference' | translate }}</th>
                <th scope="col" class="num">{{ 'association.statement.savings.ordinary' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'association.statement.savings.extraordinary' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'association.statement.savings.employer' | translate }}</th>
                <th scope="col" class="num">{{ 'association.statement.savings.balance' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of s.savings.items; track row.number) {
                <tr [attr.data-number]="row.number">
                  <th scope="row" class="mono cell-nowrap">{{ row.number }}</th>
                  <td class="cell-nowrap">{{ day(row.date) }}</td>
                  <td>{{ 'association.savings.kind.' + row.kind | translate }}</td>
                  <td class="mono hide-sm">{{ row.reference }}</td>
                  <td class="num cell-nowrap">{{ money(row.ordinary) }}</td>
                  <td class="num cell-nowrap hide-sm">{{ money(row.extraordinary) }}</td>
                  <td class="num cell-nowrap hide-sm">{{ money(row.employer) }}</td>
                  <td class="num cell-nowrap">{{ money(row.balance.total) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>
        }
      </section>

      <section [attr.aria-label]="'association.statement.loans.title' | translate">
        <h3 class="section">{{ 'association.statement.loans.title' | translate }}</h3>
        @if (s.loans.length === 0) {
          <p class="text-secondary" data-testid="loans-empty">{{ 'association.statement.loans.empty' | translate }}</p>
        }
        @for (loan of s.loans; track loan.id) {
          <article class="loan" data-testid="statement-loan" [attr.data-loan]="loan.loanNumber">
            <h4 class="loan-title">
              <span class="mono">{{ loan.loanNumber }}</span>
              {{ 'association.simulator.product.' + loan.product | translate }}
              <bba-status-tag
                [tone]="loan.status === 'PAGADO' ? 'success' : 'info'"
                [label]="'association.requests.status.' + loan.status | translate"
              />
            </h4>
            <bba-key-value [items]="loanItems(loan)" />

            @if (loan.owed.length > 0) {
              <h5 class="subsection">{{ 'association.statement.loans.owed' | translate }}</h5>
              <bba-table data-testid="loan-owed" [label]="'association.statement.loans.owed' | translate">
                <thead>
                  <tr>
                    <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                    <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.capital' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.interest' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of loan.owed; track row.instalment) {
                    <tr>
                      <th scope="row" class="num">{{ row.instalment }}</th>
                      <td class="cell-nowrap">{{ day(row.dueOn) }}</td>
                      <td class="num cell-nowrap">{{ money(row.capital) }}</td>
                      <td class="num cell-nowrap">{{ money(row.interest) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }

            <h5 class="subsection">{{ 'association.statement.loans.payments' | translate }}</h5>
            @if (loan.payments.length === 0) {
              <p class="text-secondary">{{ 'association.statement.loans.noPayments' | translate }}</p>
            } @else {
              <bba-table data-testid="loan-payments" [label]="'association.statement.loans.payments' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.statement.savings.number' | translate }}</th>
                    <th scope="col">{{ 'association.statement.loans.paidOn' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'association.statement.loans.kind' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.statement.loans.amount' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.interest' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.capital' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.statement.loans.balanceAfter' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of loan.payments; track row.number) {
                    <tr [attr.data-number]="row.number">
                      <th scope="row" class="mono cell-nowrap">{{ row.number }}</th>
                      <td class="cell-nowrap">{{ day(row.paidOn) }}</td>
                      <td class="hide-sm">{{ 'association.collections.payment.kinds.' + row.kind | translate }}</td>
                      <td class="num cell-nowrap">{{ money(row.amount) }}</td>
                      <td class="num cell-nowrap hide-sm">{{ money(row.interest) }}</td>
                      <td class="num cell-nowrap hide-sm">{{ money(row.capital) }}</td>
                      <td class="num cell-nowrap">{{ money(row.balanceAfter) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }

            <h5 class="subsection">
              {{ 'association.statement.loans.next' | translate }}
              <span class="text-secondary">{{ 'association.statement.loans.planSource.' + loan.planSource | translate }}</span>
            </h5>
            @if (loan.nextInstalments.length === 0) {
              <p class="text-secondary">{{ 'association.statement.loans.noNext' | translate }}</p>
            } @else {
              <bba-table data-testid="loan-next" [label]="'association.statement.loans.next' | translate">
                <thead>
                  <tr>
                    <th scope="col" class="num">{{ 'association.simulator.plan.number' | translate }}</th>
                    <th scope="col">{{ 'association.simulator.plan.dueOn' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.payment' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.interest' | translate }}</th>
                    <th scope="col" class="num hide-sm">{{ 'association.simulator.plan.capital' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.simulator.plan.closing' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of loan.nextInstalments; track row.number) {
                    <tr [attr.data-number]="row.number">
                      <th scope="row" class="num">{{ row.number }}</th>
                      <td class="cell-nowrap">{{ day(row.dueOn) }}</td>
                      <td class="num cell-nowrap">{{ money(row.payment) }}</td>
                      <td class="num cell-nowrap hide-sm">{{ money(row.interest) }}</td>
                      <td class="num cell-nowrap hide-sm">{{ money(row.capital) }}</td>
                      <td class="num cell-nowrap">{{ money(row.closing) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </article>
        }
      </section>

      <footer class="foot text-secondary">{{ 'association.statement.footer' | translate }}</footer>
    </article>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .paper {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      padding: var(--space-5);
      background: var(--bg-surface);
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
    }
    .paper p,
    .paper h2,
    .paper h3,
    .paper h4,
    .paper h5 {
      margin: 0;
    }
    .head {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .doc-title,
    .section {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .section {
      margin-bottom: var(--space-2);
    }
    .loan {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin-top: var(--space-3);
      padding: var(--space-4);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
      break-inside: avoid-page;
    }
    .loan-title {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .subsection {
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .foot {
      font-size: var(--font-size-caption);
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
    @media print {
      .paper {
        border: none;
        padding: 0;
      }
      .hide-sm {
        display: table-cell;
      }
    }
  `
})
export class StatementView {
  readonly statement = input.required<StatementResponse>();
  private readonly translate = inject(TranslateService);

  protected readonly memberItems = computed<KeyValueItem[]>(() => {
    const member = this.statement().member;
    const t = (key: string) => this.translate.instant(`association.statement.member.${key}`) as string;
    return [
      { label: t('name'), value: member.name },
      { label: t('number'), value: member.number, mono: true },
      { label: t('employerCode'), value: member.employerCode, mono: true },
      { label: t('position'), value: member.position ?? null },
      { label: t('area'), value: member.area ?? null },
      { label: t('status'), value: this.translate.instant(`association.members.status.${member.status}`) as string },
      { label: t('affiliatedOn'), value: member.affiliatedOn ? formatDate(member.affiliatedOn) : null },
      { label: t('leftOn'), value: member.leftOn ? formatDate(member.leftOn) : null }
    ];
  });
  protected readonly totalItems = computed<KeyValueItem[]>(() => {
    const totals = this.statement().totals;
    const t = (key: string) => this.translate.instant(`association.statement.totals.${key}`) as string;
    return [
      { label: t('savingsOwn'), value: formatAmount(totals.savingsOwn) },
      { label: t('savingsTotal'), value: formatAmount(totals.savingsTotal) },
      { label: t('loanBalance'), value: formatAmount(totals.loanBalance) },
      { label: t('interestDue'), value: formatAmount(totals.interestDue) },
      { label: t('arrears'), value: formatAmount(totals.arrears) }
    ];
  });
  protected readonly balanceItems = computed<KeyValueItem[]>(() => {
    const balances = this.statement().savings.balances;
    const t = (key: string) => this.translate.instant(`association.statement.savings.${key}`) as string;
    return [
      { label: t('ordinary'), value: formatAmount(balances.ordinary) },
      { label: t('extraordinary'), value: formatAmount(balances.extraordinary) },
      { label: t('employer'), value: formatAmount(balances.employer) },
      { label: t('own'), value: formatAmount(balances.own) },
      { label: t('total'), value: formatAmount(balances.total) }
    ];
  });

  protected loanItems(loan: StatementResponse['loans'][number]): KeyValueItem[] {
    const t = (key: string) => this.translate.instant(`association.statement.loans.${key}`) as string;
    return [
      { label: t('contract'), value: loan.contractNumber ?? null, mono: true },
      { label: t('method'), value: this.translate.instant(`association.simulator.method.${loan.method}`) as string },
      { label: t('amount'), value: formatAmount(loan.amount) },
      { label: t('rate'), value: `${bpsToPercent(loan.rateBps)} %` },
      { label: t('term'), value: loan.termMonths != null ? String(loan.termMonths) : null },
      { label: t('disbursement'), value: `${loan.disbursement.number} · ${formatDate(loan.disbursement.date)}`, mono: true },
      { label: t('maturity'), value: loan.maturityOn ? formatDate(loan.maturityOn) : null },
      { label: t('balance'), value: formatAmount(loan.standing.balance) },
      { label: t('interestDue'), value: formatAmount(loan.standing.interestDue) },
      { label: t('arrears'), value: formatAmount(loan.standing.arrears) }
    ];
  }

  protected money(cents: number): string {
    return formatAmount(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
}
