import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { FileChangeResponse, LabourFileResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FileChangeActions } from '../changes/file-change-actions';
import { DECISION_TONE, type DecisionStatus, OPEN_STATUSES, type RequestAction } from '../changes/changes-rules';
import { RequestActionsComponent } from '../changes/request-actions';
import { FileChangeDetail, type FileChangeDetailData } from './file-change-detail';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; changes: FileChangeResponse[] };

/**
 * The file's requests to change its data (UC-PRL-115, UC-PRL-116; BR-PRL-077, BR-PRL-078): the open ones (a draft, a pending, a returned
 * request) in a banner, and the history of every request with its status and a link to its revisions and decision note. Its proposer
 * completes a draft, corrects a returned request or discards a draft; Gerencia decides from "Cambios de sueldo y prestaciones".
 * Tells the page to reload when a request moved, as an authorised one changes the file.
 */
@Component({
  selector: 'bba-file-changes-card',
  imports: [
    BannerComponent,
    ButtonComponent,
    CardComponent,
    ErrorStateComponent,
    RequestActionsComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (open().length > 0) {
      <bba-banner tone="warning" data-testid="file-change-open">{{
        'payroll.fileChange.openBanner' | translate: { count: open().length }
      }}</bba-banner>
    }
    @if (load().state !== 'ready' || changes().length > 0) {
      <bba-card [heading]="'payroll.fileChange.history' | translate">
        @switch (load().state) {
          @case ('loading') {
            <bba-spinner [label]="'payroll.fileChange.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
          }
          @default {
            @if (changes().length > 0) {
              <bba-table data-testid="file-changes" [label]="'payroll.fileChange.history' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.fileChange.detail.number' | translate }}</th>
                    <th scope="col">{{ 'payroll.fileChange.detail.scope' | translate }}</th>
                    <th scope="col">{{ 'payroll.fileChange.detail.state' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.fileChange.detail.revision' | translate }}</th>
                    <th scope="col" class="hide-sm">{{ 'payroll.fileChange.detail.note' | translate }}</th>
                    <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (change of changes(); track change.id) {
                    <tr data-testid="file-change-row" [attr.data-scope]="change.scope" [attr.data-status]="change.status">
                      <td class="cell-nowrap">
                        <bba-button
                          variant="text"
                          size="sm"
                          data-testid="file-change-open-detail"
                          [label]="change.number"
                          (clicked)="detail(change)"
                        />
                      </td>
                      <td>{{ 'payroll.fileChange.scope.' + change.scope | translate }}</td>
                      <td class="cell-nowrap">
                        <bba-status-tag [tone]="tone(change.status)" [label]="'payroll.decision.' + change.status | translate" />
                      </td>
                      <td class="hide-sm">{{ change.revision }}</td>
                      <td class="hide-sm" data-testid="file-change-note">
                        {{ change.decisionNote ?? change.support ?? '—' }}
                        @if (change.decidedAt) {
                          <span class="text-secondary"> · {{ instant(change.decidedAt) }}</span>
                        }
                      </td>
                      <td>
                        <bba-request-actions
                          type="FILE"
                          [status]="change.status"
                          [author]="change.proposedBy"
                          [busy]="dialogLock.running()"
                          (act)="run(change, $event)"
                        />
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      </bba-card>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class FileChangesCard {
  readonly file = input.required<LabourFileResponse>();
  /** The page's read of the file: an authorised request has changed it. */
  readonly reloadFile = input.required<() => Promise<unknown>>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly actions = inject(FileChangeActions);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly changes = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.changes : [];
  });
  protected readonly open = computed(() => this.changes().filter((change) => OPEN_STATUSES.includes(change.status)));

  constructor() {
    effect(() => {
      this.file();
      untracked(() => void this.fetch());
    });
  }

  protected tone(status: string) {
    return DECISION_TONE[status as DecisionStatus] ?? 'neutral';
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const page = await firstValueFrom(this.api.listFileChanges({ query: { employeeId: this.file().id, size: 100 } }));
      this.load.set({ state: 'ready', changes: page.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected detail(change: FileChangeResponse): void {
    this.dialog.open<FileChangeDetail, FileChangeDetailData>(FileChangeDetail, { ...dialogSize('lg'), data: { id: change.id } });
  }

  protected async run(change: FileChangeResponse, action: RequestAction): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const refresh = () => Promise.all([this.fetch(), this.reloadFile()()]);
      switch (action) {
        case 'approve':
          await this.actions.approve(change, refresh);
          break;
        case 'return':
          await this.actions.giveBack(change, refresh);
          break;
        case 'close':
          await this.actions.close(change, refresh);
          break;
        case 'discard':
          await this.actions.discard(change, refresh);
          break;
        default:
          await this.actions.edit(this.file(), refresh, change);
      }
    });
  }
}
