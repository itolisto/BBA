import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { FileChangeResponse, LabourFileResponse, PayChangeResponse, StaffDocumentResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ActionLock, type ApiError, OriginNav, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ButtonToggleGroupComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  type ToggleOption,
  dialogSize,
  formatDate,
  formatInstant
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { type Observable, firstValueFrom } from 'rxjs';
import { FileChangeDetail, type FileChangeDetailData } from '../files/file-change-detail';
import { runFromTrigger } from '../run-from-trigger';
import { PayChangeActions } from './change-actions';
import { ChangeDialog, type ChangeDialogData } from './change-dialog';
import { DECISION_TONE, type DecisionStatus, type RequestAction, type RequestType, changeValueText } from './changes-rules';
import { DocumentDialog, type DocumentDialogData } from './document-dialog';
import { FileChangeActions } from './file-change-actions';
import { RequestActionsComponent } from './request-actions';

/** One row of the list: a pay change, a file change or a staff document, with what the list shows of each. */
interface Row {
  readonly type: RequestType;
  readonly id: string;
  readonly status: string;
  readonly fileId: string;
  readonly code: string;
  readonly number: string | null;
  readonly summary: string;
  readonly author: string | null;
  readonly at: string;
  readonly note: string | null;
  readonly pay?: PayChangeResponse;
  readonly file?: FileChangeResponse;
  readonly doc?: StaffDocumentResponse;
}

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; rows: Row[] };

const TYPES: readonly RequestType[] = ['PAY', 'FILE', 'DOC'];
/** The status chips: each is the statuses of its own or of both vocabularies (a file change says `AUTORIZADA`, a pay change `APROBADO`). */
const STATUS_CHIPS: Readonly<Record<string, readonly string[]>> = {
  BORRADOR: ['BORRADOR'],
  PENDIENTE: ['PENDIENTE'],
  DEVUELTA: ['DEVUELTA'],
  AUTORIZADA: ['APROBADO', 'AUTORIZADA'],
  NO_AUTORIZADA: ['RECHAZADO', 'NO_AUTORIZADA'],
  DESCARTADA: ['DESCARTADA']
};
const PAGE = 200;

/**
 * "Cambios de sueldo y prestaciones" (`/nomina/cambios`, V338 nomCambiosGT; UC-PRL-115, UC-PRL-052, UC-PRL-057; BR-PRL-077..079): the pay
 * changes, the file changes and the staff documents together, drafts and returned ones included, newest first, narrowed by kind and
 * status. A row offers what the person's permissions and the request's status allow (`requestActions`): the proposer completes a
 * draft, corrects a returned request and discards a draft; Gerencia authorises, returns or closes a pending one, never its own. The
 * decisions run in the dialogs of `PayChangeActions` and `FileChangeActions`, which show the API's refusals (the stale values, a locked
 * run, a note that says nothing); the list reloads after each, and the rows' buttons wait while one action runs (GEN-10).
 */
@Component({
  selector: 'bba-payroll-changes-page',
  imports: [
    RouterLink,
    ButtonComponent,
    ButtonToggleGroupComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    PageHeaderComponent,
    RequestActionsComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.requests.title' | translate" [subtitle]="'payroll.requests.subtitle' | translate" />

    <div class="filters">
      <div class="filter-row">
        <span class="filter-label text-secondary" aria-hidden="true">{{ 'payroll.requests.filterTypeShort' | translate }}</span>
        <bba-button-toggle-group
          data-testid="filter-type"
          [label]="'payroll.requests.filterType' | translate"
          [options]="typeOptions()"
          [(selected)]="types"
        />
      </div>
      <div class="filter-row">
        <span class="filter-label text-secondary" aria-hidden="true">{{ 'payroll.requests.filterStatus' | translate }}</span>
        <bba-button-toggle-group
          data-testid="filter-status"
          [label]="'payroll.requests.filterStatus' | translate"
          [options]="statusOptions()"
          [(selected)]="statuses"
        />
      </div>
    </div>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.requests.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="fetch()" />
      }
      @default {
        @if (shown().length === 0) {
          <bba-empty-state
            icon="swap_horiz"
            data-testid="requests-none"
            [variant]="types().length + statuses().length > 0 ? 'filtered' : 'default'"
            [title]="'payroll.requests.noneTitle' | translate"
            [body]="(types().length + statuses().length > 0 ? 'payroll.requests.noneBody' : 'payroll.requests.noneEmptyBody') | translate"
            (clearFilters)="clearFilters()"
          />
          <p class="text-secondary hint">
            {{ 'payroll.requests.proposeFrom' | translate }}
            <a class="link" data-testid="requests-files" routerLink="/nomina/expedientes">{{ 'payroll.requests.goToFiles' | translate }}</a>
          </p>
        } @else {
          <bba-table data-testid="requests" [label]="'payroll.requests.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.requests.columns.type' | translate }}</th>
                <th scope="col">{{ 'payroll.approvals.columns.employee' | translate }}</th>
                <th scope="col">{{ 'payroll.requests.columns.request' | translate }}</th>
                <th scope="col">{{ 'payroll.requests.columns.status' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.requests.columns.note' | translate }}</th>
                <th scope="col">{{ 'payroll.approvals.columns.actions' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of shown(); track row.type + row.id) {
                <tr data-testid="request-row" [attr.data-type]="row.type" [attr.data-status]="row.status" [attr.data-code]="row.code">
                  <td>{{ 'payroll.requests.types.' + row.type | translate }}</td>
                  <td class="cell-nowrap">
                    <a
                      class="link mono"
                      data-testid="request-link"
                      [state]="origin.from()"
                      [routerLink]="['/nomina/expedientes', row.fileId]"
                      [queryParams]="{ vista: view(row) }"
                      >{{ row.code }}</a
                    >
                  </td>
                  <td data-testid="request-summary">
                    @if (row.file) {
                      <bba-button
                        variant="text"
                        size="sm"
                        data-testid="request-detail"
                        [label]="row.number ?? ''"
                        (clicked)="detail(row.file)"
                      />
                    }
                    {{ row.summary }}
                  </td>
                  <td class="cell-nowrap">
                    <bba-status-tag [tone]="tone(row.status)" [label]="'payroll.decision.' + row.status | translate" />
                  </td>
                  <td class="hide-sm" data-testid="request-note">{{ row.note ?? '—' }}</td>
                  <td>
                    <bba-request-actions
                      [type]="row.type"
                      [status]="row.status"
                      [author]="row.author"
                      [busy]="lock.running()"
                      (act)="run(row, $event)"
                    />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .filters {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .filter-row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .filter-label {
      min-inline-size: var(--space-8);
    }
    .hint {
      margin: 0;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class PayrollChangesPage implements OnInit {
  /** `?estado=`: the status chips to start with (the "Por atender" line opens it on `PENDIENTE`). */
  readonly estado = input<string | undefined>();

  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly pay = inject(PayChangeActions);
  private readonly fileChanges = inject(FileChangeActions);

  protected readonly load = signal<Load>({ state: 'loading' });
  /** One action of the rows at a time: from the first press, over the reads before its dialog, until the list is read again. */
  protected readonly lock = new ActionLock();
  protected readonly types = signal<readonly string[]>([]);
  protected readonly statuses = signal<readonly string[]>([]);
  private readonly rows = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.rows : [];
  });
  /** Each chip with how many requests it would show (the count of the whole list, not of the other filter). */
  protected readonly typeOptions = computed<ToggleOption[]>(() =>
    TYPES.map((type) => ({
      value: type,
      label: this.translate.instant('payroll.requests.chip', {
        name: this.translate.instant(`payroll.requests.types.${type}`),
        count: this.rows().filter((row) => row.type === type).length
      }) as string
    }))
  );
  protected readonly statusOptions = computed<ToggleOption[]>(() =>
    Object.keys(STATUS_CHIPS).map((status) => ({
      value: status,
      label: this.translate.instant('payroll.requests.chip', {
        name: this.translate.instant(`payroll.decision.${status}`),
        count: this.rows().filter((row) => STATUS_CHIPS[status].includes(row.status)).length
      }) as string
    }))
  );

  protected clearFilters(): void {
    this.types.set([]);
    this.statuses.set([]);
  }

  /** The rows the two filters leave: none chosen means all. */
  protected readonly shown = computed(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    const types = this.types();
    const statuses = this.statuses().flatMap((chip) => STATUS_CHIPS[chip] ?? []);
    return load.rows.filter(
      (row) => (types.length === 0 || types.includes(row.type)) && (statuses.length === 0 || statuses.includes(row.status))
    );
  });

  ngOnInit(): void {
    this.statuses.set((this.estado() ?? '').split(',').filter((chip) => chip in STATUS_CHIPS));
    void this.fetch();
  }

  protected tone(status: string) {
    return DECISION_TONE[status as DecisionStatus] ?? 'neutral';
  }

  /** The tab of the file where the request sits. */
  protected view(row: Row): string | null {
    return row.type === 'PAY' ? 'cambios' : row.type === 'DOC' ? 'documentos' : null;
  }

  protected async fetch(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const [pays, files, docs] = await Promise.all([
        this.drain((page) => this.api.listPayChanges({ query: { page, size: PAGE } })),
        this.drain((page) => this.api.listFileChanges({ query: { page, size: PAGE } })),
        this.drain((page) => this.api.listStaffDocuments({ query: { page, size: PAGE } }))
      ]);
      const rows = [...pays.map((c) => this.payRow(c)), ...files.map((c) => this.fileRow(c)), ...docs.map((c) => this.docRow(c))];
      rows.sort((a, b) => b.at.localeCompare(a.at));
      this.load.set({ state: 'ready', rows });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Every page of a list (at most ten of 200: the list is a working view, the API has its own filters). */
  private async drain<T>(read: (page: number) => Observable<{ items: T[]; page: { hasNext: boolean } }>): Promise<T[]> {
    const items: T[] = [];
    for (let page = 1; page <= 10; page++) {
      const answer = await firstValueFrom(read(page));
      items.push(...answer.items);
      if (!answer.page.hasNext) break;
    }
    return items;
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }

  private payRow(change: PayChangeResponse): Row {
    const value = changeValueText(change, (key) => this.t(`payroll.changes.${key}`));
    return {
      type: 'PAY',
      id: change.id,
      status: change.status,
      fileId: change.employeeId,
      code: change.employee.code,
      number: null,
      summary: `${this.t(`payroll.changes.kind.${change.kind}`)} · ${value} · ${formatDate(change.effectiveFrom)}`,
      author: change.proposedBy,
      at: change.proposedAt,
      note: change.rejectReason ?? change.decisionNote ?? null,
      pay: change
    };
  }

  private fileRow(change: FileChangeResponse): Row {
    const fields = Object.keys(change.after).map((name) => this.t(`payroll.fileChange.fields.${name}`));
    return {
      type: 'FILE',
      id: change.id,
      status: change.status,
      fileId: change.employeeId,
      code: change.employeeCode,
      number: change.number,
      summary: `${this.t(`payroll.fileChange.scope.${change.scope}`)} · ${fields.join(', ')}`,
      author: change.proposedBy,
      at: change.proposedAt,
      note: change.decisionNote ?? change.support ?? null,
      file: change
    };
  }

  private docRow(doc: StaffDocumentResponse): Row {
    const span = doc.dateTo !== doc.dateFrom ? `${formatDate(doc.dateFrom)} - ${formatDate(doc.dateTo)}` : formatDate(doc.dateFrom);
    return {
      type: 'DOC',
      id: doc.id,
      status: doc.status,
      fileId: doc.employeeId,
      code: doc.employee.code,
      number: null,
      summary: `${this.t(`payroll.documents.kind.${doc.kind}`)} · ${span} · ${doc.reference}`,
      author: doc.recordedBy,
      at: doc.recordedAt,
      note: doc.rejectReason ?? null,
      doc
    };
  }

  protected detail(change: FileChangeResponse): void {
    this.dialog.open<FileChangeDetail, FileChangeDetailData>(FileChangeDetail, { ...dialogSize('lg'), data: { id: change.id } });
  }

  protected async run(row: Row, action: RequestAction): Promise<void> {
    await runFromTrigger(this.lock, async () => {
      try {
        await this.perform(row, action);
      } catch (error) {
        this.toast.error(errorKey(toApiError(error).code));
      }
    });
  }

  private readonly refresh = (): Promise<void> => this.fetch();

  private async perform(row: Row, action: RequestAction): Promise<unknown> {
    if (row.pay) return this.runPay(row.pay, action);
    if (row.file) return this.runFile(row.file, action);
    return this.runDoc(row.doc!, action);
  }

  private runPay(change: PayChangeResponse, action: RequestAction): Promise<unknown> {
    switch (action) {
      case 'approve':
        return this.pay.approveChange(change, this.refresh);
      case 'return':
        return this.pay.returnChange(change, this.refresh);
      case 'close':
        return this.pay.rejectChange(change, this.refresh);
      case 'discard':
        return this.pay.discardChange(change, this.refresh);
      default:
        return this.openPayDialog(change);
    }
  }

  private runFile(change: FileChangeResponse, action: RequestAction): Promise<unknown> {
    switch (action) {
      case 'approve':
        return this.fileChanges.approve(change, this.refresh);
      case 'return':
        return this.fileChanges.giveBack(change, this.refresh);
      case 'close':
        return this.fileChanges.close(change, this.refresh);
      case 'discard':
        return this.fileChanges.discard(change, this.refresh);
      default:
        return this.labourFile(change.employeeId).then((file) => this.fileChanges.edit(file, this.refresh, change));
    }
  }

  private runDoc(doc: StaffDocumentResponse, action: RequestAction): Promise<unknown> {
    switch (action) {
      case 'approve':
        return this.pay.approveDocument(doc, this.refresh);
      case 'return':
        return this.pay.rejectDocument(doc, this.refresh);
      default:
        return this.openDocumentDialog(doc);
    }
  }

  private labourFile(id: string): Promise<LabourFileResponse> {
    return firstValueFrom(this.api.getLabourFile({ path: { id } }));
  }

  /** UC-PRL-121: the proposer completes the draft or corrects the returned change, in the dialog of the file's tab. */
  private async openPayDialog(change: PayChangeResponse): Promise<void> {
    const file = await this.labourFile(change.employeeId);
    // write-lock-ignore: called only from perform(), inside run()'s lock
    const saved = await firstValueFrom(
      this.dialog
        .open<ChangeDialog, ChangeDialogData, PayChangeResponse>(ChangeDialog, {
          ...dialogSize('md'),
          data: { file, change },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success(saved.status === 'BORRADOR' ? 'payroll.changes.done.drafted' : 'payroll.changes.done.sent');
    await this.fetch();
  }

  /** UC-PRL-123: the recorder corrects the returned document and sends it again. */
  private async openDocumentDialog(document: StaffDocumentResponse): Promise<void> {
    const file = await this.labourFile(document.employeeId);
    // write-lock-ignore: called only from perform(), inside run()'s lock
    const saved = await firstValueFrom(
      this.dialog
        .open<DocumentDialog, DocumentDialogData, StaffDocumentResponse>(DocumentDialog, {
          ...dialogSize('md'),
          data: { file, document },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('payroll.documents.done.corrected');
    await this.fetch();
  }
}
