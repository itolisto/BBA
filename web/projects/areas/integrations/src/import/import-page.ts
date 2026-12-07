import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { ImportDteBatchRequest } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  type DecimalSeparator,
  FileUploadComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  decodeBytes,
  formatCount,
  formatDate,
  formatMoney,
  sha256Hex,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, startWith } from 'rxjs';
import {
  FILE_NAME_LENGTH,
  type Header,
  type HeaderProblem,
  MAX_ROWS,
  type PreviewRow,
  type RowIssue,
  cleanFileName,
  findHeader,
  isHeaderProblem,
  readRows,
  rowRequest,
  sendable,
  splitDteFile,
  tooLarge,
  totalsOf
} from '../dte-csv';

const PREVIEW_PAGE = 100;
/** SAT's export of a month is a few hundred kilobytes; 5 MB holds far more than the 2 000 rows one import takes. */
const MAX_FILE_BYTES = 5 * 1024 * 1024;

interface FileRead {
  readonly name: string;
  readonly sha256: string;
  readonly rows: string[][];
}

/**
 * "Importar archivo de SAT" (UC-INT-002, `/integraciones/dte-recibidos/importar`), a page: the preview of up to 2 000 rows is more
 * than a dialog holds. The file ("Archivo CSV de DTE recibidos") is read in the browser (UTF-8 or Windows-1252, its separator
 * found), its header row and its columns found by name (`DTE_HEADER_ALIASES`), and every row shown with the NIT, the issuer, the
 * type, the series and number, the date, the state in SAT, the currency, the total, the IVA and the IDP; the rows it cannot convert
 * are marked with their reason and left out (`omittedRows`). The decimal separator is `.` by default. "Importar" sends the rows as
 * JSON with one `Idempotency-Key`, then opens the batch with the notice of how many were imported, skipped and found annulled.
 */
@Component({
  selector: 'bba-dte-import-page',
  imports: [
    ReactiveFormsModule,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    BannerComponent,
    SelectComponent,
    FileUploadComponent,
    TableComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'integrations.import.title' | translate" [subtitle]="'integrations.import.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="arrow_back" [label]="'integrations.import.back' | translate" (clicked)="cancel()" />
      </div>
    </bba-page-header>

    <form class="import" [formGroup]="form" (ngSubmit)="save()" novalidate>
      <bba-card [heading]="'integrations.import.file' | translate">
        <div class="form-stack">
          <div class="grid">
            <bba-file-upload
              data-testid="import-file"
              [label]="'integrations.import.fileLabel' | translate"
              [hint]="file()?.name ?? ('integrations.import.fileHint' | translate)"
              accept=".csv,.txt,text/csv,text/plain"
              [extensions]="['.csv', '.txt']"
              [maxBytes]="maxFileBytes"
              (fileChange)="fileChosen($event)"
            />
            <bba-select
              data-testid="decimal-separator"
              [label]="'integrations.import.separator' | translate"
              [control]="separator"
              [options]="separators"
            />
          </div>
          @if (fileError(); as error) {
            <bba-banner tone="danger" data-testid="import-file-error">{{ error | translate }}</bba-banner>
          }
          @if (problem(); as p) {
            <bba-banner tone="danger" data-testid="import-header-problem">{{ problemText(p) }}</bba-banner>
          }
          @if (header(); as h) {
            <p class="text-secondary note" data-testid="import-columns">
              {{ 'integrations.import.columns' | translate: { columns: columnsText(h) } }}
            </p>
          }
          <p class="text-secondary text-caption note">{{ 'integrations.import.fileNote' | translate }}</p>
        </div>
      </bba-card>

      @if (rows(); as all) {
        <bba-card [heading]="'integrations.import.preview' | translate">
          <div class="form-stack">
            <p class="summary" data-testid="import-summary" aria-live="polite">
              {{ 'integrations.import.summary' | translate: { count: count(totals().count), total: money(totals().total) } }}
              @if (marked() > 0) {
                <span class="text-secondary" data-testid="import-marked">{{
                  'integrations.import.marked' | translate: { count: count(marked()) }
                }}</span>
              }
            </p>
            <bba-table
              data-testid="import-preview"
              [label]="'integrations.import.preview' | translate"
              [paged]="all.length > previewSize"
              [page]="previewPage()"
              [hasNext]="previewHasNext()"
              (pageChange)="previewPage.set($event)"
            >
              <thead>
                <tr>
                  <th scope="col" class="num hide-xs">{{ 'integrations.import.row' | translate }}</th>
                  <th scope="col">{{ 'integrations.row.issuer' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'integrations.row.type' | translate }}</th>
                  <th scope="col">{{ 'integrations.row.dte' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'integrations.row.date' | translate }}</th>
                  <th scope="col" class="hide-sm">{{ 'integrations.row.satStatus' | translate }}</th>
                  <th scope="col" class="hide-md">{{ 'integrations.row.currency' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'integrations.row.total' | translate }}</th>
                  <th scope="col" class="num hide-md">{{ 'integrations.row.vat' | translate }}</th>
                  <th scope="col" class="num hide-md">{{ 'integrations.row.idp' | translate }}</th>
                  <th scope="col">{{ 'integrations.import.state' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of previewRows(); track row.row) {
                  <tr data-testid="preview-row" [attr.data-row]="row.row" [class.marked]="row.issues.length > 0">
                    <td class="num hide-xs">{{ row.row }}</td>
                    <td class="issuer">
                      <span class="block">{{ row.issuerName || '—' }}</span>
                      <span class="caption text-secondary mono">{{ row.issuerNit || '—' }}</span>
                    </td>
                    <td class="mono hide-sm">{{ row.dteType || '—' }}</td>
                    <td>
                      <span class="mono cell-nowrap">{{ row.series || '—' }}-{{ row.number || '—' }}</span>
                      <span class="caption text-secondary total-inline">{{ 'Q ' + moneyOrDash(row.total) }}</span>
                    </td>
                    <td class="cell-nowrap hide-xs">{{ row.issueDate ? date(row.issueDate) : '—' }}</td>
                    <td class="hide-sm">{{ row.satStatus ? ('integrations.satStatus.' + row.satStatus | translate) : '—' }}</td>
                    <td class="mono hide-md">{{ row.currency }}</td>
                    <td class="num cell-nowrap hide-xs">{{ moneyOrDash(row.total) }}</td>
                    <td class="num cell-nowrap hide-md">{{ moneyOrDash(row.vat) }}</td>
                    <td class="num cell-nowrap hide-md">{{ moneyOrDash(row.idp) }}</td>
                    <td>
                      <div class="tags">
                        @for (issue of row.issues; track issue) {
                          <bba-status-tag tone="warning" data-testid="preview-issue" [label]="issueLabel(issue)" />
                        }
                        @if (row.issues.length === 0) {
                          <bba-status-tag tone="success" [label]="'integrations.import.ok' | translate" />
                        }
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          </div>
        </bba-card>
      }

      @if (tooMany()) {
        <bba-banner tone="danger" data-testid="import-too-many">{{
          'integrations.import.tooMany' | translate: { count: count(requests().length), max: count(maxRows) }
        }}</bba-banner>
      }
      @if (tooBig()) {
        <bba-banner tone="danger" data-testid="import-too-large">{{ 'integrations.import.tooLarge' | translate }}</bba-banner>
      }
      @if (failure(); as failed) {
        <div class="form-error" role="alert" data-testid="import-failure">
          <mat-icon aria-hidden="true">error</mat-icon>
          <span>{{ failed.key | translate: failed.params }}</span>
        </div>
      }

      <div class="footer">
        <bba-button variant="text" [label]="'integrations.common.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="upload"
          data-testid="do-import"
          [label]="'integrations.import.import' | translate"
          [loading]="saving()"
          [disabled]="saving() || requests().length === 0 || tooMany() || tooBig()"
        />
      </div>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host,
    .import {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(16rem, 100%), 1fr));
      gap: var(--space-3) var(--space-4);
      align-items: start;
    }
    .note,
    .summary {
      margin: 0;
    }
    .summary {
      font-weight: var(--font-weight-semibold);
    }
    .summary span {
      display: block;
      font-weight: var(--font-weight-regular);
    }
    .block,
    .caption {
      display: block;
    }
    .caption {
      font-size: var(--font-size-caption);
    }
    .issuer {
      min-width: 11rem;
      @include bp.down(sm) {
        min-width: 8rem;
      }
    }
    .total-inline {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-1);
    }
    tr.marked td {
      color: var(--text-secondary);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
    .hide-md {
      @include bp.down(md) {
        display: none;
      }
    }
    .footer {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
  `
})
export class ImportPage {
  private readonly api = inject(IntApi);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private key = new IdempotencyKey();

  private readonly today = todayInGuatemala();
  protected readonly maxRows = MAX_ROWS;
  protected readonly maxFileBytes = MAX_FILE_BYTES;
  protected readonly previewSize = PREVIEW_PAGE;
  protected readonly separator = new FormControl<string | null>('.');
  protected readonly form = new FormGroup({ separator: this.separator });
  protected readonly separators: SelectOption[] = [
    { value: '.', label: this.t('import.separatorPoint') },
    { value: ',', label: this.t('import.separatorComma') }
  ];
  private readonly separatorValue = toSignal(this.separator.valueChanges.pipe(startWith(this.separator.value)), { initialValue: '.' });

  protected readonly file = signal<FileRead | null>(null);
  protected readonly fileError = signal<string | null>(null);
  protected readonly previewPage = signal(1);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  private readonly found = computed<Header | HeaderProblem | null>(() => {
    const file = this.file();
    return file ? findHeader(file.rows) : null;
  });
  protected readonly header = computed<Header | null>(() => {
    const found = this.found();
    return found && !isHeaderProblem(found) ? found : null;
  });
  protected readonly problem = computed<HeaderProblem | null>(() => {
    const found = this.found();
    return found && isHeaderProblem(found) ? found : null;
  });
  protected readonly rows = computed<PreviewRow[] | null>(() => {
    const file = this.file();
    const header = this.header();
    if (!file || !header) return null;
    return readRows(file.rows, header, (this.separatorValue() ?? '.') as DecimalSeparator, this.today);
  });
  protected readonly previewRows = computed(() => {
    const start = (this.previewPage() - 1) * PREVIEW_PAGE;
    return (this.rows() ?? []).slice(start, start + PREVIEW_PAGE);
  });
  protected readonly previewHasNext = computed(() => this.previewPage() * PREVIEW_PAGE < (this.rows() ?? []).length);
  private readonly kept = computed(() => sendable(this.rows() ?? []));
  protected readonly requests = computed(() => this.kept().map(rowRequest));
  protected readonly totals = computed(() => totalsOf(this.kept()));
  protected readonly marked = computed(() => (this.rows() ?? []).length - this.kept().length);
  protected readonly tooMany = computed(() => this.requests().length > MAX_ROWS);
  protected readonly tooBig = computed(() => !this.tooMany() && tooLarge(this.requests()));

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected moneyOrDash(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected issueLabel(issue: RowIssue): string {
    return this.t(`import.issue.${issue}`);
  }

  protected columnsText(header: Header): string {
    return [...header.columns.entries()].map(([field, column]) => `${this.t(`import.field.${field}`)} («${column.name}»)`).join(', ');
  }

  /** The header's problem in words, with the names the file gave (UC-INT-002: the preview stops). */
  protected problemText(problem: HeaderProblem): string {
    const found = 'found' in problem && problem.found.length > 0 ? problem.found.join(', ') : this.t('import.noneFound');
    switch (problem.kind) {
      case 'NOT_FOUND':
        return this.t('import.headerNotFound');
      case 'DUPLICATE':
        return this.t('import.headerDuplicate', { field: this.t(`import.field.${problem.field}`), names: problem.names.join(', ') });
      case 'MISSING':
        return this.t('import.headerMissing', {
          fields: problem.fields.map((field) => this.t(`import.field.${field}`)).join(', '),
          found
        });
    }
  }

  protected cancel(): void {
    if (!this.saving()) void this.router.navigate(['/integraciones/dte-recibidos']);
  }

  /** The file read in the browser: decoded, split by its separator, hashed; nothing is uploaded. */
  protected async fileChosen(file: File): Promise<void> {
    this.fileError.set(null);
    this.failure.set(null);
    this.previewPage.set(1);
    this.key = new IdempotencyKey();
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const text = decodeBytes(bytes);
      const rows = splitDteFile(text);
      if (rows.length === 0) {
        this.fileError.set('integrations.import.emptyFile');
        this.file.set(null);
        return;
      }
      this.file.set({ name: file.name.slice(0, FILE_NAME_LENGTH), sha256: await sha256Hex(bytes), rows });
    } catch {
      this.fileError.set('integrations.import.unreadable');
      this.file.set(null);
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const file = this.file();
    const rows = this.requests();
    if (!file || rows.length === 0 || this.tooMany() || this.tooBig()) return;
    const body: ImportDteBatchRequest = {
      source: 'CSV',
      // The file's name is a single line (UC-INT-002 E2): a control character in it (C0, DEL or C1) becomes a space.
      fileName: cleanFileName(file.name),
      fileSha256: file.sha256,
      omittedRows: this.marked(),
      rows
    };
    this.saving.set(true);
    this.failure.set(null);
    try {
      const answer = await firstValueFrom(this.api.importDteBatch({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key = new IdempotencyKey();
      const result = answer.import;
      const imported = result?.imported ?? answer.rowCount;
      const skipped = result?.skipped.length ?? 0;
      const annulled = result?.annulled.length ?? 0;
      const base = imported === 0 ? 'doneNone' : skipped > 0 ? 'doneSkipped' : 'done';
      this.toast.success(`integrations.import.${base}${annulled > 0 ? 'Annulled' : ''}`, { count: imported, skipped, annulled });
      void this.router.navigate(['/integraciones/dte-recibidos', answer.id]);
    } catch (error) {
      const failure = toApiError(error);
      // A refused request stored nothing; the next one is another request.
      this.key = new IdempotencyKey();
      if (failure.fieldErrors.length > 0) {
        const first = failure.fieldErrors[0];
        this.failure.set({
          key: 'integrations.import.fieldError',
          params: { field: first.field, error: this.translate.instant(fieldErrorKey(first.code), first.params) }
        });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } });
      }
    } finally {
      this.saving.set(false);
    }
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`integrations.${key}`, params) as string;
  }
}
