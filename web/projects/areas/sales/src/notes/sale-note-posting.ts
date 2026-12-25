import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import type { SaleNotePostingResponse, SaleNoteResponse } from '@bba/api';
import { errorKey, fieldErrorKey } from '@bba/core';
import { BannerComponent, formatMoney } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type PostingRow, groupEntry, postingMoney } from '../sale-note-rules';
import { noteRefusalParams } from './note-errors';

interface EntryTable {
  readonly id: 'main' | 'cost';
  readonly rows: readonly PostingRow[];
  readonly debit: number;
  readonly credit: number;
}

function entryTable(id: EntryTable['id'], rows: readonly PostingRow[]): EntryTable {
  return {
    id,
    rows,
    debit: rows.reduce((sum, row) => sum + row.debit, 0),
    credit: rows.reduce((sum, row) => sum + row.credit, 0)
  };
}

/**
 * What a note would post if authorised now (V344 N-108; UC-SAL-035, UC-SAL-070): the server's base, IVA and total, what lowers the
 * sale's balance and what becomes owed back (or what is paid back in cash or by the bank), and the accounting entry, MAIN and COST
 * apart, the lines of one account grouped for show (R-88). A figure the server did not send is not drawn, never shown as zero. A
 * refusal says why the note could not be authorised today in place of the entry; an entry the session may not see is one line.
 * Used by the credit note's review and by a pending note's page.
 */
@Component({
  selector: 'bba-note-posting',
  imports: [BannerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <dl class="figures">
      <div>
        <dt>{{ 'sales.notePosting.base' | translate }}</dt>
        <dd data-testid="posting-base">Q {{ money(posting().base) }}</dd>
      </div>
      <div>
        <dt>{{ 'sales.notePosting.vat' | translate }}</dt>
        <dd data-testid="posting-vat">Q {{ money(posting().vat) }}</dd>
      </div>
      <div class="total">
        <dt>{{ 'sales.notePosting.total' | translate }}</dt>
        <dd data-testid="posting-total">Q {{ money(posting().total) }}</dd>
      </div>
      @switch (where().kind) {
        @case ('SPLIT') {
          <div>
            <dt>{{ 'sales.notePosting.lowers' | translate }}</dt>
            <dd data-testid="posting-lowers">Q {{ money($any(where()).lowers) }}</dd>
          </div>
          <div>
            <dt>{{ 'sales.notePosting.owed' | translate }}</dt>
            <dd data-testid="posting-owed">Q {{ money($any(where()).owed) }}</dd>
          </div>
        }
        @case ('REFUND') {
          <div>
            <dt>{{ 'sales.notePosting.refund.' + $any(where()).form | translate }}</dt>
            <dd data-testid="posting-refund">Q {{ money($any(where()).amount) }}</dd>
          </div>
        }
      }
    </dl>

    @if (refusal(); as refused) {
      <bba-banner tone="warning" data-testid="posting-refusal">
        {{ 'sales.notePosting.refused' | translate }}
        @for (message of refused; track $index) {
          {{ message.key | translate: message.params }}
        }
      </bba-banner>
    } @else if (posting().entryHidden) {
      <p class="text-secondary hidden-entry" data-testid="posting-entry-hidden">{{ 'sales.notePosting.entryHidden' | translate }}</p>
    } @else {
      @for (table of tables(); track table.id) {
        <section [attr.data-testid]="'posting-' + table.id">
          <h3 class="heading">{{ 'sales.notePosting.' + table.id | translate }}</h3>
          <div class="table-wrap">
            <table class="data-table">
              <caption class="sr-only">
                {{
                  'sales.notePosting.' + table.id | translate
                }}
              </caption>
              <thead>
                <tr>
                  <th scope="col">{{ 'sales.notePosting.account' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.notePosting.debit' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.notePosting.credit' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of table.rows; track $index) {
                  <tr [attr.data-account]="row.accountCode">
                    <td>
                      <span class="mono">{{ row.accountCode }}</span> {{ row.accountName }}
                    </td>
                    <td class="num cell-nowrap" data-testid="posting-debit">{{ row.debit ? money(row.debit) : '' }}</td>
                    <td class="num cell-nowrap" data-testid="posting-credit">{{ row.credit ? money(row.credit) : '' }}</td>
                  </tr>
                }
              </tbody>
              <tfoot>
                <tr class="totals">
                  <th scope="row">{{ 'sales.notePosting.sum' | translate }}</th>
                  <td class="num cell-nowrap">{{ money(table.debit) }}</td>
                  <td class="num cell-nowrap">{{ money(table.credit) }}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        </section>
      }
      @if (posting().costEntryHidden) {
        <p class="text-secondary hidden-entry" data-testid="posting-cost-hidden">{{ 'sales.notePosting.costHidden' | translate }}</p>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .figures {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      align-self: flex-end;
      min-width: min(100%, 22rem);
      margin: 0;
    }
    .figures div {
      display: flex;
      justify-content: space-between;
      gap: var(--space-4);
    }
    .figures dt {
      color: var(--text-secondary);
    }
    .figures dd {
      margin: 0;
      white-space: nowrap;
      font-variant-numeric: tabular-nums;
    }
    .figures .total dt,
    .figures .total dd {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
    }
    .heading {
      margin: 0 0 var(--space-1);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .data-table td {
      overflow-wrap: anywhere;
    }
    .data-table td.cell-nowrap {
      overflow-wrap: normal;
    }
    .totals th,
    .totals td {
      font-weight: var(--font-weight-semibold);
      background: var(--bg-sunken);
    }
    .hidden-entry {
      margin: 0;
    }
  `
})
export class NotePosting {
  readonly posting = input.required<SaleNotePostingResponse>();
  readonly refundForm = input.required<SaleNoteResponse['refundForm']>();

  private readonly translate = inject(TranslateService);

  protected readonly money = formatMoney;
  protected readonly where = computed(() => postingMoney(this.posting(), this.refundForm()));

  /** The refusal in words: its code's text, then each refused field's. */
  protected readonly refusal = computed(() => {
    const refusal = this.posting().refusal;
    if (!refusal) return null;
    const say = (key: string, raw: string): string => {
      const full = `sales.${key}`;
      const text = this.translate.instant(full) as string;
      return text === full ? raw : text;
    };
    const params = noteRefusalParams({ code: refusal.code, params: refusal.params }, say);
    const fields = refusal.fieldErrors.map((error) => ({ key: fieldErrorKey(error.code), params: { ...error.params } }));
    // A bare validation code says nothing its fields do not.
    return refusal.code === 'VALIDATION_FAILED' && fields.length ? fields : [{ key: errorKey(refusal.code), params }, ...fields];
  });

  /** The MAIN entry, and the COST entry when goods of some value come back; none that the server did not send. */
  protected readonly tables = computed(() => {
    const { entry, costEntry } = this.posting();
    const tables: EntryTable[] = [];
    if (entry?.length) tables.push(entryTable('main', groupEntry(entry)));
    if (costEntry?.length) tables.push(entryTable('cost', groupEntry(costEntry)));
    return tables;
  });
}
