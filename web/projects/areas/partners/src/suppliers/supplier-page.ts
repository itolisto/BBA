import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { CoaApi, SupApi, type SupplierRef, type SupplierResponse, type SystemAccountResponse } from '@bba/api';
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
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DeactivateDialog, type DeactivateDialogData } from './deactivate-dialog';
import { SupplierDialog, type SupplierDialogData } from './supplier-dialog';
import { ROUND_TONE, STATUS_TONE, actionsOf, barredReason, missingQualifications, peopleOf } from './supplier-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; supplier: SupplierResponse };

const REASON_LENGTH = 500;

/**
 * A supplier's page (UC-SUP-002): its data in the form's four groups, the account each role uses (its own or the company's system
 * account), its approval rounds, and the actions its status allows to whoever holds the permission (UC-SUP-004..009). An action
 * that segregation of duties bars the user from is shown disabled with the reason (BR-APR-002); the API decides. Every action
 * sends the version on screen as `If-Match` itself, not the newest the app has seen, so it never applies to data the user did not see.
 */
@Component({
  selector: 'bba-supplier-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.list.title' | translate">
          <div actions>
            <bba-button variant="text" icon="arrow_back" [label]="'partners.page.back' | translate" (clicked)="back()" />
          </div>
        </bba-page-header>
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (supplier(); as s) {
          <bba-page-header [title]="s.legalName" [subtitle]="s.code + ' · NIT ' + s.nit">
            <div meta>
              <bba-status-tag data-testid="supplier-status" [tone]="statusTone()" [label]="'partners.status.' + s.status | translate" />
            </div>
            <div actions>
              <bba-button variant="text" icon="arrow_back" [label]="'partners.page.back' | translate" (clicked)="back()" />
            </div>
          </bba-page-header>

          @if (s.status === 'RECHAZADO' && rejection()) {
            <bba-banner tone="danger" data-testid="rejection">{{
              'partners.page.rejected' | translate: { reason: rejection() }
            }}</bba-banner>
          }
          @if (s.stopReason && (s.status === 'INACTIVO' || s.status === 'BLOQUEADO')) {
            <bba-banner tone="warning" data-testid="stop-reason">
              {{ 'partners.page.stopped.' + s.status | translate: { date: stoppedOn(), reason: s.stopReason } }}
            </bba-banner>
          }

          <div class="actions" data-testid="supplier-actions">
            @if (can('supplier.update')) {
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit"
                [label]="(s.status === 'RECHAZADO' ? 'partners.page.resubmit' : 'partners.page.edit') | translate"
                (clicked)="edit()"
              />
            }
            @if (actions().validate && can('supplier.review')) {
              <bba-button
                variant="filled"
                icon="fact_check"
                data-testid="validate"
                [label]="'partners.page.validate' | translate"
                [disabled]="!!barred('VALIDATE')"
                (clicked)="validate()"
              />
            }
            @if (actions().approve && can('supplier.approve')) {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="approve"
                [label]="'partners.page.approve' | translate"
                [disabled]="!!barred('APPROVE')"
                (clicked)="approve()"
              />
            }
            @if (actions().reject && can(s.status === 'PENDIENTE_VALIDACION' ? 'supplier.review' : 'supplier.approve')) {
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
            @if (actions().deactivate && can('supplier.block')) {
              <bba-button
                variant="outlined"
                tone="warn"
                icon="block"
                data-testid="deactivate"
                [label]="'partners.page.deactivate' | translate"
                (clicked)="deactivate()"
              />
            }
            @if (actions().reactivate && can('supplier.block')) {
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
          @if (actions().validate && missing().length > 0) {
            <bba-banner tone="info" data-testid="missing">
              <strong>{{ 'partners.page.missingTitle' | translate }}:</strong>
              @for (item of missing(); track item; let last = $last) {
                {{ 'partners.page.missing.' + item | translate }}{{ last ? '.' : ',' }}
              }
            </bba-banner>
          }

          <div class="sections">
            <bba-card [heading]="'partners.page.general' | translate">
              <bba-key-value [items]="general()" />
            </bba-card>
            <bba-card [heading]="'partners.page.fiscal' | translate">
              <bba-key-value [items]="fiscal()" />
            </bba-card>
            <bba-card [heading]="'partners.page.accounting' | translate">
              <bba-key-value data-testid="accounts" [items]="accounting()" />
            </bba-card>
            <bba-card [heading]="'partners.page.credit' | translate">
              <bba-key-value [items]="credit()" />
            </bba-card>
          </div>

          <bba-card [heading]="'partners.page.history' | translate">
            <ol class="rounds" data-testid="history">
              @for (round of s.rounds ?? []; track round.number) {
                <li class="round" [attr.data-round]="round.number">
                  <div class="round-head">
                    <span class="text-card-heading">{{ 'partners.round.title' | translate: { number: round.number } }}</span>
                    <bba-status-tag [tone]="roundTone(round.status)" [label]="'partners.round.status.' + round.status | translate" />
                  </div>
                  <ol class="steps">
                    @for (step of round.steps; track $index) {
                      <li [attr.data-kind]="step.kind">
                        <span class="when text-caption mono">{{ instant(step.occurredAt) }}</span>
                        <span>
                          {{ step.actor.name ?? ('partners.round.unknownUser' | translate) }} ·
                          {{ 'partners.round.step.' + step.kind | translate }}
                          @if (step.reason) {
                            <span class="text-secondary"> — {{ 'partners.round.reason' | translate: { reason: step.reason } }}</span>
                          }
                        </span>
                      </li>
                    }
                  </ol>
                </li>
              }
            </ol>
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
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .barred {
      margin: 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(22rem, 1fr));
      gap: var(--space-4);
    }
    .rounds,
    .steps {
      list-style: none;
      margin: 0;
      padding: 0;
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .rounds {
      gap: var(--space-4);
    }
    .round-head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
      margin-bottom: var(--space-2);
    }
    .steps li {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1) var(--space-3);
    }
    .when {
      min-width: 9rem;
      color: var(--text-secondary);
    }
  `
})
export class SupplierPage {
  readonly id = input.required<string>();

  private readonly api = inject(SupApi);
  private readonly coa = inject(CoaApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  private readonly systemAccounts = signal<SystemAccountResponse[] | null>(null);
  protected readonly supplier = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.supplier : null;
  });
  protected readonly statusTone = computed(() => STATUS_TONE[this.supplier()!.status]);
  protected readonly actions = computed(() => actionsOf(this.supplier()!.status));
  protected readonly missing = computed(() => missingQualifications(this.supplier()!));
  private readonly people = computed(() => {
    const s = this.supplier()!;
    return peopleOf(s.rounds?.find((round) => round.number === s.round.number));
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly rejection = computed(() => {
    const s = this.supplier()!;
    return s.rounds?.find((round) => round.number === s.round.number)?.steps.find((step) => step.kind === 'REJECT')?.reason ?? null;
  });
  /** The first reason the user is barred from an action the page shows, said once under the actions. */
  protected readonly barredNote = computed(() => {
    const a = this.actions();
    const steps: ('VALIDATE' | 'APPROVE' | 'REJECT')[] = [];
    if (a.validate && this.can('supplier.review')) steps.push('VALIDATE');
    if (a.approve && this.can('supplier.approve')) steps.push('APPROVE');
    for (const step of steps) {
      const reason = this.barred(step);
      if (reason) return `partners.page.barred.${reason}`;
    }
    return null;
  });

  protected readonly general = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.tradeName'), value: s.tradeName ?? null },
      { label: this.t('fields.nit'), value: s.nit, mono: true },
      { label: this.t('fields.products'), value: s.products ?? null },
      { label: this.t('fields.description'), value: s.description ?? null },
      { label: this.t('fields.contactName'), value: s.contactName ?? null },
      { label: this.t('fields.email'), value: s.email ?? null },
      { label: this.t('fields.phone'), value: s.phone ?? null },
      { label: this.t('fields.address'), value: s.address ?? null }
    ];
  });
  protected readonly fiscal = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.isrRegime'), value: this.t(`codes.isrRegime.${s.isrRegime}`) },
      { label: this.t('fields.vatRegime'), value: this.t(`codes.vatRegime.${s.vatRegime}`) },
      { label: this.t('fields.isrWithholdingMode'), value: this.t(`codes.isrWithholdingMode.${s.isrWithholdingMode}`) },
      { label: this.t('fields.isrPaidDirectly'), value: this.yesNo(s.isrPaidDirectly) },
      { label: this.t('fields.fiscalVerified'), value: this.yesNo(s.fiscalVerified) },
      { label: this.t('fields.legalDocsReviewed'), value: this.yesNo(s.legalDocsReviewed) },
      { label: this.t('fields.dueDiligenceDone'), value: this.yesNo(s.dueDiligenceDone) },
      { label: this.t('fields.conflictOfInterestReviewed'), value: this.yesNo(s.conflictOfInterestReviewed) }
    ];
  });
  protected readonly accounting = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.usualPurchaseType'), value: this.t(`codes.usualPurchaseType.${s.usualPurchaseType}`) },
      {
        label: this.t('fields.suggestedCostCenter'),
        value: s.suggestedCostCenter ? this.refText(s.suggestedCostCenter) : this.t('page.none')
      },
      {
        label: this.t('fields.debitAccount'),
        value: this.account(s.debitAccount, s.usualPurchaseType === 'INVENTARIO' ? 'INVENTORY' : null)
      },
      { label: this.t('fields.vatCreditAccount'), value: this.account(s.vatCreditAccount, 'VAT_CREDIT') },
      { label: this.t('fields.payablesAccount'), value: this.account(s.payablesAccount, 'SUPPLIERS') },
      { label: this.t('fields.isrWithheldAccount'), value: this.account(s.isrWithheldAccount, 'ISR_WITHHELD') },
      { label: this.t('fields.paymentAccount'), value: this.account(s.paymentAccount, 'BANK') }
    ];
  });
  protected readonly credit = computed<KeyValueItem[]>(() => {
    const s = this.supplier()!;
    return [
      { label: this.t('fields.creditLimit'), value: `${s.currency === 'USD' ? 'US$' : 'Q'}${formatMoney(s.creditLimit)}` },
      { label: this.t('fields.creditDays'), value: String(s.creditDays) },
      { label: this.t('fields.currency'), value: this.t(`codes.currency.${s.currency}`) },
      { label: this.t('fields.paymentMethod'), value: this.t(`codes.paymentMethod.${s.paymentMethod}`) },
      { label: this.t('fields.bankName'), value: s.bankName ?? null },
      { label: this.t('fields.bankAccountType'), value: this.t(`codes.bankAccountType.${s.bankAccountType}`) },
      { label: this.t('fields.bankAccountNumber'), value: s.bankAccountNumber ?? null, mono: true },
      { label: this.t('fields.beneficiary'), value: s.beneficiary ?? null },
      { label: this.t('fields.bankVerified'), value: this.yesNo(s.bankVerified) }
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

  protected barred(step: 'VALIDATE' | 'APPROVE' | 'REJECT'): string | null {
    return barredReason(step, this.me(), this.people());
  }

  protected roundTone(status: keyof typeof ROUND_TONE) {
    return ROUND_TONE[status];
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected stoppedOn(): string {
    const at = this.supplier()?.stoppedAt;
    return at ? formatDate(at.slice(0, 10)) : '';
  }

  protected back(): void {
    void this.router.navigate(['/socios/proveedores']);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', supplier: await firstValueFrom(this.api.getSupplier({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SUP-004. */
  protected async edit(): Promise<void> {
    const supplier = this.supplier()!;
    const saved = await firstValueFrom(
      this.dialog
        .open<SupplierDialog, SupplierDialogData, SupplierResponse>(SupplierDialog, {
          ...dialogSize('lg'),
          data: { supplier },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) {
      // A refused save may have reloaded the supplier inside the dialog (412): the page shows what is stored now.
      await this.reload();
      return;
    }
    this.toast.success(
      saved.status === 'PENDIENTE_VALIDACION' && saved.round.number !== supplier.round.number
        ? 'partners.dialog.savedToReview'
        : 'partners.dialog.saved'
    );
    await this.reload();
  }

  /** UC-SUP-005. */
  protected validate(): Promise<void> {
    return this.confirmAndRun('validate', 'partners.page.done.validated', (id, ifMatch) =>
      this.api.validateSupplier({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-SUP-006. */
  protected approve(): Promise<void> {
    return this.confirmAndRun('approve', 'partners.page.done.approved', (id, ifMatch) =>
      this.api.approveSupplier({ path: { id }, header: { 'If-Match': ifMatch } })
    );
  }

  /** UC-SUP-007: a required reason. */
  protected async reject(): Promise<void> {
    const s = this.supplier()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reject.title',
        message: 'partners.page.confirm.reject.message',
        params: { name: s.legalName },
        tone: 'warn',
        confirmLabel: 'partners.page.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'partners.page.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(this.api.rejectSupplier({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }, { reason }))
      })
    );
    if (!done) return;
    this.toast.success('partners.page.done.rejected');
    await this.reload();
  }

  /** UC-SUP-008. */
  protected async deactivate(): Promise<void> {
    const s = this.supplier()!;
    const saved = await firstValueFrom(
      this.dialog
        .open<DeactivateDialog, DeactivateDialogData, SupplierResponse>(DeactivateDialog, { ...dialogSize('md'), data: { supplier: s } })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success(`partners.page.done.${saved.status}`);
    await this.reload();
  }

  /** UC-SUP-009: a blocked supplier goes back to review. */
  protected async reactivate(): Promise<void> {
    const s = this.supplier()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.page.confirm.reactivate.title',
        message: `partners.page.confirm.reactivate.${s.status}`,
        params: { name: s.legalName },
        confirmLabel: 'partners.page.confirm.reactivate.confirm',
        icon: 'restart_alt',
        action: () => firstValueFrom(this.api.reactivateSupplier({ path: { id: s.id }, header: { 'If-Match': `"${s.version}"` } }))
      })
    );
    if (!done) return;
    this.toast.success(s.status === 'BLOQUEADO' ? 'partners.page.done.toReview' : 'partners.page.done.reactivated');
    await this.reload();
  }

  private async confirmAndRun(
    step: 'validate' | 'approve',
    done: string,
    run: (id: string, ifMatch: string) => ReturnType<SupApi['validateSupplier']>
  ): Promise<void> {
    const s = this.supplier()!;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.page.confirm.${step}.title`,
        message: `partners.page.confirm.${step}.message`,
        params: { name: s.legalName },
        confirmLabel: `partners.page.confirm.${step}.confirm`,
        icon: step === 'validate' ? 'fact_check' : 'verified',
        action: () => firstValueFrom(run(s.id, `"${s.version}"`))
      })
    );
    if (!confirmed) {
      // A refusal is shown in the dialog; a stale supplier is reloaded either way.
      await this.reload();
      return;
    }
    this.toast.success(done);
    await this.reload();
  }

  /** The supplier's own account, or the system account of [role] that applies when it has none (BR-SUP-006). */
  private account(own: SupplierRef | null | undefined, role: string | null): string {
    if (own) return this.refText(own);
    if (role === null) return this.t('page.none');
    const system = this.systemAccounts();
    if (system === null) return this.t('page.systemAccountUnnamed');
    const account = system.find((item) => item.role === role)?.account;
    return account ? this.t('page.systemAccount', { code: account.code, name: account.name }) : this.t('page.noSystemAccount');
  }

  private refText(ref: SupplierRef): string {
    return `${ref.code} ${ref.name}`;
  }

  private yesNo(value: boolean): string {
    return this.t(value ? 'page.yes' : 'page.no');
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
