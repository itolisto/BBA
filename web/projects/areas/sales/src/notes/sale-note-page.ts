import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { SaleNoteResponse, SaleResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { DOCUMENT } from '@angular/common';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  InfoTipComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney,
  formatQuantity,
  todayInGuatemala
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { NOTE_REASON_LENGTH, SALE_NOTE_TONE, noteOffers, voidTermAdvice } from '../sale-note-rules';
import { FEL_TONE } from '../sale-rules';
import { noteRefusalParams } from './note-errors';
import { NotePosting } from './sale-note-posting';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; note: SaleNoteResponse; sale: SaleResponse | null };

/**
 * A fiscal note's page (UC-SAL-035, slice 15d): its status and DTE (state, series and number, authorisation, certification date,
 * the certifier's refusals), the sale and the receiver, the reason, the lines with the sale's line they credit, the quantity
 * returned, the amount, base and IVA, the totals, its entry (a link for `journal.read`) and the last day it can be cancelled
 * (`voidableUntil`). The people are only ids in the API's answer, so the page says when and not who. A pending note also shows what
 * it would post if authorised now (`posting`, V344 N-108, `bba-note-posting`). A note that took units back says what happened to
 * them and the warehouse's receipt (V344 N-103), on screen and in print.
 *
 * Actions, each only for the permission and the state it applies to (the server decides): "Autorizar" (UC-SAL-038) and "Rechazar" with
 * a reason (UC-SAL-039) for `sale_note.authorize`, disabled for the requester (BR-APR-002); "Retirar" (UC-SAL-040), the requester's;
 * "Anular nota" with a reason (UC-SAL-041, BR-SAL-043) for `sale.void`, disabled for the requester and the authoriser (BR-APR-007)
 * and said closed after its month. Each sends the version on screen as `If-Match`; a refusal is said in the dialog and the page
 * then shows what is stored now. "Imprimir / PDF" prints the note as the quote prints (the company, the note's number, the sale and
 * its customer, the lines, the totals and the DTE's data once certified). The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-sale-note-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    InfoTipComponent,
    ReasonComponent,
    KeyValueComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    NotePosting,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header class="no-print" [title]="header().title" [subtitle]="header().subtitle" [back]="back">
      @if (note(); as n) {
        <div meta class="tags">
          <bba-status-tag data-testid="note-status" [tone]="tone()" [label]="label('saleNoteStatus.' + n.status, n.status)" />
          @if (n.fel.status; as fel) {
            <bba-status-tag data-testid="note-fel" [tone]="felTone(fel)" [label]="label('felStatus.' + fel, fel)" />
            <bba-info-tip text="sales.saleNote.tip.fel" [topic]="'sales.saleNote.felState' | translate" />
          }
        </div>
      }
      @if (note(); as n) {
        <div actions>
          @if (offers().decide) {
            <bba-button
              variant="filled"
              icon="check"
              data-testid="authorize-note"
              [label]="'sales.saleNote.authorize' | translate"
              [disabled]="offers().decideBarred"
              [loading]="acting()"
              (clicked)="authorize(n)"
            />
          }
          <bba-button variant="outlined" icon="print" data-testid="print" [label]="'ui.print.print' | translate" (clicked)="print()" />
          @if (offers().withdraw) {
            <bba-button
              variant="outlined"
              icon="undo"
              data-testid="withdraw-note"
              [label]="'sales.saleNote.withdraw' | translate"
              [disabled]="acting()"
              (clicked)="withdraw(n)"
            />
          }
          @if (offers().decide) {
            <bba-button
              variant="outlined"
              tone="warn"
              icon="close"
              data-testid="reject-note"
              [label]="'sales.saleNote.reject' | translate"
              [disabled]="offers().decideBarred || acting()"
              (clicked)="reject(n)"
            />
          }
          @if (offers().void) {
            <bba-button
              variant="outlined"
              tone="warn"
              icon="block"
              data-testid="void-note"
              [label]="'sales.saleNote.void' | translate"
              [disabled]="offers().voidBarred || offers().voidWindowClosed || acting()"
              (clicked)="voidNote(n)"
            />
          }
        </div>
      }
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.saleNote.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (note(); as n) {
          <header class="print-only" data-testid="print-head">
            <p class="company">{{ session.me()?.tenant?.name }}</p>
            <p class="document">
              {{
                (n.type === 'NCV' ? 'sales.saleNote.printTitleCredit' : 'sales.saleNote.printTitleDebit') | translate: { number: n.number }
              }}
            </p>
            <p class="cut">
              {{ 'sales.saleNote.printCut' | translate: { sale: n.saleNumber, receiver: n.receiverName, nit: n.receiverNit } }}
            </p>
          </header>

          @if (offers().decide && offers().decideBarred) {
            <!-- BR-APR-002: the requester does not decide; said in words beside the disabled actions. -->
            <bba-reason class="no-print" data-testid="decide-barred" text="sales.saleNote.decideBarred" />
          }
          @if (offers().void && offers().voidBarred) {
            <!-- BR-APR-007 -->
            <bba-reason class="no-print" data-testid="void-barred" text="sales.saleNote.voidBarred" />
          } @else if (offers().void && offers().voidWindowClosed) {
            <bba-reason
              class="no-print"
              data-testid="window-closed"
              text="sales.saleNote.windowClosed"
              [params]="{ date: date(n.voidableUntil) }"
            />
          }
          <!-- UC-SAL-041: past its term the note stays; a named customer's is corrected by the opposite note while the sale's days run. -->
          @if (offers().void && offers().voidWindowClosed && lateAdvice(); as late) {
            <bba-banner tone="info" class="no-print" data-testid="void-late-advice">{{
              'sales.noteLate.' + late.other | translate: { date: date(late.deadline) }
            }}</bba-banner>
          }
          @if (advice(); as advised) {
            <bba-banner tone="warning" class="no-print" data-testid="refusal-advice">{{
              advised.key | translate: advised.params
            }}</bba-banner>
          }

          @switch (n.status) {
            @case ('RECHAZADA') {
              <bba-banner tone="danger" class="no-print" data-testid="rejected-note">{{
                'sales.saleNote.rejectedNote' | translate: { at: instant(n.updatedAt), reason: n.rejectionReason ?? '' }
              }}</bba-banner>
            }
            @case ('RETIRADA') {
              <bba-banner tone="info" class="no-print" data-testid="withdrawn-note">{{
                'sales.saleNote.withdrawnNote' | translate: { at: instant(n.updatedAt) }
              }}</bba-banner>
            }
            @case ('ANULADA') {
              <bba-banner tone="info" class="no-print" data-testid="voided-note">{{
                'sales.saleNote.voidedNote' | translate: { at: instant(n.voidedAt), reason: n.voidReason ?? '' }
              }}</bba-banner>
            }
          }
          @switch (n.fel.status) {
            @case ('PENDIENTE') {
              @if (n.status === 'AUTORIZADA') {
                <bba-banner tone="warning" class="no-print" data-testid="fel-note">{{
                  'sales.saleNote.felPending' | translate
                }}</bba-banner>
              }
            }
            @case ('RECHAZADO') {
              <bba-banner tone="danger" class="no-print" data-testid="fel-note">{{
                'sales.saleNote.felRejected' | translate: { code: n.fel.rejectCode ?? '—' }
              }}</bba-banner>
            }
            @case ('ANULACION_PENDIENTE') {
              <bba-banner tone="warning" class="no-print" data-testid="fel-note">{{
                'sales.saleNote.felVoidPending' | translate: { reason: n.voidReason ?? '' }
              }}</bba-banner>
            }
            @case ('CERTIFICADO') {
              @if (n.fel.cancelRefusalCode) {
                <bba-banner tone="warning" class="no-print" data-testid="fel-refusal">{{
                  'sales.saleNote.cancelRefused' | translate: { code: n.fel.cancelRefusalCode }
                }}</bba-banner>
              }
            }
          }

          <div class="grid">
            <bba-card [heading]="'sales.saleNote.dte' | translate" data-testid="note-dte">
              @if (dteEmpty()) {
                <p class="note" data-testid="dte-empty">
                  {{ (n.status === 'PENDIENTE' ? 'sales.saleNote.dteWaiting' : 'sales.saleNote.dteNone') | translate }}
                </p>
              } @else {
                <bba-key-value [items]="dteItems()" />
              }
            </bba-card>
            <bba-card [heading]="'sales.saleNote.data' | translate" data-testid="note-data">
              <bba-key-value [items]="dataItems()" />
              <a class="link sale-link no-print" data-testid="sale-link" [routerLink]="['/ventas', n.saleId]" [state]="origin.from()">{{
                'sales.saleNote.openSale' | translate: { number: n.saleNumber }
              }}</a>
            </bba-card>
          </div>

          <!-- V344 N-108: the authoriser sees what the note would post before deciding (UC-SAL-035, UC-SAL-038). -->
          @if (n.posting; as posting) {
            <bba-card class="no-print" [heading]="'sales.notePosting.pending' | translate" data-testid="note-posting">
              <bba-note-posting [posting]="posting" [refundForm]="n.refundForm" />
              <p class="text-secondary note as-of">{{ 'sales.notePosting.asOfNow' | translate }}</p>
            </bba-card>
          }

          <bba-table data-testid="note-lines" [label]="'sales.saleNote.lines' | translate">
            <thead>
              <tr>
                <th scope="col" class="num">{{ 'sales.line.no' | translate }}</th>
                <th scope="col">{{ 'sales.saleNote.saleLine' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.saleNote.quantityReturned' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.line.base' | translate }}</th>
                <th scope="col" class="num hide-xs">{{ 'sales.line.vat' | translate }}</th>
                <th scope="col" class="num">{{ 'sales.line.amount' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (line of n.lines; track line.lineNo) {
                <tr [attr.data-line]="line.lineNo" [attr.data-sale-line]="line.saleLineNo">
                  <td class="num">{{ line.lineNo }}</td>
                  <td>
                    <span class="mono">{{ line.saleLineNo }}</span> {{ lineName(line.saleLineNo) }}
                  </td>
                  <td class="num cell-nowrap" data-testid="line-quantity">
                    {{ line.quantityReturned > 0 ? quantity(line.quantityReturned) : '—' }}
                  </td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.base) }}</td>
                  <td class="num cell-nowrap hide-xs">{{ money(line.vat) }}</td>
                  <td class="num cell-nowrap" data-testid="line-amount">{{ money(line.amount) }}</td>
                </tr>
              }
            </tbody>
          </bba-table>

          <div class="closing">
            <div class="reason">
              <h2 class="heading">{{ 'sales.saleNote.reason' | translate }}</h2>
              <p class="pre" data-testid="note-reason">{{ n.reason }}</p>
            </div>
            <dl class="totals" data-testid="note-totals">
              <div>
                <dt>{{ 'sales.totals.base' | translate }}</dt>
                <dd data-testid="note-base">Q {{ money(n.base) }}</dd>
              </div>
              <div>
                <dt>{{ 'sales.line.vat' | translate }}</dt>
                <dd data-testid="note-vat">Q {{ money(n.vat) }}</dd>
              </div>
              <div class="grand">
                <dt>{{ 'sales.saleNote.total' | translate }}</dt>
                <dd data-testid="note-total">Q {{ money(n.total) }}</dd>
              </div>
              <!-- BR-SAL-050: what of an authorised note did not lower the invoice, because it was already paid. -->
              @if (n.refundPayableAmount > 0) {
                <div>
                  <dt>{{ 'sales.saleNote.lowersBalance' | translate }}</dt>
                  <dd data-testid="note-lowers">Q {{ money(n.total - n.refundPayableAmount) }}</dd>
                </div>
                <div>
                  <dt>{{ 'sales.saleNote.refundPayable' | translate }}</dt>
                  <dd data-testid="note-refund-payable">Q {{ money(n.refundPayableAmount) }}</dd>
                </div>
              }
            </dl>
          </div>

          <bba-card class="no-print" [heading]="'sales.saleNote.accounting' | translate" data-testid="note-accounting">
            <dl class="facts">
              <div>
                <dt class="text-caption">{{ 'sales.saleNote.entry' | translate }}</dt>
                <dd>
                  @if (n.entryId && n.entryNumber) {
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', n.entryId]"
                        [state]="origin.from()"
                        >{{ n.entryNumber }}</a
                      >
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ n.entryNumber }}</span>
                    }
                  } @else {
                    <span class="text-secondary" data-testid="no-entry">{{ 'sales.saleNote.noEntry' | translate }}</span>
                  }
                </dd>
              </div>
              @if (n.voidableUntil) {
                <div>
                  <dt class="text-caption">{{ 'sales.saleNote.voidableUntil' | translate }}</dt>
                  <dd data-testid="voidable-until">{{ date(n.voidableUntil) }}</dd>
                </div>
              }
            </dl>
          </bba-card>

          <p class="text-secondary text-caption trail no-print" data-testid="trail">
            {{ 'sales.saleNote.trail' | translate: { created: instant(n.createdAt) } }}
            @if (n.authorisedAt) {
              {{ 'sales.saleNote.authorisedTrail' | translate: { at: instant(n.authorisedAt) } }}
            }
          </p>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .print-only p {
      margin: 0;
    }
    .print-only {
      margin-bottom: var(--space-4);
      padding-bottom: var(--space-2);
      border-bottom: 2px solid var(--text-primary);
      text-align: center;
    }
    .company {
      font-weight: var(--font-weight-semibold);
    }
    .document {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .cut {
      color: var(--text-secondary);
    }
    .note,
    .trail {
      margin: 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-4);
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .as-of {
      margin-top: var(--space-3);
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
    .sale-link {
      display: inline-block;
      margin-top: var(--space-3);
    }
    .closing {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      gap: var(--space-4);
    }
    .reason {
      flex: 1 1 20rem;
    }
    .heading {
      margin: 0 0 var(--space-1);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .pre {
      margin: 0;
      white-space: pre-line;
    }
    .totals {
      flex: 0 1 20rem;
      margin: 0;
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .totals div {
      display: flex;
      justify-content: space-between;
    }
    .totals dt {
      color: var(--text-secondary);
    }
    .totals dd {
      font-variant-numeric: tabular-nums;
      color: var(--text-primary);
    }
    .totals .grand dt,
    .totals .grand dd {
      font-weight: var(--font-weight-semibold);
      color: var(--text-primary);
      border-top: 2px solid var(--text-primary);
      padding-top: var(--space-1);
    }
  `
})
export class SaleNotePage {
  readonly id = input.required<string>();

  private readonly api = inject(SalApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  protected readonly origin = inject(OriginNav);
  protected readonly session = inject(SessionStore);

  /** The page the note was opened from (UX-2), else the list of notes. */
  protected readonly back = this.origin.back({
    url: '/ventas/notas-de-credito-y-debito',
    label: this.translate.instant('sales.saleNotes.title') as string
  });
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly acting = signal(false);
  /** The advice of the last refused action, said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  protected readonly note = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.note : null;
  });
  private readonly sale = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.sale : null;
  });
  protected readonly lateAdvice = computed(() => {
    const note = this.note();
    const sale = this.sale();
    return note && sale ? voidTermAdvice(note, sale, todayInGuatemala()) : null;
  });
  protected readonly tone = computed(() => {
    const n = this.note();
    return n ? (SALE_NOTE_TONE[n.status] ?? 'neutral') : 'neutral';
  });
  /** The header's title and lead: the note's own once it is read ("Nota de crédito NCV-…"), the generic name before. */
  protected readonly header = computed(() => {
    const n = this.note();
    if (!n) return { title: this.t('saleNote.pageTitleLoading'), subtitle: null };
    return {
      title: this.t(n.type === 'NCV' ? 'saleNote.printTitleCredit' : 'saleNote.printTitleDebit', { number: n.number }),
      subtitle: this.t('saleNote.subtitle', { sale: n.saleNumber, receiver: n.receiverName, date: formatDate(n.noteDate) })
    };
  });
  /** Before authorising (or after a rejection or withdrawal) the DTE card has nothing to show: one line says why. */
  protected readonly dteEmpty = computed(() => {
    const fel = this.note()?.fel;
    return !!fel && !fel.status && !fel.uuid && !fel.series && !fel.number && !fel.certifiedAt;
  });
  protected readonly offers = computed(() =>
    noteOffers(
      this.note() ?? { status: 'RETIRADA', createdBy: '', authorisedBy: null, voidableUntil: null, fel: { status: null } },
      {
        me: this.session.me()?.user.id ?? null,
        canCreate: this.session.can('sale_note.create'),
        canAuthorize: this.session.can('sale_note.authorize'),
        canVoid: this.session.can('sale.void')
      },
      todayInGuatemala()
    )
  );

  protected readonly dteItems = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    const fel = n.fel;
    return [
      {
        label: this.t('saleNote.felState'),
        value: null,
        ...(fel.status
          ? { tag: { tone: FEL_TONE[fel.status] ?? 'neutral', label: this.label(`felStatus.${fel.status}`, fel.status) } }
          : {})
      },
      { label: this.t('saleNote.dteNumber'), value: fel.series && fel.number ? `${fel.series}-${fel.number}` : null, mono: true },
      { label: this.t('saleNote.authorisation'), value: fel.uuid ?? null, mono: true },
      { label: this.t('saleNote.certifiedAt'), value: fel.certifiedAt ? formatInstant(fel.certifiedAt) : null },
      { label: this.t('saleNote.bookDate'), value: fel.bookDate ? formatDate(fel.bookDate) : null }
    ];
  });

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    return [
      { label: this.t('saleNote.type'), value: this.label(`saleNoteType.${n.type}`, n.type) },
      { label: this.t('saleNote.sale'), value: n.saleNumber, mono: true },
      {
        label: this.t('saleNote.receiver'),
        value: `${n.receiverName} · ${n.receiverIdKind === 'CUI' ? 'CUI' : 'NIT'} ${n.receiverNit}`
      },
      { label: this.t('saleNote.date'), value: formatDate(n.noteDate) },
      { label: this.t('saleNote.reasonKind'), value: this.label(`noteReason.${n.reasonKind}`, n.reasonKind) },
      ...(n.type === 'NDV' && n.dueDate
        ? [{ label: this.t('saleNote.dueDate'), value: formatDate(n.dueDate) }]
        : [{ label: this.t('saleNote.refundForm'), value: this.label(`refundForm.${n.refundForm}`, n.refundForm) }]),
      ...(n.reference ? [{ label: this.t('saleNote.reference'), value: n.reference, mono: true }] : []),
      // V344 N-103: shown on screen and in print; a note that took nothing back, or from before it was asked, says nothing.
      ...(n.goodsOutcome
        ? [{ label: this.t('saleNote.goodsOutcome'), value: this.label(`goodsOutcome.${n.goodsOutcome}`, n.goodsOutcome) }]
        : []),
      ...(n.goodsReference ? [{ label: this.t('saleNote.goodsReference'), value: n.goodsReference, mono: true }] : []),
      ...(n.stockKept ? [{ label: this.t('saleNote.stockKept'), value: this.t('saleNote.stockKeptValue') }] : [])
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected felTone(status: keyof typeof FEL_TONE) {
    return FEL_TONE[status] ?? 'neutral';
  }

  protected date(iso: string | null | undefined): string {
    return iso ? formatDate(iso) : '—';
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected quantity(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  /** The name of the sale's line a note's line credits (the product's, the line's description), read from the sale; the number alone without it. */
  protected lineName(saleLineNo: number): string {
    const line = (this.sale()?.lines ?? []).find((item) => item.lineNo === saleLineNo);
    if (!line) return '';
    const name = line.product ? `${line.product.code} ${line.product.name}` : (line.description ?? line.fixedAsset?.description ?? '');
    return name;
  }

  protected print(): void {
    this.document.defaultView?.print();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const note = await firstValueFrom(this.api.getSaleNote({ path: { id: this.id() } }));
      // The lines' product names come from the sale (the note's lines carry only the sale's line number); a failure leaves the numbers.
      const sale = await firstValueFrom(this.api.getSale({ path: { id: note.saleId } })).catch(() => null);
      this.load.set({ state: 'ready', note, sale });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /**
   * UC-SAL-038: the note posts, the sale's balance falls and the certifier is asked once; the answer says where it ended (certified,
   * waiting for the certifier, or rejected by it and cancelled by the system, still a `200`).
   */
  protected async authorize(n: SaleNoteResponse): Promise<void> {
    const answer: { saved: SaleNoteResponse | null } = { saved: null };
    this.advice.set(null);
    this.acting.set(true);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.saleNote.confirmAuthorize.title',
          message: 'sales.saleNote.confirmAuthorize.message',
          warning: 'sales.saleNote.confirmAuthorize.warning',
          params: { number: n.number, total: formatMoney(n.total), sale: n.saleNumber },
          confirmLabel: 'sales.saleNote.confirmAuthorize.confirm',
          icon: 'check',
          errorParams: (error) => this.refusalParams(error),
          action: async () => {
            answer.saved = await firstValueFrom(
              this.api.authorizeSaleNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } })
            );
          },
          refresh: () => this.reload()
        })
      );
      const saved = answer.saved as SaleNoteResponse | null;
      if (done && saved) {
        if (saved.status === 'ANULADA' && saved.fel.status === 'RECHAZADO') {
          this.toast.error('sales.saleNote.done.rejectedByCertifier', { number: saved.number, code: saved.fel.rejectCode ?? '—' });
        } else if (saved.fel.status === 'CERTIFICADO') {
          this.toast.success('sales.saleNote.done.authorizedCertified', { number: saved.number });
        } else {
          this.toast.success('sales.saleNote.done.authorizedPending', { number: saved.number });
        }
      }
    } finally {
      this.acting.set(false);
    }
    if (!done) await this.reload();
  }

  /** UC-SAL-039: a reason of 1 to 500 characters, then the rejection inside the confirmation. */
  protected async reject(n: SaleNoteResponse): Promise<void> {
    this.advice.set(null);
    this.acting.set(true);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.saleNote.confirmReject.title',
          message: 'sales.saleNote.confirmReject.message',
          params: { number: n.number },
          tone: 'warn',
          confirmLabel: 'sales.saleNote.confirmReject.confirm',
          icon: 'close',
          reason: { label: 'sales.saleNote.confirmReject.reason', maxLength: NOTE_REASON_LENGTH },
          errorParams: (error) => this.refusalParams(error),
          action: (reason) =>
            firstValueFrom(
              this.api.rejectSaleNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
            ),
          refresh: () => this.reload()
        })
      );
    } finally {
      this.acting.set(false);
    }
    if (done) this.toast.success('sales.saleNote.done.rejected', { number: n.number });
    else await this.reload();
  }

  /** UC-SAL-040: the requester takes back a note nobody has decided; the credit it held is free again. */
  protected async withdraw(n: SaleNoteResponse): Promise<void> {
    this.advice.set(null);
    this.acting.set(true);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.saleNote.confirmWithdraw.title',
          message: 'sales.saleNote.confirmWithdraw.message',
          params: { number: n.number },
          confirmLabel: 'sales.saleNote.confirmWithdraw.confirm',
          icon: 'undo',
          errorParams: (error) => this.refusalParams(error),
          action: () => firstValueFrom(this.api.withdrawSaleNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } })),
          refresh: () => this.reload()
        })
      );
    } finally {
      this.acting.set(false);
    }
    if (done) this.toast.success('sales.saleNote.done.withdrawn', { number: n.number });
    else await this.reload();
  }

  /**
   * UC-SAL-041: the cancellation is asked of the certifier after the commit, so the answer may be `200` with the DTE still waiting or
   * with the certifier's refusal (the note stands): the toast follows the note as the answer says. A closed period, a returned
   * quantity no longer in stock (`INV_INSUFFICIENT_STOCK`) and the like are said in the dialog.
   */
  protected async voidNote(n: SaleNoteResponse): Promise<void> {
    const answer: { saved: SaleNoteResponse | null; refused: ApiError | null } = { saved: null, refused: null };
    this.advice.set(null);
    this.acting.set(true);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: 'sales.saleNote.confirmVoid.title',
          message: 'sales.saleNote.confirmVoid.message',
          warning: 'sales.saleNote.confirmVoid.warning',
          params: { number: n.number, entry: n.entryNumber ?? '—', until: n.voidableUntil ? formatDate(n.voidableUntil) : '—' },
          tone: 'warn',
          confirmLabel: 'sales.saleNote.confirmVoid.confirm',
          icon: 'block',
          reason: { label: 'sales.saleNote.confirmVoid.reason', maxLength: NOTE_REASON_LENGTH },
          // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
          errorLink: reconciledVoidLink(this.session.can('bank.read')),
          errorParams: (error) => this.refusalParams(error),
          action: async (reason) => {
            try {
              answer.saved = await firstValueFrom(
                this.api.voidSaleNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
              );
              answer.refused = null;
            } catch (error) {
              answer.refused = toApiError(error);
              throw error;
            }
          },
          refresh: () => this.reload()
        })
      );
      const saved = answer.saved as SaleNoteResponse | null;
      if (done && saved) {
        if (saved.status === 'ANULADA') this.toast.success('sales.saleNote.done.voided', { number: saved.number });
        else if (saved.fel.cancelRefusalCode)
          this.toast.error('sales.saleNote.done.voidRefused', { number: saved.number, code: saved.fel.cancelRefusalCode });
        else this.toast.success('sales.saleNote.done.voidPending', { number: saved.number });
      } else if (answer.refused?.code === 'JRN_PERIOD_CLOSED') {
        this.advice.set({ key: 'sales.saleNote.periodClosed', params: this.refusalParams(answer.refused) });
      }
    } finally {
      this.acting.set(false);
    }
    if (!done) await this.reload();
  }

  /** A refusal's params as its text shows them: money, dates and the reason codes in words (`noteRefusalParams`), a period as MM/YYYY. */
  private refusalParams(error: ApiError): Record<string, unknown> {
    const params = noteRefusalParams(error, (key, raw) => this.label(key, raw));
    if (typeof params['month'] === 'number')
      params['period'] = `${String(params['month']).padStart(2, '0')}/${String(params['year'] ?? '')}`;
    return params;
  }

  /** A label of the area, or the raw code when it has none. */
  protected label(key: string, raw: string): string {
    const full = `sales.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`sales.${key}`, params) as string;
  }
}
