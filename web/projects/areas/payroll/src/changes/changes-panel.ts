import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { LabourFileResponse, PayChangeResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { ChangeDialog, type ChangeDialogData } from './change-dialog';
import { PayChangeActions } from './change-actions';
import { type ChangeKind, DECISION_TONE, type DecisionStatus, OPEN_STATUSES, changeValueText, ownPaper } from './changes-rules';

type History = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; changes: PayChangeResponse[] };

/**
 * The file's tab "Cambios de pago" (UC-PRL-051..054, UC-PRL-005): the one pending change with its approve and reject, the concepts in
 * force today and the changes decided, newest first. The value paid stays the previous one until a second person approves (BR-PRL-042),
 * so the tab says so. Who holds `payroll.employee` proposes (an active file with no change pending); who holds `payroll_change.approve`
 * approves or rejects, except the proposer, whose buttons stay disabled with the reason. Tells the page to reload after each decision.
 */
@Component({
  selector: 'bba-changes-panel',
  imports: [
    BannerComponent,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    KeyValueComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canPropose()) {
      <div class="actions">
        <bba-button
          variant="filled"
          icon="add"
          data-testid="propose-change"
          [label]="'payroll.changes.propose' | translate"
          [disabled]="!!file().pendingChange || !!openChange()"
          (clicked)="propose()"
        />
        @if (file().pendingChange || openChange()) {
          <span class="text-secondary" data-testid="propose-blocked">{{ 'payroll.changes.proposeBlocked' | translate }}</span>
        }
      </div>
    }

    @if (file().pendingChange; as pending) {
      <bba-card [heading]="'payroll.changes.pending' | translate">
        <bba-banner tone="warning" data-testid="pending-note">{{ 'payroll.changes.pendingNote' | translate }}</bba-banner>
        <bba-key-value data-testid="pending-change" [items]="pendingItems()" />
        @if (session.can('payroll_change.approve')) {
          <div class="actions decide">
            <bba-button
              variant="filled"
              icon="task_alt"
              data-testid="approve-change"
              [label]="'payroll.changes.approve.action' | translate"
              [disabled]="own()"
              (clicked)="approve(pending)"
            />
            <bba-button
              variant="outlined"
              icon="undo"
              data-testid="return-change"
              [label]="'payroll.changes.return.action' | translate"
              [disabled]="own()"
              (clicked)="giveBack(pending)"
            />
            <bba-button
              variant="outlined"
              tone="warn"
              icon="close"
              data-testid="reject-change"
              [label]="'payroll.changes.reject.action' | translate"
              [disabled]="own()"
              (clicked)="reject(pending)"
            />
          </div>
          @if (own()) {
            <p class="text-secondary note" data-testid="own-change">{{ 'payroll.changes.ownChange' | translate }}</p>
          }
        }
      </bba-card>
    }

    <bba-card [heading]="'payroll.changes.concepts' | translate">
      @if (file().concepts.length === 0) {
        <p class="text-secondary note" data-testid="concepts-none">{{ 'payroll.changes.conceptsNone' | translate }}</p>
      } @else {
        <bba-table data-testid="concepts" [label]="'payroll.changes.concepts' | translate">
          <thead>
            <tr>
              <th scope="col">{{ 'payroll.changes.columns.kind' | translate }}</th>
              <th scope="col" class="num">{{ 'payroll.changes.columns.value' | translate }}</th>
              <th scope="col">{{ 'payroll.changes.columns.validFrom' | translate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (concept of file().concepts; track concept.changeId) {
              <tr data-testid="concept-row" [attr.data-kind]="concept.kind">
                <td>{{ 'payroll.changes.kind.' + concept.kind | translate }}</td>
                <td class="num">{{ conceptValue(concept) }}</td>
                <td class="cell-nowrap">{{ date(concept.validFrom) }}</td>
              </tr>
            }
          </tbody>
        </bba-table>
      }
    </bba-card>

    <bba-card [heading]="'payroll.changes.history' | translate">
      @switch (history().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.changes.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(history()).error" (retry)="fetch()" />
        }
        @default {
          @if (decided().length === 0) {
            <bba-empty-state icon="history" data-testid="history-none" [title]="'payroll.changes.historyNone' | translate" />
          } @else {
            <bba-table data-testid="changes" [label]="'payroll.changes.history' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.changes.columns.validFrom' | translate }}</th>
                  <th scope="col">{{ 'payroll.changes.columns.kind' | translate }}</th>
                  <th scope="col" class="num">{{ 'payroll.changes.columns.value' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'payroll.changes.columns.previous' | translate }}</th>
                  <th scope="col">{{ 'payroll.changes.columns.status' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.changes.columns.detail' | translate }}</th>
                  <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (change of decided(); track change.id) {
                  <tr data-testid="change-row" [attr.data-kind]="change.kind" [attr.data-status]="change.status">
                    <td class="cell-nowrap">{{ date(change.effectiveFrom) }}</td>
                    <td>{{ 'payroll.changes.kind.' + change.kind | translate }}</td>
                    <td class="num" data-testid="change-value">{{ changeValue(change) }}</td>
                    <td class="num hide-sm">
                      {{ change.previousAmount === null || change.previousAmount === undefined ? '—' : money(change.previousAmount) }}
                    </td>
                    <td class="cell-nowrap">
                      <bba-status-tag [tone]="tone(change.status)" [label]="'payroll.decision.' + change.status | translate" />
                    </td>
                    <td class="hide-sm" data-testid="change-detail">
                      {{ change.status === 'RECHAZADO' || change.status === 'DEVUELTA' ? (change.rejectReason ?? '—') : change.support }}
                      @if (change.resolvedAt) {
                        <span class="text-secondary"> · {{ instant(change.resolvedAt) }}</span>
                      }
                    </td>
                    <td>
                      @if (mine(change) && change.status === 'BORRADOR') {
                        <div class="actions">
                          <bba-button
                            variant="filled"
                            size="sm"
                            data-testid="complete-change"
                            [label]="'payroll.requests.complete' | translate"
                            (clicked)="edit(change)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            data-testid="discard-change"
                            [label]="'payroll.requests.discard' | translate"
                            (clicked)="discard(change)"
                          />
                        </div>
                      }
                      @if (mine(change) && change.status === 'DEVUELTA') {
                        <bba-button
                          variant="filled"
                          size="sm"
                          data-testid="correct-change"
                          [label]="'payroll.requests.correct' | translate"
                          (clicked)="edit(change)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2);
    }
    .decide {
      margin-top: var(--space-3);
    }
    .note {
      margin: var(--space-3) 0 0;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class ChangesPanel {
  readonly file = input.required<LabourFileResponse>();
  /** The page reloads the file: a decision moves its pending change, its concepts and, for a salary, its salaries. */
  readonly changed = output<void>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly actions = inject(PayChangeActions);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);

  protected readonly history = signal<History>({ state: 'loading' });
  protected readonly decided = computed(() => {
    const history = this.history();
    return history.state === 'ready' ? history.changes.filter((change) => change.status !== 'PENDIENTE') : [];
  });
  /** A draft, a pending or a returned change holds the employee's one open slot (BR-PRL-078). */
  protected readonly openChange = computed(() => {
    const history = this.history();
    return history.state === 'ready' ? (history.changes.find((change) => OPEN_STATUSES.includes(change.status)) ?? null) : null;
  });
  protected readonly canPropose = computed(() => this.session.can('payroll.employee') && this.file().status === 'ACTIVO');
  protected readonly own = computed(() => ownPaper(this.session.me()?.user?.id, this.file().pendingChange?.proposedBy));

  protected readonly pendingItems = computed<KeyValueItem[]>(() => {
    const change = this.file().pendingChange;
    if (!change) return [];
    const items: KeyValueItem[] = [
      { label: this.t('columns.kind'), value: this.t(`kind.${change.kind}`) },
      { label: this.t('columns.value'), value: this.changeValue(change) },
      {
        label: this.t('columns.previous'),
        value: change.previousAmount === null || change.previousAmount === undefined ? '—' : formatMoney(change.previousAmount)
      },
      { label: this.t('columns.validFrom'), value: formatDate(change.effectiveFrom) },
      { label: this.t('columns.support'), value: change.support },
      { label: this.t('columns.proposedAt'), value: formatInstant(change.proposedAt) }
    ];
    if (change.kind === 'PRESTAMO' && change.principal !== null && change.principal !== undefined)
      items.splice(2, 0, { label: this.t('columns.principal'), value: formatMoney(change.principal) });
    if (change.kind === 'INCENTIVO_PRODUCTIVIDAD')
      items.push(
        { label: this.t('columns.agreement'), value: change.agreement ?? '—' },
        { label: this.t('columns.indicator'), value: change.indicator ?? '—' }
      );
    return items;
  });

  constructor() {
    effect(() => {
      this.file();
      untracked(() => void this.fetch());
    });
  }

  protected tone(status: string) {
    return DECISION_TONE[status as DecisionStatus];
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected changeValue(change: { kind: string; amount: number; optIn?: boolean | null }): string {
    return changeValueText(change, (key) => this.t(key));
  }

  protected conceptValue(concept: { kind: string; amount: number; optIn?: boolean | null }): string {
    return this.changeValue(concept);
  }

  protected async fetch(): Promise<void> {
    if (this.history().state !== 'ready') this.history.set({ state: 'loading' });
    try {
      const page = await firstValueFrom(this.api.listPayChanges({ query: { employeeId: this.file().id, size: 100 } }));
      this.history.set({ state: 'ready', changes: page.items });
    } catch (error) {
      this.history.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-051: a proposed change waits for the approval; the date applied may be later than the one asked (A2). */
  protected async propose(kind: ChangeKind = 'SUELDO'): Promise<void> {
    await this.open({ file: this.file(), kind }, 'payroll.changes.done.proposed');
  }

  /** UC-PRL-121: the proposer completes a draft or corrects a returned change and sends it. */
  protected async edit(change: PayChangeResponse): Promise<void> {
    await this.open({ file: this.file(), change }, 'payroll.changes.done.sent');
  }

  private async open(data: ChangeDialogData, done: string): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<ChangeDialog, ChangeDialogData, PayChangeResponse>(ChangeDialog, {
          ...dialogSize('md'),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (saved) {
      this.toast.success(saved.status === 'BORRADOR' ? 'payroll.changes.done.drafted' : done);
      this.changed.emit();
      await this.fetch();
    }
  }

  protected mine(change: PayChangeResponse): boolean {
    return this.session.can('payroll.employee') && ownPaper(this.session.me()?.user?.id, change.proposedBy);
  }

  protected async giveBack(change: PayChangeResponse): Promise<void> {
    if (await this.actions.returnChange(change)) this.changed.emit();
  }

  protected async discard(change: PayChangeResponse): Promise<void> {
    if (await this.actions.discardChange(change)) {
      this.changed.emit();
      await this.fetch();
    }
  }

  protected async approve(change: PayChangeResponse): Promise<void> {
    if (await this.actions.approveChange(change)) this.changed.emit();
  }

  protected async reject(change: PayChangeResponse): Promise<void> {
    if (await this.actions.rejectChange(change)) this.changed.emit();
  }

  private t(key: string): string {
    return this.translate.instant(`payroll.changes.${key}`) as string;
  }
}
