import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import type { CustomerBatchResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { IdempotencyKey, OriginNav, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  FieldComponent,
  FileUploadComponent,
  PageHeaderComponent,
  ReasonComponent,
  TableComponent,
  decodeBytes,
  formatCount,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LABEL_LENGTH, MAX_ROWS, ROSTER_TEMPLATE, type RosterFile, type RosterRow, readRosterCsv, rowErrors } from './roster-rules';

/** A file of 500 rows is far below this; a bigger one is not a roster. */
const MAX_FILE_BYTES = 2 * 1024 * 1024;

type Chosen =
  | { kind: 'none' }
  | { kind: 'problem'; key: string; params: Record<string, unknown> }
  | { kind: 'rows'; name: string; rows: readonly RosterRow[] };

/**
 * "Cargar padrón" (UC-CLI-010): the client's roster CSV read in the browser (nothing is uploaded but its rows), each row shown
 * with what the browser found and, after a refusal, what the server said about it (`rows[n].field`); "Cargar" sends every row with
 * one `Idempotency-Key` for the page's life. All or none (BR-CLI-014): a refusal loads nothing. Only
 * invented names belong in a test or a demo file.
 */
@Component({
  selector: 'bba-roster-load-page',
  host: { class: 'navy-workspace' },
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    FieldComponent,
    FileUploadComponent,
    BannerComponent,
    ReasonComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'partners.roster.title' | translate" [subtitle]="'partners.roster.subtitle' | translate" [back]="backTo">
      <div actions>
        <bba-button variant="text" icon="download" [label]="'partners.roster.template' | translate" (clicked)="downloadTemplate()" />
      </div>
    </bba-page-header>
    <bba-card>
      <div class="form">
        <bba-field
          data-testid="roster-label"
          [label]="'partners.roster.label' | translate"
          [control]="label"
          [maxLength]="labelLength"
          [hint]="'partners.roster.labelHint' | translate"
        />
        <bba-file-upload
          data-testid="roster-file"
          [label]="'partners.roster.file' | translate"
          [hint]="'partners.roster.fileHint' | translate: { max: count(maxRows) }"
          accept=".csv,text/csv"
          [extensions]="['csv']"
          [maxBytes]="maxBytes"
          (fileChange)="fileChosen($event)"
        />
      </div>
    </bba-card>
    @if (chosen().kind === 'problem') {
      <bba-banner tone="danger" data-testid="file-problem">{{ $any(chosen()).key | translate: $any(chosen()).params }}</bba-banner>
    }
    @if (failure()) {
      <bba-banner tone="danger" data-testid="load-failure">{{ failure()!.key | translate: failure()!.params }}</bba-banner>
    }
    @if (chosen().kind === 'rows') {
      <bba-card [heading]="'partners.roster.rows' | translate: { count: count(rows().length) }">
        <bba-table data-testid="roster-rows" [label]="'partners.roster.rows' | translate: { count: count(rows().length) }">
          <thead>
            <tr>
              <th scope="col" class="num">{{ 'partners.roster.line' | translate }}</th>
              <th scope="col">{{ 'partners.batches.employeeCode' | translate }}</th>
              <th scope="col">{{ 'partners.customers.list.customer' | translate }}</th>
              <th scope="col">{{ 'partners.batches.document' | translate }}</th>
              <th scope="col">{{ 'partners.roster.verified' | translate }}</th>
              <th scope="col" class="num">{{ 'partners.roster.credit' | translate }}</th>
              <th scope="col">{{ 'partners.roster.problems' | translate }}</th>
            </tr>
          </thead>
          <tbody>
            @for (row of rows(); track row.line; let i = $index) {
              <tr data-testid="roster-row" [class.refused]="problems(row, i).length > 0">
                <td class="num">{{ row.line }}</td>
                <td class="mono">{{ row.request.employeeCode }}</td>
                <th scope="row">{{ row.request.legalName }}</th>
                <td class="mono">{{ row.request.idKind }} {{ row.request.nit }}</td>
                <td>{{ (row.request.fiscalVerified ? 'partners.roster.yes' : 'partners.roster.no') | translate }}</td>
                <td class="num">{{ credit(row) }}</td>
                <td data-testid="row-problems" class="problems">{{ problems(row, i).join(' · ') }}</td>
              </tr>
            }
          </tbody>
        </bba-table>
      </bba-card>
    }
    <div class="actions">
      <bba-reason data-testid="send-reason" [text]="blockReason()" />
      <bba-button
        data-testid="send-roster"
        variant="filled"
        icon="upload"
        [label]="'partners.roster.send' | translate: { count: count(rows().length) }"
        [loading]="saving()"
        [disabled]="!sendable()"
        (clicked)="send()"
      />
    </div>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(18rem, 1fr));
      gap: var(--space-4);
      align-items: start;
    }
    .problems {
      color: var(--danger);
    }
    .actions {
      display: flex;
      justify-content: flex-end;
    }
  `
})
export class RosterLoadPage {
  private readonly api = inject(CliApi);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  /** UX-2: back to the page the roster load was opened from, else the batches tab. */
  protected readonly backTo = this.origin.back({
    url: '/socios/clientes/aprobaciones/lotes',
    label: this.translate.instant('partners.customers.tray.title') as string
  });

  protected readonly labelLength = LABEL_LENGTH;
  protected readonly maxRows = MAX_ROWS;
  protected readonly maxBytes = MAX_FILE_BYTES;
  protected readonly label = new FormControl('', {
    nonNullable: true,
    validators: [Validators.required, Validators.maxLength(LABEL_LENGTH)]
  });
  protected readonly chosen = signal<Chosen>({ kind: 'none' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The server's refusals by row index (UC-CLI-010 E2, E3). */
  private readonly refusals = signal<Map<number, { field: string; code: string }[]>>(new Map());
  private readonly labelValue = signal('');
  private readonly key = new IdempotencyKey();

  protected readonly rows = computed<readonly RosterRow[]>(() => {
    const chosen = this.chosen();
    return chosen.kind === 'rows' ? chosen.rows : [];
  });
  protected readonly sendable = computed(
    () => !this.saving() && this.labelValue().trim() !== '' && this.rows().length > 0 && this.rows().every((row) => row.issues.length === 0)
  );

  /** UX-1: why "Cargar" is disabled, in the order the person fixes it. */
  protected readonly blockReason = computed(() => {
    if (this.saving() || this.sendable()) return null;
    if (this.labelValue().trim() === '') return 'partners.roster.blockedLabel';
    if (this.rows().length === 0) return 'partners.roster.blockedFile';
    return 'partners.roster.blockedIssues';
  });

  constructor() {
    this.label.valueChanges.subscribe((value) => this.labelValue.set(value));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected credit(row: RosterRow): string {
    const { creditLimit, creditDays } = row.request;
    if (!creditLimit && !creditDays) return this.t('roster.cash');
    return this.t('roster.creditTerms', { limit: creditLimit ? formatMoney(creditLimit) : '—', days: creditDays ?? '—' });
  }

  /** The row's problems: the browser's, then the server's after a refusal. */
  protected problems(row: RosterRow, index: number): string[] {
    const local = row.issues.map((issue) => this.t(`roster.issue.${issue.code}`, { column: issue.column }));
    const remote = (this.refusals().get(index) ?? []).map((error) =>
      this.t('roster.refused', { field: this.t(`roster.field.${error.field}`), problem: this.translate.instant(fieldErrorKey(error.code)) })
    );
    return [...local, ...remote];
  }

  protected downloadTemplate(): void {
    const href = URL.createObjectURL(new Blob([ROSTER_TEMPLATE], { type: 'text/csv;charset=utf-8' }));
    const link = this.document.createElement('a');
    link.href = href;
    link.download = 'plantilla-padron.csv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(href), 1000);
  }

  /** The file read in the browser (UC-CLI-010 step 1); nothing is uploaded. */
  protected async fileChosen(file: File): Promise<void> {
    if (this.saving()) return;
    this.failure.set(null);
    this.refusals.set(new Map());
    const read: RosterFile = readRosterCsv(decodeBytes(new Uint8Array(await file.arrayBuffer())));
    switch (read.kind) {
      case 'empty':
        this.chosen.set({ kind: 'problem', key: 'partners.roster.problem.empty', params: {} });
        return;
      case 'missing':
        this.chosen.set({ kind: 'problem', key: 'partners.roster.problem.missing', params: { columns: read.columns.join(', ') } });
        return;
      case 'tooMany':
        this.chosen.set({
          kind: 'problem',
          key: 'partners.roster.problem.tooMany',
          params: { rows: formatCount(read.rows), max: formatCount(MAX_ROWS) }
        });
        return;
      default:
        this.chosen.set({ kind: 'rows', name: file.name, rows: read.rows });
    }
  }

  /** UC-CLI-010 step 2: every row, all or none; a refusal is shown on its rows and nothing was loaded. */
  protected async send(): Promise<void> {
    if (this.saving() || !this.sendable()) return;
    this.saving.set(true);
    this.failure.set(null);
    this.refusals.set(new Map());
    let batch: CustomerBatchResponse;
    try {
      batch = await firstValueFrom(
        this.api.createCustomerBatch(
          { header: { 'Idempotency-Key': this.key.current() } },
          { sourceLabel: this.label.value.trim(), rows: this.rows().map((row) => row.request) }
        )
      );
    } catch (error) {
      const apiError = toApiError(error);
      const byRow = rowErrors(apiError.fieldErrors);
      this.refusals.set(byRow);
      const other = apiError.fieldErrors.filter((item) => !item.field.startsWith('rows['));
      this.failure.set(
        byRow.size > 0
          ? { key: 'partners.roster.refusedRows', params: { count: formatCount(byRow.size) } }
          : other.length > 0
            ? {
                key: 'partners.roster.refusedBody',
                params: { field: other[0].field, problem: this.translate.instant(fieldErrorKey(other[0].code)) }
              }
            : { key: errorKey(apiError.code), params: { ...apiError.params } }
      );
      this.saving.set(false);
      return;
    }
    try {
      await this.router.navigate(['/socios/clientes/lotes', batch.id]);
    } finally {
      this.saving.set(false);
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`partners.${key}`, params) as string;
  }
}
