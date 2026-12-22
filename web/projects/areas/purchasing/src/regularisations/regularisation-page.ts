import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import type { SupplierRegularisationResponse } from '@bba/api';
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
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  ToastService
} from '@bba/ui';
import { reconciledVoidLink } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ADVISED_REFUSALS, type ActionOptions, confirmAndRun, shapedParams } from '../doc-actions';
import { paymentTimeline } from '../payment-rules';
import { REGULARISATION_REASON_LENGTH, REGULARISATION_TONE, regularisationActionsOf, regularisationVoidNote } from './regularisation-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; note: SupplierRegularisationResponse };

/**
 * A regularisation note's page (UC-PAY-058): its facts, what pending and posted payments hold of it and what is open, its approval
 * (`bba-stepper`), its entry and reversal, a rejection's or a void's reason. "Aprobar" and "Rechazar" (UC-PAY-055, UC-PAY-056) on a
 * pending note for who holds `supplier_regularisation.approve`, disabled for its requester (BR-APR-002); "Anular" (UC-PAY-059) on a
 * posted one for who holds `supplier_regularisation.void`, disabled for its requester (BR-APR-007) and while a payment holds it
 * (BR-PAY-052). Every action sends the version on screen as `If-Match`; a refusal is said in the dialog and the page then shows
 * what is stored now.
 */
@Component({
  selector: 'bba-regularisation-page',
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    StepperComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe,
    ReasonComponent
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'purchasing.regularisationPage.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [back]="backTo" [title]="'purchasing.regularisations.title' | translate" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (note(); as n) {
          <bba-page-header
            [back]="backTo"
            [title]="n.number"
            [subtitle]="'purchasing.regularisationPage.subtitle' | translate: { kind: kindLabel(n.kind), supplier: n.supplier.legalName }"
          >
            <div meta>
              <bba-status-tag data-testid="regularisation-status" [tone]="tone()" [label]="statusLabel(n.status)" />
            </div>
          </bba-page-header>

          @if (advice(); as advised) {
            <bba-banner tone="warning" data-testid="refusal-advice">{{ advised.key | translate: advised.params }}</bba-banner>
          }
          @if (n.status === 'RECHAZADA') {
            <bba-banner tone="danger" data-testid="rejection">{{
              'purchasing.regularisationPage.rejected'
                | translate: { reason: n.round.rejectionReason ?? '', name: n.decidedBy?.name ?? '', date: instant(n.decidedAt ?? '') }
            }}</bba-banner>
          }
          @if (n.status === 'ANULADA') {
            <bba-banner tone="info" data-testid="voided-note">{{
              'purchasing.regularisationPage.voided'
                | translate
                  : {
                      date: instant(n.voidedAt ?? ''),
                      name: n.voidedBy?.name ?? '',
                      reason: n.voidReason ?? '',
                      reversal: n.reversal?.number ?? ''
                    }
            }}</bba-banner>
          }

          @if (anyAction()) {
            <div class="actions" data-testid="regularisation-actions">
              @if (actions().approve.show) {
                <bba-button
                  variant="filled"
                  icon="check_circle"
                  data-testid="approve"
                  [label]="'purchasing.regularisationPage.approve' | translate"
                  [disabled]="barred(actions().approve)"
                  (clicked)="approve(n)"
                />
              }
              @if (actions().reject.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="cancel"
                  data-testid="reject"
                  [label]="'purchasing.regularisationPage.reject' | translate"
                  [disabled]="barred(actions().reject)"
                  (clicked)="reject(n)"
                />
              }
              @if (actions().void.show) {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="void-regularisation"
                  [label]="'purchasing.regularisationPage.void' | translate"
                  [disabled]="barred(actions().void)"
                  (clicked)="voidNote(n)"
                />
              }
            </div>
            @if (barredNote(); as key) {
              <bba-reason data-testid="barred" [text]="key" />
            }
          }

          <div class="sections">
            <bba-card [heading]="'purchasing.regularisationPage.data' | translate">
              <bba-key-value data-testid="regularisation-data" [items]="data()" />
            </bba-card>
            <div class="column">
              <bba-card [heading]="'purchasing.regularisationPage.approval' | translate">
                <bba-stepper data-testid="timeline" [label]="'purchasing.regularisationPage.timeline' | translate" [steps]="timeline()" />
              </bba-card>
              <bba-card [heading]="'purchasing.regularisationPage.accounting' | translate">
                <dl class="facts">
                  <div>
                    <dt class="text-caption">{{ 'purchasing.regularisation.entry' | translate }}</dt>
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
                        <span class="text-secondary" data-testid="no-entry">{{ 'purchasing.regularisationPage.noEntry' | translate }}</span>
                      }
                    </dd>
                  </div>
                  @if (n.reversal; as reversal) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.regularisationPage.reversal' | translate }}</dt>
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
                  @if (n.sideAccount; as side) {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.regularisationPage.sideAccount' | translate }}</dt>
                      <dd class="mono" data-testid="side-account">{{ side.code }} {{ side.name }}</dd>
                    </div>
                  }
                  <div>
                    <dt class="text-caption">{{ 'purchasing.regularisation.amount' | translate }}</dt>
                    <dd class="amount" data-testid="regularisation-amount">Q {{ money(n.amount) }}</dd>
                  </div>
                  @if (n.status === 'CONTABILIZADA') {
                    <div>
                      <dt class="text-caption">{{ 'purchasing.regularisation.held' | translate }}</dt>
                      <dd class="amount" data-testid="regularisation-held">Q {{ money(n.held) }}</dd>
                    </div>
                    <div>
                      <dt class="text-caption">{{ 'purchasing.regularisation.open' | translate }}</dt>
                      <dd class="amount" data-testid="regularisation-open">Q {{ money(n.open) }}</dd>
                    </div>
                  }
                </dl>
              </bba-card>
            </div>
          </div>

          <p class="text-secondary text-caption trail" data-testid="trail">
            {{ 'purchasing.regularisationPage.trail' | translate: { name: n.requestedBy.name ?? '', created: instant(n.createdAt) } }}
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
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
    .column {
      display: flex;
      flex-direction: column;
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
export class RegularisationPage {
  readonly id = input.required<string>();

  private readonly api = inject(PayApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly origin = inject(OriginNav);
  /** UX-2: back to the page this one was opened from, else the list (read once: the page may rewrite its own query). */
  protected readonly backTo = this.origin.back({
    url: '/compras/regularizaciones',
    label: this.translate.instant('purchasing.regularisations.title') as string
  });
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canJournal = this.session.can('journal.read');
  protected readonly load = signal<Load>({ state: 'loading' });
  /** The advice of the last refused approval, said once under the header. */
  protected readonly advice = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly note = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.note : null;
  });
  protected readonly tone = computed(() => {
    const n = this.note();
    return n ? (REGULARISATION_TONE[n.status] ?? 'neutral') : 'neutral';
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly actions = computed(() => regularisationActionsOf(this.note()!, this.me(), (code) => this.session.can(code)));
  protected readonly anyAction = computed(() => {
    const a = this.actions();
    return a.approve.show || a.reject.show || a.void.show;
  });
  /** The reason an action is disabled, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    const n = this.note()!;
    if ([a.approve, a.reject].some((action) => action.show && action.barred)) return 'purchasing.regularisationPage.barred';
    const why = regularisationVoidNote(n, this.me(), a.void);
    return why === 'HELD' ? 'purchasing.regularisationPage.voidHeld' : why === 'AUTHOR' ? 'purchasing.regularisationPage.voidBarred' : null;
  });

  protected readonly data = computed<KeyValueItem[]>(() => {
    const n = this.note()!;
    const dim = (ref: { code: string; name: string } | null | undefined) => (ref ? `${ref.code} ${ref.name}` : null);
    return [
      { label: this.t('regularisation.kind'), value: this.kindLabel(n.kind) },
      { label: this.t('regularisation.supplier'), value: `${n.supplier.code} ${n.supplier.legalName}` },
      { label: this.t('regularisation.date'), value: formatDate(n.noteDate) },
      { label: this.t('regularisation.branch'), value: dim(n.branch) },
      { label: this.t('regularisation.account'), value: dim(n.account), mono: true },
      { label: this.t('regularisation.costCenter'), value: dim(n.costCenter) },
      { label: this.t('regularisation.businessLine'), value: dim(n.businessLine) },
      { label: this.t('regularisation.project'), value: dim(n.project) },
      { label: this.t('regularisation.reason'), value: n.reason }
    ];
  });

  protected readonly timeline = computed<StepperStep[]>(() => {
    const n = this.note()!;
    return paymentTimeline(
      {
        status: n.status === 'PENDIENTE_APROBACION' ? 'PENDIENTE_APROBACION' : 'CONTABILIZADO',
        round: n.round,
        preparedBy: n.requestedBy,
        createdAt: n.createdAt,
        decidedBy: n.decidedBy,
        decidedAt: n.decidedAt
      },
      {
        prepared: this.t('regularisationPage.stageRequested'),
        approval: this.t('regularisationPage.stageApproval'),
        by: (name, when) => this.t('page.stepBy', { name: name ?? this.t('page.unknownUser'), when: when ? formatInstant(when) : '' }),
        waiting: this.t('regularisationPage.waiting')
      }
    );
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected barred(action: { show: boolean; barred?: boolean }): boolean {
    return action.show && !!action.barred;
  }

  protected statusLabel(status: string): string {
    return this.label(`regularisationStatus.${status}`, status);
  }

  protected kindLabel(kind: string): string {
    return this.label(`regularisationKind.${kind}`, kind);
  }

  protected instant(iso: string): string {
    return iso ? formatInstant(iso) : '';
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', note: await firstValueFrom(this.api.getSupplierRegularisation({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PAY-055: the confirmation names the note, the amount and the kind, and says the note posts now. */
  protected approve(n: SupplierRegularisationResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.regularisationPage.confirm.approve.title',
        message: `purchasing.regularisationPage.confirm.approve.message${n.kind}`,
        warning: 'purchasing.regularisationPage.confirm.approve.warning',
        params: this.params(n),
        confirmLabel: 'purchasing.regularisationPage.confirm.approve.confirm',
        icon: 'check_circle',
        action: () => this.api.approveSupplierRegularisation({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } })
      },
      (saved) => ({
        key: 'purchasing.regularisationPage.done.approved',
        params: { number: saved.number, entry: saved.entry?.number ?? '' }
      })
    );
  }

  /** UC-PAY-056: a required reason; nothing is posted. */
  protected reject(n: SupplierRegularisationResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.regularisationPage.confirm.reject.title',
        message: 'purchasing.regularisationPage.confirm.reject.message',
        params: this.params(n),
        tone: 'warn',
        confirmLabel: 'purchasing.regularisationPage.confirm.reject.confirm',
        icon: 'cancel',
        reason: { label: 'purchasing.regularisationPage.confirm.reject.reason', maxLength: REGULARISATION_REASON_LENGTH },
        action: (reason) =>
          this.api.rejectSupplierRegularisation({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.regularisationPage.done.rejected', params: {} })
    );
  }

  /** UC-PAY-059: the entry is reversed; a payment that holds the note must be voided or rejected first (`PAY_NOTE_HELD`). */
  protected voidNote(n: SupplierRegularisationResponse): Promise<void> {
    return this.run(
      {
        title: 'purchasing.regularisationPage.confirm.void.title',
        message: 'purchasing.regularisationPage.confirm.void.message',
        warning: 'purchasing.regularisationPage.confirm.void.warning',
        params: { ...this.params(n), entry: n.entry?.number ?? '' },
        tone: 'warn',
        confirmLabel: 'purchasing.regularisationPage.confirm.void.confirm',
        icon: 'block',
        reason: { label: 'purchasing.regularisationPage.confirm.void.reason', maxLength: REGULARISATION_REASON_LENGTH },
        // BR-TRE-013: a void refused because its entry is reconciled in a closed month links to that month's reconciliation.
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        action: (reason) =>
          this.api.voidSupplierRegularisation({ path: { id: n.id }, header: { 'If-Match': `"${n.version}"` } }, { reason: reason.trim() })
      },
      () => ({ key: 'purchasing.regularisationPage.done.voided', params: {} })
    );
  }

  private async run(
    options: Omit<ActionOptions<SupplierRegularisationResponse>, 'refresh'>,
    done: (saved: SupplierRegularisationResponse) => { key: string; params: Record<string, unknown> }
  ): Promise<void> {
    this.advice.set(null);
    const answer = await confirmAndRun(this.confirm, { ...options, refresh: () => this.reload() }, (error) => shapedParams(error));
    if (answer.saved) {
      const text = done(answer.saved);
      this.toast.success(text.key, text.params);
      this.load.set({ state: 'ready', note: answer.saved });
      return;
    }
    if (answer.refused && ADVISED_REFUSALS.includes(answer.refused.code)) {
      this.advice.set({ key: `purchasing.regularisationPage.advice.${answer.refused.code}`, params: shapedParams(answer.refused) });
    }
    await this.reload();
  }

  private params(n: SupplierRegularisationResponse): Record<string, unknown> {
    return {
      number: n.number,
      amount: formatMoney(n.amount),
      supplier: n.supplier.legalName,
      kind: this.kindLabel(n.kind),
      date: formatDate(n.noteDate)
    };
  }

  private label(key: string, raw: string): string {
    const full = `purchasing.${key}`;
    const text = this.translate.instant(full) as string;
    return text === full ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`purchasing.${key}`, params) as string;
  }
}
