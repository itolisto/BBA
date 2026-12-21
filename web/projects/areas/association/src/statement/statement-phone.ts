import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { StatementResponse } from '@bba/api';
import { StatusTagComponent, formatAmount, formatDate } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { bpsToPercent } from '../members/member-rules';

/**
 * The statement at the width of a phone, 430 px (V338's "Consulta móvil del socio", UC-ASO-083, BR-ASO-034): the same data as the
 * statement's page, in cards instead of tables. It is a read-only rendering that staff make; there is no member sign-in and no
 * link sent to a member, so nothing here leaves the screen but through the statement's own print and copy.
 */
@Component({
  selector: 'bba-statement-phone',
  imports: [StatusTagComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let s = statement();
    <article class="phone" data-testid="phone-statement">
      <header class="bar">
        <p class="association">{{ s.association }}</p>
        <p class="who" data-testid="phone-member">{{ s.member.name }}</p>
        <p class="meta text-secondary">
          <span class="mono">{{ s.member.number }}</span> ·
          {{ 'association.statement.asOf' | translate: { date: day(s.asOf) } }}
        </p>
      </header>

      <section class="block" [attr.aria-label]="'association.statement.totals.title' | translate">
        <dl class="tiles" data-testid="phone-totals">
          <div class="tile">
            <dt class="text-caption">{{ 'association.statement.totals.savingsTotal' | translate }}</dt>
            <dd class="mono" data-testid="phone-savings-total">{{ money(s.totals.savingsTotal) }}</dd>
          </div>
          <div class="tile">
            <dt class="text-caption">{{ 'association.statement.totals.loanBalance' | translate }}</dt>
            <dd class="mono" data-testid="phone-loan-balance">{{ money(s.totals.loanBalance) }}</dd>
          </div>
          <div class="tile">
            <dt class="text-caption">{{ 'association.statement.totals.arrears' | translate }}</dt>
            <dd class="mono" data-testid="phone-arrears">{{ money(s.totals.arrears) }}</dd>
          </div>
        </dl>
      </section>

      <section class="block" [attr.aria-label]="'association.statement.savings.title' | translate">
        <h2 class="heading">{{ 'association.statement.savings.title' | translate }}</h2>
        <dl class="facts">
          <div>
            <dt class="text-caption">{{ 'association.statement.savings.ordinary' | translate }}</dt>
            <dd class="mono">{{ money(s.savings.balances.ordinary) }}</dd>
          </div>
          <div>
            <dt class="text-caption">{{ 'association.statement.savings.extraordinary' | translate }}</dt>
            <dd class="mono">{{ money(s.savings.balances.extraordinary) }}</dd>
          </div>
          <div>
            <dt class="text-caption">{{ 'association.statement.savings.employer' | translate }}</dt>
            <dd class="mono">{{ money(s.savings.balances.employer) }}</dd>
          </div>
        </dl>
        @if (s.savings.items.length === 0) {
          <p class="text-secondary">{{ 'association.statement.savings.empty' | translate }}</p>
        } @else {
          <ul class="cards" data-testid="phone-savings">
            @for (row of s.savings.items; track row.number) {
              <li class="card" [attr.data-number]="row.number">
                <span class="line">
                  <span class="mono">{{ row.number }}</span>
                  <span class="text-secondary">{{ day(row.date) }}</span>
                </span>
                <span class="line">
                  <span>{{ 'association.savings.kind.' + row.kind | translate }}</span>
                  <span class="mono">{{ money(row.ordinary + row.extraordinary + row.employer) }}</span>
                </span>
                <span class="line text-secondary">
                  <span>{{ 'association.statement.savings.balance' | translate }}</span>
                  <span class="mono">{{ money(row.balance.total) }}</span>
                </span>
              </li>
            }
          </ul>
        }
      </section>

      <section class="block" [attr.aria-label]="'association.statement.loans.title' | translate">
        <h2 class="heading">{{ 'association.statement.loans.title' | translate }}</h2>
        @if (s.loans.length === 0) {
          <p class="text-secondary">{{ 'association.statement.loans.empty' | translate }}</p>
        }
        @for (loan of s.loans; track loan.id) {
          <article class="loan" data-testid="phone-loan" [attr.data-loan]="loan.loanNumber">
            <p class="line">
              <span class="mono">{{ loan.loanNumber }}</span>
              <bba-status-tag
                [tone]="loan.status === 'PAGADO' ? 'success' : 'info'"
                [label]="'association.requests.status.' + loan.status | translate"
              />
            </p>
            <p class="text-secondary">
              {{ 'association.simulator.product.' + loan.product | translate }} · {{ money(loan.amount) }} · {{ pct(loan.rateBps) }} %
            </p>
            <dl class="facts">
              <div>
                <dt class="text-caption">{{ 'association.statement.loans.balance' | translate }}</dt>
                <dd class="mono">{{ money(loan.standing.balance) }}</dd>
              </div>
              <div>
                <dt class="text-caption">{{ 'association.statement.loans.arrears' | translate }}</dt>
                <dd class="mono">{{ money(loan.standing.arrears) }}</dd>
              </div>
            </dl>
            @if (loan.nextInstalments[0]; as next) {
              <p class="line" data-testid="phone-next">
                <span>{{ 'association.statement.phone.nextInstalment' | translate: { number: next.number, date: day(next.dueOn) } }}</span>
                <span class="mono">{{ money(next.payment) }}</span>
              </p>
            }
            @if (loan.payments.length > 0) {
              <ul class="cards" data-testid="phone-payments">
                @for (row of loan.payments; track row.number) {
                  <li class="card" [attr.data-number]="row.number">
                    <span class="line">
                      <span class="mono">{{ row.number }}</span>
                      <span class="text-secondary">{{ day(row.paidOn) }}</span>
                    </span>
                    <span class="line">
                      <span>{{ 'association.collections.payment.kinds.' + row.kind | translate }}</span>
                      <span class="mono">{{ money(row.amount) }}</span>
                    </span>
                  </li>
                }
              </ul>
            }
          </article>
        }
      </section>

      <footer class="foot text-secondary">{{ 'association.statement.footer' | translate }}</footer>
    </article>
  `,
  styles: `
    :host {
      display: block;
    }
    // The phone's width: 430 px (ASOC338's mobile rule), the only fixed width of the page.
    .phone {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      box-sizing: border-box;
      width: 100%;
      max-width: 26.875rem;
      margin-inline: auto;
      padding: var(--space-4);
      background: var(--bg-surface);
      border: 1px solid var(--border-strong);
      border-radius: var(--radius-card);
      box-shadow: var(--shadow-card);
    }
    p,
    h2,
    dl,
    dd {
      margin: 0;
    }
    .bar {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      padding-bottom: var(--space-3);
      border-bottom: 1px solid var(--border);
    }
    .association {
      color: var(--text-secondary);
      font-size: var(--font-size-caption);
    }
    .who {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .block {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .heading {
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .tiles {
      display: grid;
      grid-template-columns: 1fr;
      gap: var(--space-2);
    }
    .tile,
    .card,
    .loan {
      padding: var(--space-3);
      border: 1px solid var(--border);
      border-radius: var(--radius-md);
    }
    .tile dd {
      font-size: var(--font-size-heading);
      font-weight: var(--font-weight-semibold);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(7rem, 1fr));
      gap: var(--space-2);
    }
    .cards {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .card {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .loan {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .line {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
    }
    .foot {
      font-size: var(--font-size-caption);
    }
  `
})
export class StatementPhone {
  readonly statement = input.required<StatementResponse>();

  protected money(cents: number): string {
    return formatAmount(cents);
  }
  protected day(iso: string): string {
    return formatDate(iso);
  }
  protected pct(bps: number): string {
    return bpsToPercent(bps);
  }
}
