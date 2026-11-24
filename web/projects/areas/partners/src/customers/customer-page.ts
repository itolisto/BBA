import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import {
  CliApi,
  CoaApi,
  type CustomerAccountRef,
  type CustomerDimensionRef,
  type CustomerResponse,
  type RoundView,
  type SystemAccountResponse
} from '@bba/api';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  StepperComponent,
  type StepperStep,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ROUND_TONE, barredReason, peopleOf } from '../suppliers/supplier-rules';
import { CustomerDialog, type CustomerDialogData } from './customer-dialog';
import { ACCOUNT_ROLES, STATUS_TONE, actionsOf, currentRound, missingQualifications, rejectionOf, timelineOf } from './customer-rules';
import { StopDialog, type StopDialogData } from './stop-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; customer: CustomerResponse };
type Step = 'VALIDATE' | 'APPROVE' | 'REJECT';

const REASON_LENGTH = 500;

/**
 * A customer's page (UC-CLI-002), parallel to the supplier's: its data in the dialog's five sections, the account each role uses
 * (its own, the company's system account, or "No aplica" for the IVA debit of an exempt customer), its approval rounds (each a
 * `bba-stepper`, the newest first), and the actions its status allows to whoever holds the permission (UC-CLI-004..009). An action
 * segregation of duties bars the user from is shown disabled with the reason (BR-APR-002); the API decides. Every action sends the
 * version on screen as `If-Match`. The consumer final has no history ("Creado con la empresa") and only "Editar" (BR-CLI-007).
 * The receivables, invoices and "Facturar" come with UC-SAL (7b).
 */
@Component({
  selector: 'bba-customer-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    StepperComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.customers.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.customers.list.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'partners.customers.page.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (customer(); as c) {
          <bba-page-header [title]="c.legalName" [subtitle]="c.code + ' · NIT ' + c.nit">
            <div meta>
              <bba-status-tag data-testid="customer-status" [tone]="statusTone()" [label]="'partners.status.' + c.status | translate" />
              @if (c.finalConsumer) {
                <bba-status-tag data-testid="final-consumer" tone="info" [label]="'partners.customers.finalConsumer' | translate" />
              }
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'partners.customers.page.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (c.status === 'RECHAZADO' && rejection()) {
            <bba-banner tone="danger" data-testid="rejection">{{
              'partners.page.rejected' | translate: { reason: rejection() }
            }}</bba-banner>
          }
          @if (c.stopReason && (c.status === 'INACTIVO' || c.status === 'BLOQUEADO')) {
            <bba-banner tone="warning" data-testid="stop-reason">
              {{ 'partners.page.stopped.' + c.status | translate: { date: stoppedOn(), reason: c.stopReason } }}
            </bba-banner>
          }
          @if (c.finalConsumer) {
            <bba-banner tone="info" data-testid="final-consumer-note">{{
              'partners.customers.page.finalConsumerNote' | translate
            }}</bba-banner>
          }

          <div class="actions" data-testid="customer-actions">
            @if (can('customer.update')) {
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit"
                [label]="(c.status === 'RECHAZADO' ? 'partners.page.resubmit' : 'partners.page.edit') | translate"
                (clicked)="edit()"
              />
            }
            @if (actions().validate && can('customer.review')) {
              <bba-button
                variant="filled"
                icon="fact_check"
                data-testid="validate"
                [label]="'partners.page.validate' | translate"
                [disabled]="!!barred('VALIDATE')"
                (clicked)="validate()"
              />
            }
            @if (actions().approve && can('customer.approve')) {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="approve"
                [label]="'partners.page.approve' | translate"
                [disabled]="!!barred('APPROVE')"
                (clicked)="approve()"
              />
            }
            @if (actions().reject && can(c.status === 'PENDIENTE_VALIDACION' ? 'customer.review' : 'customer.approve')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="close"
                data-testid="reject"
                [label]="'partners.page.reject' | translate"
                [disabled]="!!barred('REJECT')"
                (clicked)="reject()"
              />
            }
            @if (actions().stop && can('customer.block')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="stop"
                [label]="'partners.page.deactivate' | translate"
                (clicked)="stop()"
              />
            }
            @if (actions().reactivate && can('customer.block')) {
              <bba-button
                variant="outlined"
                icon="restart_alt"
                data-testid="reactivate"
                [label]="'partners.page.reactivate' | translate"
                (clicked)="reactivate()"
              />
            }
          </div>
          @if (barredNote(); as key) {
            <p class="text-secondary barred" data-testid="barred">{{ key | translate }}</p>
          }
          @if ((actions().validate || actions().approve) && missing().length > 0) {
            <bba-banner tone="info" data-testid="missing">
              <strong>{{ 'partners.page.missingTitle' | translate }}:</strong>
              @for (item of missing(); track item; let last = $last) {
                {{ 'partners.customers.missing.' + item | translate }}{{ last ? '.' : ',' }}
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'partners.page.general' | translate">
              <bba-key-value data-testid="general" [items]="general()" />
            </bba-card>
            <bba-card [heading]="'partners.customers.sections.credit' | translate">
              <bba-key-value data-testid="credit" [items]="credit()" />
            </bba-card>
            <bba-card [heading]="'partners.page.fiscal' | translate">
              <bba-key-value data-testid="fiscal" [items]="fiscal()" />
            </bba-card>
            <bba-card [heading]="'partners.page.accounting' | translate">
              <bba-key-value data-testid="accounts" [items]="accounting()" />
            </bba-card>
            <bba-card [heading]="'partners.customers.sections.dimensions' | translate">
              <bba-key-value data-testid="dimensions" [items]="dimensions()" />
            </bba-card>
          </div>

          <bba-card [heading]="'partners.page.history' | translate">
            @if (c.finalConsumer) {
              <p class="text-secondary none" data-testid="history-none">{{ 'partners.customers.page.createdWithCompany' | translate }}</p>
            } @else {
              <ol class="rounds" data-testid="history">
                @for (round of rounds(); track round.number) {
                  <li class="round" [attr.data-round]="round.number">
                    <div class="round-head">
                      <span class="text-card-heading">{{ 'partners.round.title' | translate: { number: round.number } }}</span>
                      <bba-status-tag [tone]="roundTone(round.status)" [label]="'partners.round.status.' + round.status | translate" />
                    </div>
                    <bba-stepper [label]="'partners.round.title' | translate: { number: round.number }" [steps]="round.steps" />
                  </li>
                }
              </ol>
            }
          </bba-card>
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
    [meta] {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .barred,
    .none {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(22rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .rounds {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .round-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-2);
    }
  `
})
export class CustomerPage {
  readonly id = input.required<string>();

  private readonly api = inject(CliApi);
  private readonly coa = inject(CoaApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly systemAccounts = signal<SystemAccountResponse[] | null>(null);
  protected readonly customer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.customer : null;
  });
  protected readonly statusTone = computed(() => STATUS_TONE[this.customer()!.status] ?? 'neutral');
  protected readonly actions = computed(() => actionsOf(this.customer()!));
  protected readonly missing = computed(() => missingQualifications(this.customer()!, todayInGuatemala()));
  private readonly people = computed(() => peopleOf(currentRound(this.customer()!)));
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly rejection = computed(() => rejectionOf(this.customer()!));
  /** The first reason the user is barred from an action the page shows, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    const steps: Step[] = [];
    if (a.validate && this.can('customer.review')) steps.push('VALIDATE');
    if (a.approve && this.can('customer.approve')) steps.push('APPROVE');
    for (const step of steps) {
      const reason = this.barred(step);
      if (reason) return `partners.customers.barred.${reason}`;
    }
    return null;
  });

  /** Each round, newest first, as its stepper shows it. */
  protected readonly rounds = computed(() =>
    (this.customer()!.rounds ?? []).map((round: RoundView) => ({
      number: round.number,
      status: round.status,
      steps: timelineOf(round).map<StepperStep>((item) => ({
        label: this.t(`customers.timeline.${item.kind}`),
        state: item.state,
        detail: item.occurredAt
          ? this.t('customers.timeline.by', { name: item.actor ?? this.t('round.unknownUser'), when: formatInstant(item.occurredAt) })
          : null,
        note: item.reason ? this.t('round.reason', { reason: item.reason }) : null
      }))
    }))
  );

  protected readonly general = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('fields.legalName'), value: c.legalName },
      { label: this.t('fields.tradeName'), value: c.tradeName ?? null },
      { label: this.t('fields.nit'), value: c.nit, mono: true },
      { label: this.t('fields.contactName'), value: c.contactName ?? null },
      { label: this.t('fields.email'), value: c.email ?? null },
      { label: this.t('fields.phone'), value: c.phone ?? null },
      { label: this.t('fields.address'), value: c.address ?? null }
    ];
  });
  protected readonly credit = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('customers.fields.creditMode'), value: this.t(`customers.creditMode.${c.creditEnabled ? 'CREDIT' : 'CASH'}`) },
      ...(c.creditEnabled
        ? [
            { label: this.t('customers.fields.creditLimit'), value: `Q ${formatMoney(c.creditLimit)}` },
            { label: this.t('fields.creditDays'), value: String(c.creditDays) }
          ]
        : [])
    ];
  });
  protected readonly fiscal = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return [
      { label: this.t('customers.fields.customerType'), value: this.label(`customers.type.${c.customerType}`, c.customerType) },
      { label: this.t('customers.fields.vatCondition'), value: this.t(`customers.vatMode.${c.vatExempt ? 'EXEMPT' : 'SUBJECT'}`) },
      ...(c.vatExempt
        ? [
            { label: this.t('customers.fields.exemptionDocument'), value: c.exemptionDocument ?? null },
            {
              label: this.t('customers.fields.exemptionValidUntil'),
              value: c.exemptionValidUntil ? formatDate(c.exemptionValidUntil) : null
            }
          ]
        : []),
      { label: this.t('customers.fields.fiscalVerified'), value: this.t(c.fiscalVerified ? 'page.yes' : 'page.no') }
    ];
  });
  protected readonly accounting = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    return ACCOUNT_ROLES.map((account) => ({
      label: this.t(`customers.fields.${account.ref}`),
      value:
        account.ref === 'vatDebitAccount' && c.vatExempt
          ? this.t('customers.page.notApplicable')
          : this.account(c[account.ref], account.role)
    }));
  });
  protected readonly dimensions = computed<KeyValueItem[]>(() => {
    const c = this.customer()!;
    const ref = (value: CustomerDimensionRef | null | undefined): string => (value ? `${value.code} ${value.name}` : this.t('page.none'));
    return [
      { label: this.t('customers.fields.defaultBranch'), value: ref(c.defaultBranch) },
      { label: this.t('customers.fields.costCenter'), value: ref(c.costCenter) },
      { label: this.t('customers.fields.businessLine'), value: ref(c.businessLine) },
      { label: this.t('customers.fields.project'), value: ref(c.project) }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
    if (this.session.can('account.read')) void this.loadSystemAccounts();
  }

  protected can(permission: string): boolean {
    return this.session.can(permission);
  }

  protected barred(step: Step): string | null {
    return barredReason(step, this.me(), this.people());
  }

  protected roundTone(status: keyof typeof ROUND_TONE) {
    return ROUND_TONE[status] ?? 'neutral';
  }

  protected stoppedOn(): string {
    const at = this.customer()?.stoppedAt;
    return at ? formatDate(at.slice(0, 10)) : '';
  }

  protected back(): void {
    void this.router.navigate(['/socios/clientes']);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const customer = await firstValueFrom(this.api.getCustomer({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', customer });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-CLI-004. */
  protected async edit(): Promise<void> {
    const customer = this.customer()!;
    const saved = await firstValueFrom(
      this.dialog
        .open<CustomerDialog, CustomerDialogData, CustomerResponse>(CustomerDialog, {
          ...dialogSize(customer.finalConsumer ? 'md' : 'lg'),
          data: { customer },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) {
      // A refused save may have reloaded the customer inside the dialog (412): the page shows what is stored now.
      await this.reload();
      return;
    }
    this.toast.success(
      saved.status === 'PENDIENTE_VALIDACION' && saved.round?.number !== customer.round?.number
        ? 'partners.customers.dialog.savedToReview'
        : 'partners.customers.dialog.saved'
    );
    await this.reload();
  }

  /** UC-CLI-005: the confirmation lists the credit terms, the exemption and the accounts the customer will use. */
  protected validate(): Promise<void> {
    const c = this.customer()!;
    const accounts = Object.fromEntries(this.accounting().map((item, index) => [ACCOUNT_ROLES[index].ref, item.value]));
    return this.confirmAndRun(
      'validate',
      'partners.customers.done.validated',
      {
        credit: c.creditEnabled
          ? this.t('customers.creditValue', { amount: formatMoney(c.creditLimit), days: c.creditDays })
          : this.t('customers.cash'),
        vat: c.vatExempt
          ? this.t('customers.confirm.exempt', {
              document: c.exemptionDocument ?? '',
              until: c.exemptionValidUntil ? formatDate(c.exemptionValidUntil) : ''
            })
          : this.t('customers.vatMode.SUBJECT'),
        receivables: accounts['receivablesAccount'],
        sales: accounts['salesAccount'],
        vatDebit: accounts['vatDebitAccount']
      },
      (id, ifMatch) => this.api.validateCustomer({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-CLI-006. */
  protected approve(): Promise<void> {
    return this.confirmAndRun('approve', 'partners.customers.done.approved', {}, (id, ifMatch) =>
      this.api.approveCustomer({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-CLI-007: a required reason. */
  protected async reject(): Promise<void> {
    const c = this.customer()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reject.title',
        message: 'partners.page.confirm.reject.message',
        params: { name: c.legalName },
        tone: 'warn',
        confirmLabel: 'partners.page.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'partners.page.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.rejectCustomer({ path: { id: c.id }, header: { 'If-Match': `"${c.version}"` } }, { reason }))
      })
    );
    if (!done) {
      await this.reload();
      return;
    }
    this.toast.success('partners.customers.done.rejected');
    await this.reload();
  }

  /** UC-CLI-008. */
  protected async stop(): Promise<void> {
    const c = this.customer()!;
    const saved = await firstValueFrom(
      this.dialog
        .open<StopDialog, StopDialogData, CustomerResponse>(StopDialog, { ...dialogSize('md'), data: { customer: c } })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success(`partners.customers.done.${saved.status}`);
    await this.reload();
  }

  /** UC-CLI-009: a blocked customer goes back to review. */
  protected async reactivate(): Promise<void> {
    const c = this.customer()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reactivate.title',
        message: `partners.customers.confirm.reactivate.${c.status}`,
        params: { name: c.legalName },
        confirmLabel: 'partners.page.confirm.reactivate.confirm',
        icon: 'restart_alt',
        action: () => firstValueFrom(this.api.reactivateCustomer({ path: { id: c.id }, header: { 'If-Match': `"${c.version}"` } }))
      })
    );
    if (!done) {
      await this.reload();
      return;
    }
    this.toast.success(c.status === 'BLOQUEADO' ? 'partners.customers.done.toReview' : 'partners.customers.done.reactivated');
    await this.reload();
  }

  private async confirmAndRun(
    step: 'validate' | 'approve',
    done: string,
    params: Record<string, unknown>,
    run: (id: string, ifMatch: string) => ReturnType<CliApi['validateCustomer']>
  ): Promise<void> {
    const c = this.customer()!;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.page.confirm.${step}.title`,
        message: `partners.customers.confirm.${step}`,
        params: { name: c.legalName, ...params },
        confirmLabel: `partners.page.confirm.${step}.confirm`,
        icon: step === 'validate' ? 'fact_check' : 'verified',
        action: () => firstValueFrom(run(c.id, `"${c.version}"`))
      })
    );
    if (!confirmed) {
      // A refusal is shown in the dialog; a stale customer is reloaded either way.
      await this.reload();
      return;
    }
    this.toast.success(done);
    await this.reload();
  }

  /** The customer's own account, or the system account of [role] that applies when it has none (BR-COA-007, UC-CLI-002 A1). */
  private account(own: CustomerAccountRef | null | undefined, role: string): string {
    if (own) return `${own.code} ${own.name}`;
    const system = this.systemAccounts();
    if (system === null) return this.t('page.systemAccountUnnamed');
    const account = system.find((item) => item.role === role)?.account;
    return account ? this.t('page.systemAccount', { code: account.code, name: account.name }) : this.t('page.noSystemAccount');
  }

  /** A label, or the raw code when the catalogue has none (web/CLAUDE.md, "an enum value without a label shows its raw code"). */
  private label(key: string, raw: string): string {
    const text = this.t(key);
    return text === `partners.${key}` ? raw : text;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.${key}`, params) as string;
  }

  private async loadSystemAccounts(): Promise<void> {
    try {
      this.systemAccounts.set((await firstValueFrom(this.coa.listSystemAccounts())).items);
    } catch {
      this.systemAccounts.set(null);
    }
  }
}
