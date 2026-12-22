import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { LabourFileResponse, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PayChangeActions } from './change-actions';
import { DECISION_TONE, type DecisionStatus, ownPaper } from './changes-rules';
import { DocumentDialog, type DocumentDialogData } from './document-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; documents: StaffDocumentResponse[] };

/**
 * The file's tab "Documentos" (UC-PRL-056..059, BR-PRL-047): contracts, paid leaves, unpaid absences and suspensions, newest first.
 * Who holds `payroll.employee` records one on an active file; who holds `payroll_change.approve` approves or rejects a pending one,
 * except whoever recorded it, whose buttons stay disabled with the reason. The days of an approved absence or suspension reach the
 * run (BR-PRL-005); a contract and a paid leave are records. Tells the page to reload after a decision (the count of pending papers).
 */
@Component({
  selector: 'bba-documents-panel',
  imports: [
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canRecord()) {
      <div class="actions">
        <bba-button
          variant="filled"
          icon="add"
          data-testid="record-document"
          [label]="'payroll.documents.record' | translate"
          [disabled]="dialogLock.running()"
          (clicked)="record()"
        />
      </div>
    }
    <bba-card [heading]="'payroll.documents.title' | translate">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.documents.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
        }
        @default {
          @if (documents().length === 0) {
            <bba-empty-state
              icon="description"
              data-testid="documents-none"
              [title]="'payroll.documents.noneTitle' | translate"
              [body]="'payroll.documents.noneBody' | translate"
            />
          } @else {
            <bba-table data-testid="documents" [label]="'payroll.documents.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'payroll.documents.columns.kind' | translate }}</th>
                  <th scope="col">{{ 'payroll.documents.columns.span' | translate }}</th>
                  <th scope="col" class="num hide-sm">{{ 'payroll.documents.columns.days' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.documents.columns.reference' | translate }}</th>
                  <th scope="col">{{ 'payroll.documents.columns.status' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'payroll.documents.columns.detail' | translate }}</th>
                  <th scope="col">{{ 'payroll.documents.columns.actions' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (doc of documents(); track doc.id) {
                  <tr data-testid="document-row" [attr.data-kind]="doc.kind" [attr.data-status]="doc.status">
                    <td>{{ 'payroll.documents.kind.' + doc.kind | translate }}</td>
                    <td class="cell-nowrap">{{ date(doc.dateFrom) }}{{ doc.dateTo !== doc.dateFrom ? ' - ' + date(doc.dateTo) : '' }}</td>
                    <td class="num hide-sm">{{ days(doc.days) }}</td>
                    <td class="hide-sm">{{ doc.reference }}</td>
                    <td class="cell-nowrap">
                      <bba-status-tag [tone]="tone(doc.status)" [label]="'payroll.decision.' + doc.status | translate" />
                    </td>
                    <td class="hide-sm" data-testid="document-detail">
                      @if (doc.status === 'RECHAZADO' || doc.status === 'DEVUELTA') {
                        {{ doc.rejectReason ?? '—' }}
                      }
                      @if (doc.resolvedAt) {
                        <span class="text-secondary">{{ instant(doc.resolvedAt) }}</span>
                      }
                    </td>
                    <td>
                      @if (doc.status === 'PENDIENTE' && session.can('payroll_change.approve')) {
                        <div class="row-actions">
                          <bba-button
                            variant="filled"
                            size="sm"
                            data-testid="approve-document"
                            [label]="'payroll.documents.approve.action' | translate"
                            [disabled]="own(doc) || dialogLock.running()"
                            (clicked)="approve(doc)"
                          />
                          <bba-button
                            variant="outlined"
                            tone="warn"
                            size="sm"
                            data-testid="reject-document"
                            [label]="'payroll.documents.reject.action' | translate"
                            [disabled]="own(doc) || dialogLock.running()"
                            (clicked)="reject(doc)"
                          />
                        </div>
                        @if (own(doc)) {
                          <p class="text-secondary note" data-testid="own-document">{{ 'payroll.documents.ownDocument' | translate }}</p>
                        }
                      }
                      @if (doc.status === 'DEVUELTA' && own(doc) && session.can('payroll.employee')) {
                        <bba-button
                          variant="filled"
                          size="sm"
                          data-testid="correct-document"
                          [label]="'payroll.requests.correct' | translate"
                          [disabled]="dialogLock.running()"
                          (clicked)="correct(doc)"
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
    .actions,
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .note {
      margin: var(--space-1) 0 0;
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
export class DocumentsPanel {
  readonly file = input.required<LabourFileResponse>();
  /** The page's read of the file, which counts the documents that wait. */
  readonly reloadFile = input.required<() => Promise<unknown>>();

  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly actions = inject(PayChangeActions);
  private readonly toast = inject(ToastService);
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly documents = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.documents : [];
  });
  protected readonly canRecord = computed(() => this.session.can('payroll.employee') && this.file().status === 'ACTIVO');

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

  protected days(thousandths: number): string {
    return formatQuantity(thousandths);
  }

  protected own(document: StaffDocumentResponse): boolean {
    return ownPaper(this.session.me()?.user?.id, document.recordedBy);
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const page = await firstValueFrom(this.api.listStaffDocuments({ query: { employeeId: this.file().id, size: 100 } }));
      this.load.set({ state: 'ready', documents: page.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-056. */
  protected async record(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const document = await firstValueFrom(
        this.dialog
          .open<DocumentDialog, DocumentDialogData, StaffDocumentResponse>(DocumentDialog, {
            ...dialogSize('md'),
            data: { file: this.file() },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (document) {
        this.toast.success('payroll.documents.done.recorded');
        await this.refresh();
      }
    });
  }

  /** UC-PRL-123: the recorder corrects the returned document and sends it again. */
  protected async correct(document: StaffDocumentResponse): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const sent = await firstValueFrom(
        this.dialog
          .open<DocumentDialog, DocumentDialogData, StaffDocumentResponse>(DocumentDialog, {
            ...dialogSize('md'),
            data: { file: this.file(), document },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (sent) {
        this.toast.success('payroll.documents.done.corrected');
        await this.refresh();
      }
    });
  }

  protected async approve(document: StaffDocumentResponse): Promise<void> {
    await this.actions.approveDocument(document, this.refresh);
  }

  protected async reject(document: StaffDocumentResponse): Promise<void> {
    await this.actions.rejectDocument(document, this.refresh);
  }

  private readonly refresh = (): Promise<unknown> => Promise.all([this.fetch(), this.reloadFile()()]);
}
