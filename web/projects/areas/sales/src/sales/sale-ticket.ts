import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { SaleResponse } from '@bba/api';
import { formatDate, formatInstant, formatMoney, formatQuantity } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';

/** Who issues the sale, for the ticket's heading: the company's legal name and NIT (UC-ORG-001), the name in the system when unread. */
export interface TicketIssuer {
  name: string;
  nit: string | null;
}

/**
 * The sale's ticket (slice 15b stage 6, D9; V231's `FacturaTienda`): what paper shows when "Imprimir ticket" prints the sale's page
 * through the browser, as the quotes print (patterns.md, "Print"). Print only: the company, the branch, the DTE (series, number,
 * authorisation, certification), the sale's number, date, cash session and who attended, the receiver, the lines, the totals and how
 * it was paid (Caja with the cash tendered and the change, card or transfer with its reference, a mixed payment's two parts, or credit
 * with its due date). From the sale's own answer (UC-SAL-002): no figure of its own.
 */
@Component({
  selector: 'bba-sale-ticket',
  imports: [TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let s = sale();
    <section class="print-only ticket" data-testid="sale-ticket" [attr.aria-label]="'sales.ticket.title' | translate">
      <header class="head">
        <p class="company">{{ issuer().name }}</p>
        @if (issuer().nit; as nit) {
          <p>{{ 'sales.ticket.nit' | translate: { nit: nit } }}</p>
        }
        <p>{{ 'sales.ticket.branch' | translate: { code: s.branch.code, name: s.branch.name } }}</p>
      </header>

      <p class="document">{{ 'sales.ticket.title' | translate }}</p>
      @if (s.status === 'ANULADA') {
        <p class="mark" data-testid="ticket-voided">{{ 'sales.ticket.voided' | translate }}</p>
      }
      <dl class="facts">
        @if (s.fel.series && s.fel.number) {
          <div>
            <dt>{{ 'sales.ticket.dte' | translate }}</dt>
            <dd data-testid="ticket-dte">{{ 'sales.ticket.seriesNumber' | translate: { series: s.fel.series, number: s.fel.number } }}</dd>
          </div>
          <div>
            <dt>{{ 'sales.ticket.authorization' | translate }}</dt>
            <dd class="mono small">{{ s.fel.uuid ?? '—' }}</dd>
          </div>
          <div>
            <dt>{{ 'sales.ticket.certifiedAt' | translate }}</dt>
            <dd>{{ instant(s.fel.certifiedAt) }}</dd>
          </div>
        } @else {
          <div>
            <dt>{{ 'sales.ticket.dte' | translate }}</dt>
            <dd data-testid="ticket-dte">
              {{ (s.felStatus === 'RECHAZADO' ? 'sales.ticket.rejected' : 'sales.ticket.notCertified') | translate }}
            </dd>
          </div>
        }
        <div>
          <dt>{{ 'sales.ticket.sale' | translate }}</dt>
          <dd class="mono">{{ s.number }}</dd>
        </div>
        <div>
          <dt>{{ 'sales.ticket.date' | translate }}</dt>
          <dd>{{ date(s.saleDate) }}</dd>
        </div>
        @if (s.cashSession; as session) {
          <div>
            <dt>{{ 'sales.ticket.session' | translate }}</dt>
            <dd class="mono">{{ session.number }}</dd>
          </div>
        }
        <div>
          <dt>{{ 'sales.ticket.attended' | translate }}</dt>
          <dd>{{ s.issuedBy.name ?? '—' }}</dd>
        </div>
        <div>
          <dt>{{ 'sales.ticket.receiver' | translate }}</dt>
          <dd data-testid="ticket-receiver">
            {{ s.receiver.name }} · {{ s.receiver.idKind === 'CUI' ? 'CUI' : 'NIT' }} {{ s.receiver.nit }}
          </dd>
        </div>
      </dl>

      <table class="lines" data-testid="ticket-lines">
        <thead>
          <tr>
            <th scope="col" class="num">{{ 'sales.ticket.quantity' | translate }}</th>
            <th scope="col">{{ 'sales.ticket.description' | translate }}</th>
            <th scope="col" class="num">{{ 'sales.ticket.amount' | translate }}</th>
          </tr>
        </thead>
        <tbody>
          @for (line of s.lines ?? []; track line.lineNo) {
            <tr>
              <td class="num">{{ quantity(line.quantity) }}</td>
              <td>
                {{ line.product?.name ?? line.fixedAsset?.description ?? line.description ?? '' }}
                <span class="small">{{ 'sales.ticket.unitPrice' | translate: { price: money(line.unitPrice) } }}</span>
              </td>
              <td class="num">{{ money(line.amount) }}</td>
            </tr>
          }
        </tbody>
      </table>

      <dl class="totals" data-testid="ticket-totals">
        <div>
          <dt>{{ 'sales.totals.subtotal' | translate }}</dt>
          <dd>Q {{ money(s.subtotal) }}</dd>
        </div>
        @if (s.discount > 0) {
          <div>
            <dt>{{ 'sales.totals.discount' | translate }}</dt>
            <dd>Q {{ money(s.discount) }}</dd>
          </div>
        }
        @if (s.advanceApplied > 0) {
          <div>
            <dt>{{ 'sales.totals.advanceApplied' | translate }}</dt>
            <dd>− Q {{ money(s.advanceApplied) }}</dd>
          </div>
        }
        <div>
          <dt>{{ (s.vatExempt ? 'sales.totals.vatExempt' : 'sales.totals.vat') | translate: { rate: rate(s.vatRate) } }}</dt>
          <dd>Q {{ money(s.vat) }}</dd>
        </div>
        <div class="grand">
          <dt>{{ 'sales.totals.total' | translate }}</dt>
          <dd data-testid="ticket-total">Q {{ money(s.total) }}</dd>
        </div>
      </dl>

      <dl class="facts payment" data-testid="ticket-payment">
        @if (s.receivedIn; as received) {
          <div>
            <dt>{{ 'sales.ticket.paidBy' | translate }}</dt>
            <dd>{{ 'sales.receivedIn.' + received.kind | translate }}</dd>
          </div>
          @if (received.cashAmount !== null && received.cashAmount !== undefined) {
            <div>
              <dt>{{ 'sales.sale.cashPart' | translate }}</dt>
              <dd>Q {{ money(received.cashAmount) }}</dd>
            </div>
            <div>
              <dt>{{ 'sales.sale.cardPart' | translate }}</dt>
              <dd>Q {{ money(received.cardAmount ?? 0) }}</dd>
            </div>
          }
        } @else {
          <div>
            <dt>{{ 'sales.ticket.paidBy' | translate }}</dt>
            <dd>{{ 'sales.ticket.credit' | translate: { date: date(s.dueDate) } }}</dd>
          </div>
        }
        @if (s.cashTendered !== null && s.cashTendered !== undefined) {
          <div>
            <dt>{{ 'sales.sale.cashTendered' | translate }}</dt>
            <dd>Q {{ money(s.cashTendered) }}</dd>
          </div>
          <div>
            <dt>{{ 'sales.sale.change' | translate }}</dt>
            <dd>Q {{ money(s.change ?? 0) }}</dd>
          </div>
        }
        @if (s.paymentReference) {
          <div>
            <dt>{{ 'sales.sale.paymentReference' | translate }}</dt>
            <dd class="mono" data-testid="ticket-reference">{{ s.paymentReference }}</dd>
          </div>
        }
      </dl>

      <p class="thanks">{{ 'sales.ticket.thanks' | translate }}</p>
    </section>
  `,
  styles: `
    .ticket {
      max-width: 28rem;
      margin: 0 auto;
      color: var(--text-primary);
    }
    p {
      margin: 0;
    }
    .head {
      text-align: center;
      margin-bottom: var(--space-3);
    }
    .company,
    .document {
      font-weight: var(--font-weight-semibold);
    }
    .document,
    .mark,
    .thanks {
      text-align: center;
    }
    .mark {
      font-weight: var(--font-weight-semibold);
      margin-top: var(--space-1);
    }
    .facts,
    .totals {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      gap: var(--space-1) var(--space-3);
      margin: var(--space-3) 0;
    }
    .facts div,
    .totals div {
      display: contents;
    }
    dt {
      color: var(--text-secondary);
    }
    dd {
      margin: 0;
      text-align: right;
      overflow-wrap: anywhere;
    }
    .lines {
      width: 100%;
      border-collapse: collapse;
      border-top: 1px solid var(--text-primary);
      border-bottom: 1px solid var(--text-primary);
    }
    .lines th,
    .lines td {
      padding: var(--space-1) var(--space-1);
      vertical-align: top;
      text-align: left;
    }
    .lines .num {
      text-align: right;
      white-space: nowrap;
      font-variant-numeric: tabular-nums;
    }
    .small {
      display: block;
      font-size: var(--font-size-caption);
      color: var(--text-secondary);
    }
    .totals dd {
      font-variant-numeric: tabular-nums;
    }
    .totals .grand dt,
    .totals .grand dd {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      border-top: 2px solid var(--text-primary);
      padding-top: var(--space-1);
    }
    .thanks {
      margin-top: var(--space-3);
    }
  `
})
export class SaleTicketComponent {
  readonly sale = input.required<SaleResponse>();
  readonly issuer = input.required<TicketIssuer>();

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected date(iso: string | null | undefined): string {
    return iso ? formatDate(iso) : '—';
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  /** Basis points as the sale's page shows them (UC-SAL-002). */
  protected rate(bp: number): string {
    return formatQuantity(bp * 10);
  }
}
