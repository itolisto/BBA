import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CustomerNoteResponse } from '@bba/api';
import { SalApi } from '@bba/api/sal';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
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
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CUSTOMER_NOTE_REASON_LENGTH, CUSTOMER_NOTE_TONE, customerNoteOffers } from '../customer-note-rules';
import { noteRefusalParams } from './note-errors';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; note: CustomerNoteResponse };

/**
 * A customer note's page (UC-SAL-028, slice 15c): the note (kind, customer, date, branch and dimensions, amount, the counter account,
 * the reason), its approval round (who asked, who decided and when, the reason of a rejection), its entry and, for a cargo, the
 * balance still open and, for an abono, the documents it lowers with each one's balance now; a note born of a returned cheque's
 * fee names that receipt.
 *
 * Actions, each only for the permission and the state it applies to (the server decides): "Aprobar" (UC-SAL-030) and "Rechazar" with a
 * reason (UC-SAL-031) for `customer_note.approve`, disabled for the requester (BR-APR-002); "Retirar" (UC-SAL-032), the requester's;
 * "Anular nota" with a reason (UC-SAL-033, BR-APR-007) for `customer_note.approve`, disabled for the requester and the approver.
 * Each sends the version on screen as `If-Match`; a refusal is said in the dialog and the page then shows what is stored now.
 * The navy workspace of ADR-0024.
 */
@Component({
  selector: 'bba-customer-note-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ReasonComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    KeyValueComponent,
    StatusTagComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="header().title" [subtitle]="header().subtitle" [back]="back">
      @if (note(); as n) {
        <div meta class="tags">
          <bba-status-tag data-testid="note-status" [tone]="tone()" [label]="label('customerNoteStatus.' + n.status, n.status)" />
        </div>
      }
      @if (note(); as n) {
        <div actions>
          @if (offers().decide) {
            <bba-button
              variant="filled"
              icon="check"
              data-testid="approve-note"
              [label]="'sales.customerNote.approve' | translate"
              [disabled]="offers().decideBarred"
              [loading]="acting()"
              (clicked)="approve(n)"
            />
          }
          @if (offers().withdraw) {
            <bba-button
              variant="outlined"
              icon="undo"
              data-testid="withdraw-note"
              [label]="'sales.customerNote.withdraw' | translate"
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
              [label]="'sales.customerNote.reject' | translate"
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
              [label]="'sales.customerNote.void' | translate"
              [disabled]="offers().voidBarred || acting()"
              (clicked)="voidNote(n)"
            />
          }
        </div>
      }
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'sales.customerNote.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (note(); as n) {
          @if (offers().decide && offers().decideBarred) {
            <!-- BR-APR-002: the requester does not decide; said in words beside the disabled actions. -->
            <bba-reason data-testid="decide-barred" text="sales.customerNote.decideBarred" />
          }
          @if (offers().void && offers().voidBarred) {
            <!-- BR-APR-007 -->
            <bba-reason data-testid="void-barred" text="sales.customerNote.voidBarred" />
          }
          @switch (n.status) {
            @case ('RECHAZADA') {
              <bba-banner tone="danger" data-testid="rejected-note">{{
                'sales.customerNote.rejectedNote'
                  | translate: { by: n.round.decidedBy?.name ?? '', at: instant(n.round.decidedAt), reason: n.round.reason ?? '' }
              }}</bba-banner>
            }
            @case ('RETIRADA') {
              <bba-banner tone="info" data-testid="withdrawn-note">{{
                'sales.customerNote.withdrawnNote' | translate: { at: instant(n.updatedAt) }
              }}</bba-banner>
            }
            @case ('ANULADA') {
              <bba-banner tone="info" data-testid="voided-note">{{
                'sales.customerNote.voidedNote'
                  | translate: { by: n.voidedBy?.name ?? '', at: instant(n.voidedAt), reason: n.voidReason ?? '' }
              }}</bba-banner>
            }
          }
          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }

          <div class="grid">
            <bba-card [heading]="'sales.customerNote.data' | translate" data-testid="note-data">
              <bba-key-value [items]="dataItems()" />
            </bba-card>
            <bba-card [heading]="'sales.customerNote.round' | translate" data-testid="note-round">
              <bba-key-value [items]="roundItems()" />
              @if (n.fee; as fee) {
                <p class="fee" data-testid="note-fee">
                  {{ 'sales.customerNote.feeOf' | translate: { receipt: fee.receiptNumber } }}
                </p>
              }
            </bba-card>
          </div>

          @if (n.kind === 'CARGO') {
            <bba-card [heading]="'sales.customerNote.cargo' | translate" data-testid="note-cargo">
              <bba-key-value [items]="cargoItems()" />
            </bba-card>
          } @else if (n.applications && n.applications.length > 0) {
            <bba-table data-testid="note-applications" [label]="'sales.customerNote.applications' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'sales.line.no' | translate }}</th>
                  <th scope="col">{{ 'sales.customerNote.document' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'sales.customerNote.documentDate' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'sales.customerNote.documentTotal' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.customerNote.applied' | translate }}</th>
                  <th scope="col" class="num">{{ 'sales.customerNote.balanceNow' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (line of n.applications; track line.lineNo) {
                  <tr [attr.data-line]="line.lineNo">
                    <td class="num">{{ line.lineNo }}</td>
                    <td>
                      @if (line.documentType === 'SALE') {
                        <a
                          class="mono link"
                          data-testid="application-link"
                          [routerLink]="['/ventas', line.documentId]"
                          [state]="origin.from()"
                          >{{ line.number }}</a
                        >
                      } @else {
                        <a
                          class="mono link"
                          data-testid="application-link"
                          [routerLink]="['/ventas/notas-de-cargo-y-abono', line.documentId]"
                          [state]="origin.from()"
                          >{{ line.number }}</a
                        >
                      }
                      <span class="caption text-secondary">{{ label('documentType.' + line.documentType, line.documentType) }}</span>
                    </td>
                    <td class="cell-nowrap hide-xs">{{ date(line.documentDate) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ money(line.total) }}</td>
                    <td class="num cell-nowrap" data-testid="application-amount">{{ money(line.amount) }}</td>
                    <td class="num cell-nowrap">{{ money(line.balance) }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          <bba-card [heading]="'sales.customerNote.accounting' | translate" data-testid="note-accounting">
            <dl class="facts">
              <div>
                <dt class="text-caption">{{ 'sales.customerNote.entry' | translate }}</dt>
                <dd>
                  @if (n.entry; as entry) {
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', entry.id]"
                        [state]="origin.from()"
                        >{{ entry.number }}</a
                      >
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ entry.number }}</span>
                    }
                  } @else {
                    <span class="text-secondary" data-testid="no-entry">{{ 'sales.customerNote.noEntry' | translate }}</span>
                  }
                </dd>
              </div>
              @if (n.reversal; as reversal) {
                <div>
                  <dt class="text-caption">{{ 'sales.customerNote.reversal' | translate }}</dt>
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
            </dl>
          </bba-card>

          <div class="reason">
            <h2 class="heading">{{ 'sales.customerNote.reason' | translate }}</h2>
            <p class="pre" data-testid="note-reason">{{ n.reason }}</p>
          </div>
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
      gap: var(--space-2);
    }
    .note {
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
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0;
    }
    dd {
      margin: 0;
    }
    .fee {
      margin: var(--space-3) 0 0;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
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
  `
})
export class CustomerNotePage {
  readonly id = input.required<string>();

  private readonly api = inject(SalApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  private readonly session = inject(SessionStore);

  /** The page the note was opened from (UX-2), else the list of notes. */
  protected readonly back = this.origin.back({
    url: '/ventas/notas-de-cargo-y-abono',
    label: this.translate.instant('sales.customerNotes.title') as string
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
  protected readonly tone = computed(() => {
    const n = this.note();
    return n ? (CUSTOMER_NOTE_TONE[n.status] ?? 'neutral') : 'neutral';
  });
  protected readonly header = computed(() => {
    const n = this.note();
    if (!n) return { title: this.t('customerNote.pageTitleLoading'), subtitle: null };
    return {
      title: this.t('customerNote.pageTitle', { kind: this.label(`customerNoteKind.${n.kind}`, n.kind), number: n.number }),
      subtitle: n.customer.legalName
    };
  });
  protected readonly offers = computed(() =>
    customerNoteOffers(this.note() ?? { status: 'RETIRADA', round: { requestedBy: { id: '' } } }, {
      me: this.session.me()?.user.id ?? null,
      canCreate: this.session.can('customer_note.create'),
      canApprove: this.session.can('customer_note.approve')
    })
  );

  protected readonly dataItems = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    const dimensions = [n.costCenter, n.businessLine, n.project].filter((value) => !!value).map((value) => `${value!.code} ${value!.name}`);
    return [
      { label: this.t('customerNote.customer'), value: `${n.customer.code} ${n.customer.legalName}` },
      { label: this.t('customerNote.nit'), value: n.customer.nit, mono: true },
      { label: this.t('customerNote.date'), value: formatDate(n.noteDate) },
      { label: this.t('customerNote.amount'), value: `Q ${formatMoney(n.amount)}` },
      { label: this.t('customerNote.branch'), value: `${n.branch.code} ${n.branch.name}` },
      {
        label: this.t(n.kind === 'CARGO' ? 'customerNote.counterAccountCargo' : 'customerNote.counterAccountAbono'),
        value: `${n.counterAccount.code} ${n.counterAccount.name}`,
        mono: true
      },
      ...(n.receivableAccount
        ? [
            {
              label: this.t('customerNote.receivableAccount'),
              value: `${n.receivableAccount.code} ${n.receivableAccount.name}`,
              mono: true
            }
          ]
        : []),
      ...(dimensions.length > 0 ? [{ label: this.t('customerNote.dimensions'), value: dimensions.join(' · ') }] : [])
    ];
  });

  protected readonly roundItems = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    return [
      { label: this.t('customerNote.requestedBy'), value: n.round.requestedBy.name ?? null },
      { label: this.t('customerNote.requestedAt'), value: formatInstant(n.createdAt) },
      ...(n.round.decidedBy
        ? [
            { label: this.t('customerNote.decidedBy'), value: n.round.decidedBy.name ?? null },
            { label: this.t('customerNote.decidedAt'), value: n.round.decidedAt ? formatInstant(n.round.decidedAt) : null }
          ]
        : [])
    ];
  });

  protected readonly cargoItems = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    return [
      { label: this.t('customerNote.dueDate'), value: n.dueDate ? formatDate(n.dueDate) : null },
      {
        label: this.t('customerNote.openBalance'),
        value: n.balance === null || n.balance === undefined ? null : `Q ${formatMoney(n.balance)}`
      }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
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

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const note = await firstValueFrom(this.api.getCustomerNote({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', note });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SAL-030: the note posts (a cargo raises the customer's balance, an abono lowers its documents'). */
  protected async approve(n: CustomerNoteResponse): Promise<void> {
    await this.decide(n, {
      title: 'sales.customerNote.confirmApprove.title',
      message: 'sales.customerNote.confirmApprove.message',
      warning: 'sales.customerNote.confirmApprove.warning',
      confirmLabel: 'sales.customerNote.confirmApprove.confirm',
      icon: 'check',
      done: 'sales.customerNote.done.approved',
      run: () => firstValueFrom(this.api.approveCustomerNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }))
    });
  }

  /** UC-SAL-031: a reason of 1 to 500 characters, then the rejection inside the confirmation. */
  protected async reject(n: CustomerNoteResponse): Promise<void> {
    await this.decide(n, {
      title: 'sales.customerNote.confirmReject.title',
      message: 'sales.customerNote.confirmReject.message',
      confirmLabel: 'sales.customerNote.confirmReject.confirm',
      icon: 'close',
      tone: 'warn',
      reason: { label: 'sales.customerNote.confirmReject.reason', maxLength: CUSTOMER_NOTE_REASON_LENGTH },
      done: 'sales.customerNote.done.rejected',
      run: (reason) =>
        firstValueFrom(
          this.api.rejectCustomerNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
        )
    });
  }

  /** UC-SAL-032: the requester takes back a note nobody has decided. */
  protected async withdraw(n: CustomerNoteResponse): Promise<void> {
    await this.decide(n, {
      title: 'sales.customerNote.confirmWithdraw.title',
      message: 'sales.customerNote.confirmWithdraw.message',
      confirmLabel: 'sales.customerNote.confirmWithdraw.confirm',
      icon: 'undo',
      done: 'sales.customerNote.done.withdrawn',
      run: () => firstValueFrom(this.api.withdrawCustomerNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }))
    });
  }

  /** UC-SAL-033: the posted note's entry is reversed; a reason of 1 to 500 characters; a closed month or a settled document refuses. */
  protected async voidNote(n: CustomerNoteResponse): Promise<void> {
    await this.decide(n, {
      title: 'sales.customerNote.confirmVoid.title',
      message: 'sales.customerNote.confirmVoid.message',
      warning: 'sales.customerNote.confirmVoid.warning',
      confirmLabel: 'sales.customerNote.confirmVoid.confirm',
      icon: 'block',
      tone: 'warn',
      reason: { label: 'sales.customerNote.confirmVoid.reason', maxLength: CUSTOMER_NOTE_REASON_LENGTH },
      done: 'sales.customerNote.done.voided',
      // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
      errorLink: reconciledVoidLink(this.session.can('bank.read')),
      run: (reason) =>
        firstValueFrom(
          this.api.voidCustomerNote({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
        )
    });
  }

  /** One confirmation, its request inside, a toast on success, then the page reads what is stored now (also after a refusal). */
  private async decide(
    n: CustomerNoteResponse,
    options: {
      title: string;
      message: string;
      warning?: string;
      confirmLabel: string;
      icon: string;
      tone?: 'default' | 'warn';
      reason?: { label: string; maxLength: number };
      done: string;
      errorLink?: ReturnType<typeof reconciledVoidLink>;
      run: (reason: string) => Promise<unknown>;
    }
  ): Promise<void> {
    this.advice.set(null);
    this.acting.set(true);
    let done = false;
    try {
      done = await firstValueFrom(
        this.confirm.confirm({
          title: options.title,
          message: options.message,
          ...(options.warning ? { warning: options.warning } : {}),
          params: { number: n.number, amount: formatMoney(n.amount), customer: n.customer.legalName },
          ...(options.tone ? { tone: options.tone } : {}),
          confirmLabel: options.confirmLabel,
          icon: options.icon,
          ...(options.reason ? { reason: options.reason } : {}),
          ...(options.errorLink ? { errorLink: options.errorLink } : {}),
          errorParams: (error: ApiError) => noteRefusalParams(error, (key, raw) => this.label(key, raw)),
          action: (reason: string) => options.run(reason),
          refresh: () => this.reload()
        })
      );
    } finally {
      this.acting.set(false);
    }
    if (done) this.toast.success(options.done, { number: n.number });
    else await this.reload();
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
