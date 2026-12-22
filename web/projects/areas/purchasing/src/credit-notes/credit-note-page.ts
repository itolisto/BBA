import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { SupplierCreditNoteResponse } from '@bba/api';
import { PayApi } from '@bba/api/pay';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  formatDate,
  formatInstant,
  formatMoney,
  KeyValueComponent,
  type KeyValueItem,
  PageHeaderComponent,
  quantityText,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVISED_REFUSALS, confirmAndRun, shapedParams } from '../doc-actions';
import { CREDIT_NOTE_REASON_LENGTH, CREDIT_NOTE_TONE, creditNoteVoidOf } from './credit-note-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; note: SupplierCreditNoteResponse };

/**
 * A supplier credit note's page (UC-PAY-052): the invoice it cites, its DTE, what it applied to the invoice and what it left as the
 * supplier's debit balance, its lines (goods returned or an expense lowered), its entry and its reversal. "Anular" (UC-PAY-053) on a
 * posted note for who holds `supplier_invoice.void`, disabled for who recorded it (BR-APR-007); a return's stock comes back only
 * when the stock allows it, and the refusal is said in the dialog.
 */
@Component({
  selector: 'bba-credit-note-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.creditNotePage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.creditNotes.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (note(); as n) {
          <bba-page-header
            [back]="backTo"
            [title]="n.number"
            [subtitle]="'purchasing.creditNotePage.subtitle' | translate: { supplier: n.supplier.legalName, invoice: n.invoice.number }"
          >
            <div meta>
              <bba-status-tag data-testid="credit-note-status" [tone]="tone()" [label]="statusLabel(n.status)" />
            </div>
            <div actions>
              @if (voidAction().show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-credit-note"
                  [label]="'purchasing.creditNotePage.void' | translate"
                  [disabled]="barred()"
                  (clicked)="voidNote(n)"
                />
              }
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (barred()) {
            <bba-reason data-testid="barred" [text]="'purchasing.creditNotePage.voidBarred'" />
          }
          @if (n.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.creditNotePage.voided'
                | translate: { date: instant(n.voidedAt ?? ''), name: n.voidedBy?.name ?? '', reason: n.voidReason ?? '' }
            }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.creditNotePage.data' | translate">
              <bba-key-value data-testid="credit-note-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'purchasing.creditNotePage.accounting' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.entry' | translate }}</dt>
                  <dd>
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', n.entry.id]"
                        [state]="origin.from()"
                        >{{ n.entry.number }}</a
                      >
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ n.entry.number }}</span>
                    }
                  </dd>
                </div>
                @if (n.reversal; as reversal) {
                  <div>
                    <dt class="text-caption">{{ 'purchasing.creditNotePage.reversal' | translate }}</dt>
                    <dd>
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="reversal-link"
                          [routerLink]="['/contabilidad/partidas', reversal.id]"
                          [state]="origin.from()"
                          >{{ reversal.number }}</a
                        >
                      } @else {
                        <span class="mono">{{ reversal.number }}</span>
                      }
                    </dd>
                  </div>
                }
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.base' | translate }}</dt>
                  <dd class="amount" data-testid="credit-note-base">Q {{ money(n.baseTotal) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.vat' | translate }}</dt>
                  <dd class="amount" data-testid="credit-note-vat">Q {{ money(n.vatTotal) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.total' | translate }}</dt>
                  <dd class="amount" data-testid="credit-note-total">Q {{ money(n.total) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.applied' | translate }}</dt>
                  <dd class="amount" data-testid="credit-note-applied">Q {{ money(n.appliedToInvoice) }}</dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'purchasing.creditNote.debit' | translate }}</dt>
                  <dd class="amount" data-testid="credit-note-debit">Q {{ money(n.debitAmount) }}</dd>
                </div>
              </dl>
            </bba-card>
          </div>

          <bba-card [heading]="'purchasing.creditNotePage.lines' | translate">
            <bba-table data-testid="credit-note-lines" [label]="'purchasing.creditNotePage.lines' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'purchasing.creditNote.lineNo' | translate }}</th>
                  <th scope="col">{{ 'purchasing.creditNote.lineKind' | translate }}</th>
                  <th scope="col">{{ 'purchasing.creditNote.description' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.creditNote.quantity' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.creditNote.base' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'purchasing.creditNote.vat' | translate }}</th>
                  <th scope="col" class="num">{{ 'purchasing.creditNote.amount' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of n.lines; track line.lineNo) {
                  <tr>
                    <td class="cell-nowrap">{{ line.lineNo }}</td>
                    <td>{{ kindLabel(line.kind) }}</td>
                    <td>{{ line.description }}</td>
                    <td class="num cell-nowrap hide-xs">
                      {{ line.quantity === null || line.quantity === undefined ? '' : quantity(line.quantity) }}
                    </td>
                    <td class="num cell-nowrap hide-xs">{{ money(line.base) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ money(line.vat) }}</td>
                    <td class="num cell-nowrap">{{ money(line.amount) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </bba-card>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.creditNotePage.trail' | translate: { name: n.recordedBy.name ?? '', created: instant(n.createdAt) } }}
          </p>
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .barred,
    .trail {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class CreditNotePage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/notas-de-credito',
    label: this.translate.instant('purchasing.creditNotes.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused void, said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly note = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.note : null;
  });
  protected readonly tone = computed(() => {
    const n = this.note();
    return n ? (CREDIT_NOTE_TONE[n.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly voidAction = computed(() => {
    const n = this.note();
    return n ? creditNoteVoidOf(n, this.me(), (code) => this.session.can(code)) : { show: false as const };
  });
  protected readonly barred = computed(() => {
    const action = this.voidAction();
    return action.show && action.barred;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    return [
      { label: this.t('creditNote.supplier'), value: `${n.supplier.code} ${n.supplier.legalName}` },
      { label: this.t('creditNote.invoice'), value: n.invoice.number, mono: true },
      { label: this.t('creditNote.dte'), value: `${n.dteSeries} ${n.dteNumber}`, mono: true },
      { label: this.t('creditNote.authorization'), value: n.dteAuthorization ?? null, mono: true },
      { label: this.t('creditNote.date'), value: formatDate(n.noteDate) },
      { label: this.t('creditNote.stockDate'), value: formatDate(n.stockDate) },
      { label: this.t('creditNote.reason'), value: n.reason ?? null }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusLabel(status: string): string {
    return this.label(`creditNoteStatus.${status}`, status);
  }

  protected kindLabel(kind: string): string {
    return this.label(`creditNoteLineKind.${kind}`, kind);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return quantityText(thousandths);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', note: await firstValueFrom(this.api.getSupplierCreditNote({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-053: the entry is reversed and the returned goods enter the stock again at their cost. */
  protected async voidNote(n: SupplierCreditNoteResponse): Promise<void> {
    this.advice.set(null);
    const answer = await confirmAndRun(
      this.confirm,
      {
        title: 'purchasing.creditNotePage.confirm.title',
        message: 'purchasing.creditNotePage.confirm.message',
        warning: 'purchasing.creditNotePage.confirm.warning',
        params: { number: n.number, total: formatMoney(n.total), invoice: n.invoice.number, entry: n.entry.number },
        tone: 'warn',
        confirmLabel: 'purchasing.creditNotePage.confirm.confirm',
        icon: 'block',
        reason: { label: 'purchasing.creditNotePage.confirm.reason', maxLength: CREDIT_NOTE_REASON_LENGTH },
        // BR-TRE-013: a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidSupplierCreditNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() }),
        refresh: () => this.reload()
      },
      (error) => shapedParams(error)
    );
    if (answer.saved) {
      this.toast.success('purchasing.creditNotePage.done', { number: answer.saved.number });
      this.load.set({ state: 'ready', note: answer.saved });
      return;
    }
    if (answer.refused && ADVISED_REFUSALS.includes(answer.refused.code)) {
      this.advice.set({ key: `purchasing.creditNotePage.advice.${answer.refused.code}`, params: shapedParams(answer.refused) });
    }
    await this.reload();
  }

  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`purchasing.${key}`) as string;
  }
}
