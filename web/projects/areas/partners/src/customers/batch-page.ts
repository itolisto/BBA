import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { BatchDecisionResponse, CustomerBatchResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { STATUS_TONE } from './customer-rules';
import { BATCH_STATE_TONE, REASON_LENGTH, batchState, batchToken } from './roster-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; batch: CustomerBatchResponse };
type Step = 'VALIDATION' | 'APPROVAL';

/**
 * A roster batch (UC-CLI-016) and its bulk decisions (UC-CLI-012, UC-CLI-017, UC-CLI-018): the counts, the members with the step each waits at, and
 * "Validar lote" (`customer.review`), "Aprobar lote" (`customer.approve`) and "Rechazar lote" at the step the person may take. Each
 * action names how many members it acts on; the members left out are listed after it. The `If-Match` is the batch's read token, the
 * sum of its members' versions (UC-CLI-016). V231's navy workspace, as the tray.
 */
@Component({
  selector: 'bba-customer-batch-page',
  host: { class: 'navy-workspace' },
  imports: [
    RouterLink,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KpiTileComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    StatusTagComponent,
    BannerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'partners.batches.loadingOne' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'partners.batches.title' | translate" [back]="backTo" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <bba-page-header
          [title]="batch()!.sourceLabel"
          [subtitle]="'partners.batches.subtitle' | translate: { at: instant(batch()!.createdAt), by: batch()!.createdByName ?? '—' }"
          [back]="backTo"
        />
        <!-- PARTNERS-10: the decisions sit on the page, not in the navy header, where an outlined red button had no contrast. -->
        <div class="actions" data-testid="batch-actions">
          @if (canValidate()) {
            <bba-button
              data-testid="validate-batch"
              variant="filled"
              icon="fact_check"
              [label]="'partners.batches.validate' | translate"
              (clicked)="decide('VALIDATION')"
            />
          }
          @if (canApprove()) {
            <bba-button
              data-testid="approve-batch"
              variant="filled"
              icon="verified"
              [label]="'partners.batches.approve' | translate"
              (clicked)="decide('APPROVAL')"
            />
          }
          @if (rejectStep()) {
            <bba-button
              data-testid="reject-batch"
              variant="outlined"
              tone="warn"
              icon="close"
              [label]="'partners.batches.reject' | translate"
              (clicked)="reject()"
            />
          }
        </div>
        <div class="tiles">
          <bba-kpi-tile [label]="'partners.batches.rows' | translate" [value]="count(batch()!.rowCount)" />
          <bba-kpi-tile
            data-testid="tile-validation"
            [label]="'partners.batches.atValidation' | translate"
            [value]="count(batch()!.atValidation)"
          />
          <bba-kpi-tile
            data-testid="tile-approval"
            [label]="'partners.batches.atApproval' | translate"
            [value]="count(batch()!.atApproval)"
          />
          <bba-kpi-tile data-testid="tile-active" [label]="'partners.batches.active' | translate" [value]="count(batch()!.counts.active)" />
          <bba-kpi-tile [label]="'partners.batches.rejected' | translate" [value]="count(batch()!.counts.rejected)" />
        </div>
        @if (unqualified().length > 0) {
          <bba-banner tone="danger" data-testid="unqualified">
            {{ 'partners.batches.unqualified' | translate: { count: count(unqualified().length) } }}
            <ul class="left-out">
              @for (item of unqualified(); track item.code) {
                <li>{{ item.code }}: {{ missingText(item.missing) }}</li>
              }
            </ul>
          </bba-banner>
        }
        @if (leftOut().length > 0) {
          <bba-banner tone="info" data-testid="left-out">
            {{ 'partners.batches.leftOut' | translate: { count: count(leftOut().length) } }}
            <ul class="left-out">
              @for (item of leftOut(); track item.code) {
                <li>{{ item.code }}: {{ 'partners.batches.leftOutReason.' + item.reason | translate }}</li>
              }
            </ul>
          </bba-banner>
        }
        <bba-card [heading]="'partners.batches.members' | translate">
          <bba-table data-testid="members" [label]="'partners.batches.members' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'partners.list.code' | translate }}</th>
                <th scope="col">{{ 'partners.batches.employeeCode' | translate }}</th>
                <th scope="col">{{ 'partners.customers.list.customer' | translate }}</th>
                <th scope="col">{{ 'partners.batches.document' | translate }}</th>
                <th scope="col">{{ 'partners.list.status' | translate }}</th>
                <th scope="col">{{ 'partners.batches.step' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (member of batch()!.members ?? []; track member.id) {
                <tr data-testid="member" [attr.data-code]="member.employeeCode">
                  <td class="mono cell-nowrap">{{ member.code }}</td>
                  <td class="mono">{{ member.employeeCode ?? '—' }}</td>
                  <th scope="row">
                    <a class="link name" [routerLink]="['/socios/clientes', member.id]" [state]="origin.from()">{{ member.legalName }}</a>
                  </th>
                  <td class="mono">{{ member.idKind }} {{ member.nit }}</td>
                  <td>
                    <bba-status-tag
                      data-testid="member-status"
                      [tone]="tone(member.status)"
                      [label]="'partners.status.' + member.status | translate"
                    />
                  </td>
                  <td class="text-secondary">
                    {{
                      member.batchStep
                        ? ('partners.batches.stepOf.' + member.batchStep | translate)
                        : ('partners.batches.alone' | translate)
                    }}
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        </bba-card>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr));
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .left-out {
      margin: var(--space-2) 0 0;
      padding-left: var(--space-5);
    }
  `
})
export class CustomerBatchPage {
  readonly id = input.required<string>();

  private readonly api = inject(CliApi);
  protected readonly origin = inject(OriginNav);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);
  /** UX-2: back to the page the batch was opened from, else the tray's tab of batches. */
  protected readonly backTo = this.origin.back({
    url: '/socios/clientes/aprobaciones/lotes',
    label: this.translate.instant('partners.customers.tray.title') as string
  });

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly leftOut = signal<BatchDecisionResponse['leftOut']>([]);
  /** UC-CLI-012 E3, UC-CLI-017 E3: the members BR-CLI-010 still stops (`CLI_NOT_QUALIFIED`'s `members`), shown after the dialog. */
  protected readonly unqualified = signal<readonly { code: string; missing: readonly string[] }[]>([]);
  protected readonly batch = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.batch : null;
  });
  protected readonly canValidate = computed(() => this.session.can('customer.review') && (this.batch()?.atValidation ?? 0) > 0);
  protected readonly canApprove = computed(() => this.session.can('customer.approve') && (this.batch()?.atApproval ?? 0) > 0);
  /** The step "Rechazar lote" names: the one the person may take, validation first. */
  protected readonly rejectStep = computed<Step | null>(() => (this.canValidate() ? 'VALIDATION' : this.canApprove() ? 'APPROVAL' : null));

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected tone(status: string) {
    return STATUS_TONE[status as keyof typeof STATUS_TONE] ?? 'neutral';
  }

  protected stateTone() {
    return BATCH_STATE_TONE[batchState(this.batch()!)];
  }

  protected instant(value: string): string {
    return formatInstant(value);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  /** UC-CLI-012, UC-CLI-017: "Validar lote" or "Aprobar lote", confirmed with the count it acts on. */
  protected async decide(step: Step): Promise<void> {
    const batch = this.batch()!;
    const token = batchToken(batch.members ?? []);
    const action = step === 'VALIDATION' ? 'validate' : 'approve';
    let answer: BatchDecisionResponse | null = null;
    // write-lock-ignore: the action answers the batch and settle() shows it in the same turn the dialog closes
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: `partners.batches.confirm.${action}.title`,
        message: `partners.batches.confirm.${action}.message`,
        params: { count: formatCount(step === 'VALIDATION' ? batch.atValidation : batch.atApproval), label: batch.sourceLabel },
        confirmLabel: `partners.batches.confirm.${action}.confirm`,
        icon: step === 'VALIDATION' ? 'fact_check' : 'verified',
        action: async () => {
          const params = { path: { id: batch.id }, header: { 'If-Match': token } };
          answer = await this.watched(
            firstValueFrom(step === 'VALIDATION' ? this.api.validateCustomerBatch(params) : this.api.approveCustomerBatch(params))
          );
        }
      })
    );
    await this.settle(done, answer, `partners.batches.done.${action}`);
  }

  /** UC-CLI-018: one reason for the members at the step the person may take. */
  protected async reject(): Promise<void> {
    const batch = this.batch()!;
    const step = this.rejectStep()!;
    const token = batchToken(batch.members ?? []);
    let answer: BatchDecisionResponse | null = null;
    // write-lock-ignore: the action answers the batch and settle() shows it in the same turn the dialog closes
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.batches.confirm.reject.title',
        message: 'partners.batches.confirm.reject.message',
        params: { count: formatCount(step === 'VALIDATION' ? batch.atValidation : batch.atApproval), label: batch.sourceLabel },
        tone: 'warn',
        confirmLabel: 'partners.batches.confirm.reject.confirm',
        icon: 'close',
        reason: { label: 'partners.page.confirm.reject.reason', maxLength: REASON_LENGTH },
        action: async (reason) => {
          answer = await firstValueFrom(
            this.api.rejectCustomerBatch({ path: { id: batch.id }, header: { 'If-Match': token } }, { step, reason })
          );
        }
      })
    );
    await this.settle(done, answer, 'partners.batches.done.reject');
  }

  /** A refusal goes on to the dialog's error line; `CLI_NOT_QUALIFIED` also names its members on the page. */
  private async watched<T>(request: Promise<T>): Promise<T> {
    this.unqualified.set([]);
    try {
      return await request;
    } catch (error) {
      const failure = toApiError(error);
      if (failure.code === 'CLI_NOT_QUALIFIED' && Array.isArray(failure.params['members'])) {
        this.unqualified.set(failure.params['members'] as { code: string; missing: string[] }[]);
      }
      throw error;
    }
  }

  protected missingText(missing: readonly string[]): string {
    return missing.map((code) => this.label(`partners.customers.missing.${code}`)).join(', ');
  }

  private async settle(done: unknown, answer: BatchDecisionResponse | null, message: string): Promise<void> {
    if (!done || answer === null) {
      // A refusal is shown in the dialog; a stale batch is reloaded either way.
      await this.reload();
      return;
    }
    const decided: BatchDecisionResponse = answer;
    this.unqualified.set([]);
    this.toast.success(message, { count: formatCount(decided.acted) });
    this.leftOut.set(decided.leftOut);
    this.load.set({ state: 'ready', batch: decided.batch });
  }

  protected async reload(): Promise<void> {
    try {
      const batch = await firstValueFrom(this.api.getCustomerBatch({ path: { id: this.id() } }));
      this.load.set({ state: 'ready', batch });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected label(key: string): string {
    return this.translate.instant(key) as string;
  }
}
