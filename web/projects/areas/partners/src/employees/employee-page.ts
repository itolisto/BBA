import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { EmployeeResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { type ApiError, OriginNav, SessionStore, toApiError, ActionLock } from '@bba/core';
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
  dialogSize,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { EmployeeDialog, type EmployeeDialogData } from './employee-dialog';
import { BANK_STATE_TONE, EMPLOYEE_STATUS_TONE, type EmployeeStatus, bankState, verifyBar } from './employee-rules';
import { runFromTrigger } from '../common/run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; employee: EmployeeResponse };

const REASON_LENGTH = 500;

/**
 * An employee's page (UC-SUP-011): its data and its bank details with the state of their verification (BR-SUP-023), and the actions
 * for who holds each permission: "Editar" (UC-SUP-013, `employee.update`), "Verificar datos bancarios" (UC-SUP-014,
 * `employee.verify`), shown disabled with its reason when the person set the details themselves or there is nothing to verify, and
 * "Desactivar" or "Reactivar" with a reason (UC-SUP-015, `employee.block`). The API decides; every action sends the version on
 * screen as `If-Match`, so it never applies to data the person did not see.
 */
@Component({
  selector: 'bba-employee-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    ReasonComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.employees.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.employees.list.title' | translate" [back]="backTo" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (employee(); as e) {
          <bba-page-header [title]="e.name" [subtitle]="e.code" [back]="backTo">
            <div meta>
              <bba-status-tag
                data-testid="employee-status"
                [tone]="statusTone(e.status)"
                [label]="'partners.employees.status.' + e.status | translate"
              />
              <bba-status-tag
                data-testid="employee-verification"
                [tone]="bankTone()"
                [label]="'partners.employees.bank.' + bank() | translate"
              />
            </div>
          </bba-page-header>

          @if (e.status === 'INACTIVO' && e.statusReason) {
            <bba-banner tone="warning" data-testid="status-reason">{{
              'partners.employees.page.inactive' | translate: { date: when(e.statusChangedAt), reason: e.statusReason }
            }}</bba-banner>
          }

          <div class="actions" data-testid="employee-actions">
            @if (session.can('employee.update')) {
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit"
                [label]="'partners.employees.page.edit' | translate"
                [disabled]="acting.running()"
                (clicked)="edit()"
              />
            }
            @if (session.can('employee.verify') && bar() !== 'verified' && bar() !== 'missing') {
              <bba-button
                variant="filled"
                icon="verified"
                data-testid="verify-bank"
                [label]="'partners.employees.page.verify' | translate"
                [disabled]="acting.running() || bar() !== null"
                (clicked)="verify()"
              />
            }
            @if (session.can('employee.block')) {
              @if (e.status === 'ACTIVO') {
                <bba-button
                  variant="outlined"
                  tone="warn"
                  icon="block"
                  data-testid="deactivate"
                  [label]="'partners.employees.page.deactivate' | translate"
                  [disabled]="acting.running()"
                  (clicked)="changeStatus('INACTIVO')"
                />
              } @else {
                <bba-button
                  variant="outlined"
                  icon="restart_alt"
                  data-testid="reactivate"
                  [label]="'partners.employees.page.reactivate' | translate"
                  [disabled]="acting.running()"
                  (clicked)="changeStatus('ACTIVO')"
                />
              }
            }
          </div>
          @if (session.can('employee.verify') && (bar() === 'self' || bar() === 'linked' || bar() === 'inactive')) {
            <bba-reason data-testid="verify-barred" [text]="'partners.employees.page.barred.' + bar()" />
          }

          <div class="sections">
            <bba-card [heading]="'partners.employees.page.general' | translate">
              <bba-key-value data-testid="general" [items]="general()" />
            </bba-card>
            <bba-card [heading]="'partners.employees.page.bank' | translate">
              <bba-key-value data-testid="bank" [items]="bankItems()" />
            </bba-card>
          </div>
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
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 22rem), 1fr));
      gap: var(--space-4);
    }
  `
})
export class EmployeePage {
  readonly id = input.required<string>();

  private readonly api = inject(SupApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  private readonly origin = inject(OriginNav);
  /** UX-2: back to the page the employee was opened from, else the employee list. */
  protected readonly backTo = this.origin.back({
    url: '/socios/empleados',
    label: this.translate.instant('partners.employees.list.title') as string
  });

  protected readonly load = signal<Load>({ state: 'loading' });
  /** An edit runs until the page shows what is stored: meanwhile every write of the page waits (GEN-10). */
  protected readonly acting = new ActionLock();
  protected readonly employee = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.employee : null;
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly bank = computed(() => (this.employee() ? bankState(this.employee()!) : 'NONE'));
  protected readonly bankTone = computed(() => BANK_STATE_TONE[this.bank()]);
  protected readonly bar = computed(() => (this.employee() ? verifyBar(this.employee()!, this.me()) : null));

  protected readonly general = computed<KeyValueItem[]>(() => {
    const e = this.employee();
    if (!e) return [];
    return [
      { label: this.t('fields.code'), value: e.code, mono: true },
      { label: this.t('fields.name'), value: e.name },
      { label: this.t('fields.cui'), value: e.cui, mono: true },
      { label: this.t('fields.nit'), value: e.nit ?? '—', mono: !!e.nit },
      { label: this.t('fields.user'), value: e.user ? (e.user.name ?? e.user.id) : this.t('page.noUser') }
    ];
  });

  protected readonly bankItems = computed<KeyValueItem[]>(() => {
    const e = this.employee();
    if (!e) return [];
    if (this.bank() === 'NONE') return [{ label: this.t('page.bankDetails'), value: this.t('bank.NONE') }];
    const byMe = (who: string | null | undefined) => (who && who === this.me() ? ` ${this.t('page.byYou')}` : '');
    return [
      { label: this.t('fields.bankName'), value: e.bankName ?? '—' },
      {
        label: this.t('fields.bankAccountType'),
        value: e.bankAccountType ? this.t(`accountType.${e.bankAccountType}`) : '—'
      },
      { label: this.t('fields.bankAccountNumber'), value: e.bankAccountNumber ?? '—', mono: true },
      { label: this.t('page.setAt'), value: `${this.when(e.bankDetailsSetAt)}${byMe(e.bankDetailsSetBy)}` },
      {
        label: this.t('page.verification'),
        value: e.bankVerified ? `${this.when(e.bankVerifiedAt)}${byMe(e.bankVerifiedBy)}` : this.t('page.waitsVerification'),
        tag: { tone: this.bankTone(), label: this.t(`bank.${this.bank()}`), testId: 'bank-state' }
      }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusTone(status: EmployeeStatus) {
    return EMPLOYEE_STATUS_TONE[status];
  }

  protected when(instant: string | null | undefined): string {
    return instant ? formatInstant(instant) : '—';
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', employee: await firstValueFrom(this.api.getEmployee({ path: { id: this.id() } })) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-SUP-013. */
  protected edit(): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<EmployeeDialog, EmployeeDialogData, EmployeeResponse>(EmployeeDialog, {
            ...dialogSize('md'),
            data: { employee: this.employee()! },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('partners.employees.dialog.saved');
      // A refused save may have reloaded the employee inside the dialog (412): the page shows what is stored now.
      await this.reload();
    });
  }

  /** UC-SUP-014: another person than whoever set the details (BR-SUP-023). */
  protected async verify(): Promise<void> {
    const e = this.employee()!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.employees.page.confirmVerify.title',
        message: 'partners.employees.page.confirmVerify.message',
        params: { name: e.name, bank: e.bankName, account: e.bankAccountNumber },
        confirmLabel: 'partners.employees.page.confirmVerify.confirm',
        icon: 'verified',
        action: () => firstValueFrom(this.api.verifyEmployeeBank({ path: { id: e.id }, header: { 'If-Match': `"${e.version}"` } })),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success('partners.employees.page.done.verified');
    else await this.reload();
  }

  /** UC-SUP-015: a reason each way. */
  protected async changeStatus(status: 'ACTIVO' | 'INACTIVO'): Promise<void> {
    const e = this.employee()!;
    const step = status === 'INACTIVO' ? 'deactivate' : 'reactivate';
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.employees.page.confirm.${step}.title`,
        message: `partners.employees.page.confirm.${step}.message`,
        params: { name: e.name },
        confirmLabel: `partners.employees.page.confirm.${step}.confirm`,
        icon: status === 'INACTIVO' ? 'block' : 'restart_alt',
        tone: status === 'INACTIVO' ? 'warn' : 'default',
        reason: { label: this.t('page.reason'), maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(
            this.api.changeEmployeeStatus(
              { path: { id: e.id }, header: { 'If-Match': `"${e.version}"` } },
              { status, reason: reason.trim() }
            )
          ),
        refresh: () => this.reload()
      })
    );
    if (done) this.toast.success(`partners.employees.page.done.${status}`);
    else await this.reload();
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.employees.${key}`, params) as string;
  }
}
