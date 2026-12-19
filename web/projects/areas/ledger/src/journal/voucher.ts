import { ChangeDetectionStrategy, Component, computed, input, viewChild } from '@angular/core';
import type { EntryResponse } from '@bba/api';
import { formatAmount, formatDate, formatInstant, formatMoney } from '@bba/ui';
import { PrintIssuerComponent } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { inject } from '@angular/core';

/**
 * The "Comprobante contable" (UC-JRN-003 A1, BR-JRN-023; V338's `receipts337`): the entry as it stands, printed through the browser
 * from the answer the page already holds, on letter landscape. Print only. It has no number or status of its own: the issuer's
 * legal name and NIT, then the entry's number and state ("ANULADA" when voided), its facts, its lines with their dimensions, the
 * totals, and the foot with who recorded it, when, and the difference of the lines (always zero: BR-JRN-001).
 */
@Component({
  selector: 'bba-entry-voucher',
  imports: [PrintIssuerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let e = entry();
    <section class="print-only voucher" data-testid="voucher" [attr.aria-label]="'ledger.voucher.title' | translate">
      <header class="head">
        <bba-print-issuer />
        <p class="document">{{ 'ledger.voucher.title' | translate }}</p>
        <p class="number" data-testid="voucher-number">
          <span class="mono">{{ e.number }}</span>
        </p>
        @if (e.status === 'VOIDED') {
          <p class="mark" data-testid="voucher-voided">{{ 'ledger.voucher.voided' | translate }}</p>
        }
      </header>

      <dl class="facts">
        <div>
          <dt>{{ 'ledger.voucher.date' | translate }}</dt>
          <dd>{{ date() }}</dd>
        </div>
        <div>
          <dt>{{ 'ledger.voucher.reference' | translate }}</dt>
          <dd>{{ e.origin === 'REVERSAL' ? '—' : (e.reference ?? '—') }}</dd>
        </div>
        <div>
          <dt>{{ 'ledger.voucher.branch' | translate }}</dt>
          <dd data-testid="voucher-branch">{{ branch() }}</dd>
        </div>
        <div>
          <dt>{{ 'ledger.voucher.origin' | translate }}</dt>
          <dd>{{ origin() }}</dd>
        </div>
        <div class="wide">
          <dt>{{ 'ledger.voucher.concept' | translate }}</dt>
          <dd>{{ e.concept ?? '—' }}</dd>
        </div>
        @if (partner(); as partner) {
          <div class="wide">
            <dt>{{ 'ledger.voucher.partner' | translate }}</dt>
            <dd>{{ partner }}</dd>
          </div>
        }
        @if (e.status === 'VOIDED') {
          <div class="wide" data-testid="voucher-void">
            <dt>{{ 'ledger.voucher.voidReason' | translate }}</dt>
            <dd>
              {{ e.voidReason ?? '—' }}
              @if (reversalNumber(); as number) {
                <span class="mono">· {{ 'ledger.voucher.reversal' | translate: { number } }}</span>
              }
            </dd>
          </div>
        }
        @if (e.origin === 'REVERSAL' && e.reference) {
          <div class="wide" data-testid="voucher-original">
            <dt>{{ 'ledger.voucher.reverses' | translate }}</dt>
            <dd class="mono">{{ e.reference }}</dd>
          </div>
        }
      </dl>

      <table class="lines" data-testid="voucher-lines">
        <thead>
          <tr>
            <th scope="col">{{ 'ledger.voucher.account' | translate }}</th>
            <th scope="col">{{ 'ledger.voucher.description' | translate }}</th>
            <th scope="col">{{ 'ledger.voucher.costCenter' | translate }}</th>
            <th scope="col">{{ 'ledger.voucher.businessLine' | translate }}</th>
            <th scope="col" class="num">{{ 'ledger.voucher.debit' | translate }}</th>
            <th scope="col" class="num">{{ 'ledger.voucher.credit' | translate }}</th>
          </tr>
        </thead>
        <tbody>
          @for (line of e.lines; track line.lineNo) {
            <tr>
              <td>
                <span class="mono">{{ line.account.code }}</span> {{ line.account.name }}
              </td>
              <td>{{ line.description ?? '' }}</td>
              <td>
                @if (line.costCenter; as value) {
                  <span class="mono">{{ value.code }}</span> {{ value.name }}
                }
              </td>
              <td>
                @if (line.businessLine; as value) {
                  <span class="mono">{{ value.code }}</span> {{ value.name }}
                }
                @if (line.project; as value) {
                  <span class="project"
                    >{{ 'ledger.voucher.project' | translate }} <span class="mono">{{ value.code }}</span> {{ value.name }}</span
                  >
                }
              </td>
              <td class="num">{{ line.debit ? money(line.debit) : '' }}</td>
              <td class="num">{{ line.credit ? money(line.credit) : '' }}</td>
            </tr>
          }
        </tbody>
        <tfoot>
          <tr class="totals" data-testid="voucher-totals">
            <th scope="row" colspan="4">{{ 'ledger.voucher.totals' | translate }}</th>
            <td class="num">{{ money(debits()) }}</td>
            <td class="num">{{ money(credits()) }}</td>
          </tr>
        </tfoot>
      </table>

      <dl class="foot">
        <div>
          <dt>{{ 'ledger.voucher.recordedBy' | translate }}</dt>
          <dd data-testid="voucher-recorded-by">{{ e.createdByName ?? '—' }}</dd>
        </div>
        <div>
          <dt>{{ 'ledger.voucher.recordedAt' | translate }}</dt>
          <dd>{{ recordedAt() }}</dd>
        </div>
        <div>
          <dt>{{ 'ledger.voucher.difference' | translate }}</dt>
          <dd data-testid="voucher-difference">{{ amount(debits() - credits()) }}</dd>
        </div>
      </dl>
    </section>
  `,
  styles: `
    .voucher {
      color: var(--text-primary);
    }
    p {
      margin: 0;
    }
    .head {
      text-align: center;
      margin-bottom: var(--space-3);
    }
    .document,
    .number {
      font-weight: var(--font-weight-semibold);
    }
    .mark {
      font-weight: var(--font-weight-semibold);
      margin-top: var(--space-1);
      letter-spacing: 0.1em;
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: var(--space-1) var(--space-3);
      margin: 0 0 var(--space-3);
    }
    .facts div {
      display: flex;
      flex-direction: column;
    }
    .facts .wide {
      grid-column: span 4;
    }
    dt {
      color: var(--text-secondary);
    }
    dd {
      margin: 0;
    }
    .lines {
      width: 100%;
      border-collapse: collapse;
    }
    .lines th,
    .lines td {
      padding: var(--space-1) var(--space-2);
      border-bottom: 1px solid var(--border);
      text-align: left;
      vertical-align: top;
    }
    .lines .num {
      text-align: right;
      white-space: nowrap;
    }
    .project {
      display: block;
      color: var(--text-secondary);
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
    }
    .foot {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--space-3);
      margin: var(--space-4) 0 0;
    }
  `
})
export class EntryVoucherComponent {
  readonly entry = input.required<EntryResponse>();
  /** The number of the reversal of a voided entry, read by the page (the entry's answer holds only its id). */
  readonly reversalNumber = input<string | null>(null);

  private readonly translate = inject(TranslateService);
  private readonly issuer = viewChild(PrintIssuerComponent);

  protected readonly date = computed(() => formatDate(this.entry().date));
  protected readonly debits = computed(() => this.entry().lines.reduce((sum, line) => sum + line.debit, 0));
  protected readonly credits = computed(() => this.entry().lines.reduce((sum, line) => sum + line.credit, 0));
  protected readonly recordedAt = computed(() => formatInstant(this.entry().createdAt));
  /** "Sucursal / Agencia": the one branch of the lines, "Varias" when they differ (V338), a dash when none carries one. */
  protected readonly branch = computed(() => {
    const branches = new Map(this.entry().lines.flatMap((line) => (line.branch ? [[line.branch.id, line.branch] as const] : [])));
    if (branches.size === 0) return '—';
    if (branches.size > 1) return this.translate.instant('ledger.voucher.several') as string;
    const only = [...branches.values()][0];
    return `${only.code} ${only.name}`;
  });
  protected readonly origin = computed(() => {
    const entry = this.entry();
    const t = (key: string): string => this.translate.instant(key) as string;
    const document = entry.document
      ? t(
          entry.document.type === 'SALE' && entry.document.purpose === 'COST'
            ? 'ledger.documentType.SALE_COST'
            : `ledger.documentType.${entry.document.type}`
        )
      : null;
    return [t(`ledger.entryOrigin.${entry.origin}`), document, t(`ledger.entryType.${entry.type}`)].filter(Boolean).join(' · ');
  });
  /** BR-JRN-017: the partner only as the answer names it (its name only for who may read its kind). */
  protected readonly partner = computed(() => {
    const partner = this.entry().partner;
    if (!partner) return null;
    const kind = this.translate.instant(`ledger.partnerKind.${partner.kind}`) as string;
    return `${partner.name ?? partner.code ?? partner.id} · ${kind}`;
  });

  protected money = formatMoney;
  protected amount = formatAmount;

  /** Reads the company's legal name and NIT for the heading before the print dialog opens. */
  async ready(): Promise<void> {
    await this.issuer()?.load();
  }
}
