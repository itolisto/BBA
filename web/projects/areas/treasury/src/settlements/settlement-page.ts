import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { CardSettlementResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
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
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { REASON_LENGTH, SETTLEMENT_TONE, reconciliationParams } from '../reconciliation-rules';
import { areaLabel, periodText } from '../reconciliation/shared';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; settlement: CardSettlementResponse };

/**
 * A card settlement's page (UC-TRE-017): the bank account, the date, the processor and its reference, gross, commission and net,
 * the concept and dimensions; its entry (a link for who holds `journal.read`) and, once voided, its reversal; the payout line it
 * was recorded from and the month it is reconciled in, each a link to the statement. "Anular liquidación" (UC-TRE-018) for who
 * holds `bank_movement.void` while it is `REGISTRADA`, disabled for its recorder (BR-APR-007): a confirmation with a reason that
 * sends the version on screen as `If-Match`; a refusal because its month's reconciliation is closed links to it.
 */
@Component({
  selector: 'bba-settlement-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    ReasonComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'treasury.settlementPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'treasury.settlements.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (settlement(); as c) {
          <bba-page-header
            [title]="c.processor + ' ' + c.processorReference"
            [subtitle]="c.bankAccount.name + ' · ' + date(c.date)"
            [back]="back"
          >
            <div meta>
              <bba-status-tag data-testid="settlement-status" [tone]="tone()" [label]="label('settlementStatus.' + c.status, c.status)" />
            </div>
            <div actions class="header-actions">
              @if (canVoid && c.status === 'REGISTRADA') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-settlement"
                  [label]="'treasury.settlementPage.void' | translate"
                  [disabled]="recordedByMe()"
                  (clicked)="voidSettlement(c)"
                />
              }
            </div>
          </bba-page-header>
          @if (canVoid && c.status === 'REGISTRADA' && recordedByMe()) {
            <!-- UC-TRE-017 (BR-APR-007): whoever recorded the settlement cannot void it. -->
            <bba-reason data-testid="void-barred" text="treasury.settlementPage.voidBarred" />
          }
          @if (c.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{ 'treasury.settlementPage.voidedNote' | translate }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'treasury.settlementPage.data' | translate">
              <bba-key-value data-testid="settlement-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'treasury.settlementPage.entry' | translate">
              <dl class="facts">
                <div>
                  <dt class="text-caption">{{ 'treasury.settlement.entry' | translate }}</dt>
                  <dd>
                    @if (canJournal) {
                      <a
                        class="mono link"
                        data-testid="entry-link"
                        [routerLink]="['/contabilidad/partidas', c.entry.id]"
                        [state]="origin.from()"
                        >{{ c.entry.number }}</a
                      >
                    } @else {
                      <span class="mono" data-testid="entry-number">{{ c.entry.number }}</span>
                    }
                  </dd>
                </div>
                <div>
                  <dt class="text-caption">{{ 'treasury.movementPage.entryStatus' | translate }}</dt>
                  <dd>{{ label('entryStatus.' + c.entry.status, c.entry.status) }}</dd>
                </div>
                @if (c.reversal; as reversal) {
                  <div>
                    <dt class="text-caption">{{ 'treasury.movementPage.reversal' | translate }}</dt>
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
                        <span class="mono" data-testid="reversal-number">{{ reversal.number }}</span>
                      }
                    </dd>
                  </div>
                }
              </dl>
              <p class="text-secondary note">{{ 'treasury.settlementPage.entryNote' | translate }}</p>
            </bba-card>
            <bba-card [heading]="'treasury.settlementPage.reconciliation' | translate">
              <div class="stack">
                <a
                  class="link"
                  data-testid="statement-line-link"
                  [routerLink]="['/tesoreria/conciliacion', c.statementLine.statementId]"
                  [state]="origin.from()"
                  >{{ 'treasury.settlementPage.openLine' | translate }}</a
                >
                @if (c.match; as match) {
                  <span data-testid="settlement-match">{{
                    'treasury.settlementPage.matchedIn' | translate: { period: period(match) }
                  }}</span>
                } @else {
                  <span class="text-secondary" data-testid="settlement-match">{{ 'treasury.settlementPage.notMatched' | translate }}</span>
                }
              </div>
            </bba-card>
            @if (c.status === 'ANULADA') {
              <bba-card [heading]="'treasury.movementPage.voidHeading' | translate">
                <bba-key-value data-testid="void-data" [items]="voidData()" />
              </bba-card>
            }
          </div>
          <p class="text-secondary text-caption trail">
            {{ 'treasury.settlementPage.trail' | translate: { created: instant(c.createdAt) } }}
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
    .note,
    .trail {
      margin: 0;
    }
    .header-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(22rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .facts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(10rem, 1fr));
      gap: var(--space-3) var(--space-4);
      margin: 0 0 var(--space-3);
    }
    dd {
      margin: 0;
    }
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
  `
})
export class SettlementPage {
  readonly id = input.required<string>();

  private readonly api = inject(TreApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the settlements list on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/tesoreria/liquidaciones',
    label: this.translate.instant('treasury.settlements.title') as string
  });

  protected readonly canVoid = this.session.can('bank_movement.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly settlement = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.settlement : null;
  });
  /** BR-APR-007: whoever recorded the settlement cannot void it; the button shows disabled with the reason. */
  protected readonly recordedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.settlement()?.createdBy === me;
  });
  protected readonly tone = computed(() => {
    const c = this.settlement();
    return c ? (SETTLEMENT_TONE[c.status] ?? 'neutral') : 'neutral';
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const c = this.settlement()!;
    const dimension = (ref: { code: string; name: string } | null | undefined) => (ref ? `${ref.code} ${ref.name}` : null);
    return [
      { label: this.t('settlement.bankAccount'), value: `${c.bankAccount.name} · ${c.bankAccount.bankName}` },
      { label: this.t('settlement.date'), value: formatDate(c.date) },
      { label: this.t('settlement.processor'), value: c.processor },
      { label: this.t('settlement.processorReference'), value: c.processorReference, mono: true },
      { label: this.t('settlement.gross'), value: `Q ${formatMoney(c.gross)}` },
      { label: this.t('settlement.fee'), value: `Q ${formatMoney(c.fee)}` },
      // Slice 14f (BR-TRE-014 as revised): the IVA the processor withheld, when it withheld any.
      ...(c.vatWithheld > 0 ? [{ label: this.t('settlement.vatWithheld'), value: `Q ${formatMoney(c.vatWithheld)}` }] : []),
      { label: this.t('settlement.net'), value: `Q ${formatMoney(c.net)}` },
      { label: this.t('settlement.concept'), value: c.concept },
      ...(c.branch ? [{ label: this.t('movement.branch'), value: dimension(c.branch) }] : []),
      ...(c.costCenter ? [{ label: this.t('movement.costCenter'), value: dimension(c.costCenter) }] : []),
      ...(c.businessLine ? [{ label: this.t('movement.businessLine'), value: dimension(c.businessLine) }] : []),
      ...(c.project ? [{ label: this.t('movement.project'), value: dimension(c.project) }] : [])
    ];
  });

  protected readonly voidData = computed<KeyValueItem[]>(() => {
    const c = this.settlement()!;
    return [
      { label: this.t('movementPage.voidReason'), value: c.voidReason ?? null },
      { label: this.t('movementPage.voidedAt'), value: c.voidedAt ? formatInstant(c.voidedAt) : null },
      ...(c.voidedByName ? [{ label: this.t('movementPage.voidedBy'), value: c.voidedByName }] : [])
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected label(key: string, raw: string): string {
    return areaLabel(this.translate, key, raw);
  }

  protected period(p: { year: number; month: number }): string {
    return periodText(this.translate, p);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', settlement: await firstValueFrom(this.api.getCardSettlement({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-TRE-018: the entry is reversed, the card receivable goes back up, its open month's match is removed. */
  protected async voidSettlement(c: CardSettlementResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.settlementPage.confirm.title',
        message: 'treasury.settlementPage.confirm.message',
        warning: 'treasury.settlementPage.confirm.warning',
        params: { reference: c.processorReference, number: c.entry.number, gross: formatMoney(c.gross) },
        tone: 'warn',
        confirmLabel: 'treasury.settlementPage.confirm.confirm',
        icon: 'block',
        reason: { label: 'treasury.settlementPage.confirm.reason', maxLength: REASON_LENGTH },
        errorParams: (error) => reconciliationParams(error),
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          firstValueFrom(
            this.api.voidCardSettlement({ path: { id: c.id }, header: { 'If-Match': `"${c.version}"` } }, { reason: reason.trim() })
          ),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.settlementPage.voided');
    else await this.reload();
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
