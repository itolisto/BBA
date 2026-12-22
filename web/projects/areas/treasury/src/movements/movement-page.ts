import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { BankMovementResponse } from '@bba/api';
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
import { MOVEMENT_TONE, VOID_REASON_LENGTH } from '../movement-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; movement: BankMovementResponse };

/**
 * A bank movement's page (UC-TRE-006): kind, date, bank accounts, amount, the bank's reference, concept, the other account, the
 * dimensions it carries, the state, and its entry's number (a link to the entry for who holds `journal.read`); once voided, the
 * reason, when, and the reversal's number. "Anular movimiento" (UC-TRE-008) for who holds `bank_movement.void` while it is
 * `REGISTRADO`: a confirmation with a required reason that sends the version on screen as `If-Match`; the page reloads afterwards,
 * whatever the answer (a `412` or a `409` is said in the confirmation and the page shows what is stored now).
 */
@Component({
  selector: 'bba-movement-page',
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
        <bba-spinner [label]="'treasury.movementPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'treasury.movements.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (movement(); as m) {
          <bba-page-header
            [title]="kindLabel(m.kind) + ' ' + m.bankReference"
            [subtitle]="m.bankAccount.name + ' · ' + date(m.date)"
            [back]="back"
          >
            <div meta>
              <bba-status-tag data-testid="movement-status" [tone]="tone()" [label]="statusLabel(m.status)" />
            </div>
            <div actions class="header-actions">
              @if (canVoid && m.status === 'REGISTRADO') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-movement"
                  [label]="'treasury.movementPage.void' | translate"
                  [disabled]="recordedByMe()"
                  (clicked)="voidMovement(m)"
                />
              }
            </div>
          </bba-page-header>
          @if (canVoid && m.status === 'REGISTRADO' && recordedByMe()) {
            <!-- UC-TRE-008 E8 (BR-APR-007): whoever recorded the movement cannot void it. -->
            <bba-reason data-testid="void-barred" text="treasury.movementPage.voidBarred" />
          }

          @if (m.status === 'ANULADO') {
            <bba-banner tone="info" data-testid="voided-note">{{ 'treasury.movementPage.voidedNote' | translate }}</bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'treasury.movementPage.data' | translate">
              <bba-key-value data-testid="movement-data" [items]="data()" />
            </bba-card>
            <bba-card [heading]="'treasury.movementPage.entry' | translate">
              <div class="entry">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'treasury.movement.entry' | translate }}</dt>
                    <dd>
                      @if (canJournal) {
                        <a
                          class="mono link"
                          data-testid="entry-link"
                          [routerLink]="['/contabilidad/partidas', m.entry.id]"
                          [state]="origin.from()"
                          >{{ m.entry.number }}</a
                        >
                      } @else {
                        <span class="mono" data-testid="entry-number">{{ m.entry.number }}</span>
                      }
                    </dd>
                  </div>
                  <div>
                    <dt class="text-caption">{{ 'treasury.movementPage.entryStatus' | translate }}</dt>
                    <dd>{{ entryStatusLabel(m.entry.status) }}</dd>
                  </div>
                  @if (m.reversal; as reversal) {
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
                <p class="text-secondary note">{{ 'treasury.movementPage.entryNote.' + m.kind | translate }}</p>
              </div>
            </bba-card>
            @if (m.status === 'ANULADO') {
              <bba-card [heading]="'treasury.movementPage.voidHeading' | translate">
                <bba-key-value data-testid="void-data" [items]="voidData()" />
              </bba-card>
            }
          </div>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'treasury.movementPage.trail' | translate: { created: instant(m.createdAt) } }}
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
    .entry {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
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
    .note,
    .trail {
      margin: 0;
    }
  `
})
export class MovementPage {
  readonly id = input.required<string>();

  private readonly api = inject(TreApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <where the person came from>", the movements list on a direct link (UX-2). */
  protected readonly back = this.origin.back({
    url: '/tesoreria/movimientos',
    label: this.translate.instant('treasury.movements.title') as string
  });

  protected readonly canVoid = this.session.can('bank_movement.void');
  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** BR-APR-007 (UC-TRE-008 E8): whoever recorded the movement cannot void it; the button shows disabled with the reason. */
  protected readonly recordedByMe = computed(() => {
    const me = this.session.me()?.user.id ?? null;
    return me !== null && this.movement()?.createdBy === me;
  });
  protected readonly movement = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.movement : null;
  });
  protected readonly tone = computed(() => {
    const m = this.movement();
    return m ? (MOVEMENT_TONE[m.status] ?? 'neutral') : 'neutral';
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const m = this.movement()!;
    const dimension = (ref: { code: string; name: string } | null | undefined) => (ref ? `${ref.code} ${ref.name}` : null);
    return [
      { label: this.t('movement.kind'), value: this.kindLabel(m.kind) },
      { label: this.t('movement.date'), value: formatDate(m.date) },
      { label: this.t('movement.amount'), value: formatMoney(m.amount) },
      { label: this.t(m.destinationBankAccount ? 'movement.source' : 'movement.bankAccount'), value: this.bankText(m.bankAccount) },
      ...(m.destinationBankAccount ? [{ label: this.t('movement.destination'), value: this.bankText(m.destinationBankAccount) }] : []),
      ...(m.counterpartAccount
        ? [{ label: this.t('movement.counterpart'), value: `${m.counterpartAccount.code} ${m.counterpartAccount.name}` }]
        : []),
      { label: this.t('movement.reference'), value: m.bankReference, mono: true },
      { label: this.t('movement.concept'), value: m.concept },
      ...(m.branch ? [{ label: this.t('movement.branch'), value: dimension(m.branch) }] : []),
      ...(m.costCenter ? [{ label: this.t('movement.costCenter'), value: dimension(m.costCenter) }] : []),
      ...(m.businessLine ? [{ label: this.t('movement.businessLine'), value: dimension(m.businessLine) }] : []),
      ...(m.project ? [{ label: this.t('movement.project'), value: dimension(m.project) }] : [])
    ];
  });

  /** UC-TRE-006 step 5: the reason, who and when. */
  protected readonly voidData = computed<KeyValueItem[]>(() => {
    const m = this.movement()!;
    return [
      { label: this.t('movementPage.voidReason'), value: m.voidReason ?? null },
      { label: this.t('movementPage.voidedAt'), value: m.voidedAt ? formatInstant(m.voidedAt) : null },
      ...(m.voidedByName ? [{ label: this.t('movementPage.voidedBy'), value: m.voidedByName }] : [])
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected kindLabel(kind: string): string {
    return this.label(`movementKind.${kind}`, kind);
  }

  protected statusLabel(status: string): string {
    return this.label(`movementStatus.${status}`, status);
  }

  protected entryStatusLabel(status: string): string {
    return this.label(`entryStatus.${status}`, status);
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
      this.load.set({ state: 'ready', movement: await firstValueFrom(this.api.getBankMovement({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-TRE-008: the entry is reversed and the movement stays listed as annulled. */
  protected async voidMovement(m: BankMovementResponse): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'treasury.movementPage.confirm.title',
        message: 'treasury.movementPage.confirm.message',
        warning: 'treasury.movementPage.confirm.warning',
        params: { kind: this.kindLabel(m.kind), reference: m.bankReference, number: m.entry.number },
        tone: 'warn',
        confirmLabel: 'treasury.movementPage.confirm.confirm',
        icon: 'block',
        reason: { label: 'treasury.movementPage.confirm.reason', maxLength: VOID_REASON_LENGTH },
        // 10a (BR-TRE-013): a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          firstValueFrom(this.api.voidBankMovement({ path: { id: m.id }, header: { 'If-Match': `"${m.version}"` } }, { reason })),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('treasury.movementPage.voided');
    // A refusal was said in the confirmation (a 412 or a 409 means the movement changed): the page shows what is stored now.
    else await this.reload();
  }

  private bankText(account: { name: string; bankName: string; active: boolean }): string {
    const text = `${account.name} · ${account.bankName}`;
    return account.active ? text : `${text} (${this.t('state.inactive').toLowerCase()})`;
  }

  /** A label of the area, or the raw code when it has none. */
  private label(key: string, raw: string): string {
    const full = `treasury.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string): string {
    return this.translate.instant(`treasury.${key}`) as string;
  }
}
