import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { DteImportResult, DteRowRequest, ImportDteBatchRequest } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { IdempotencyKey, OriginNav, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ReasonComponent,
  CardComponent,
  type DecimalSeparator,
  FileUploadComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  XlsxError,
  type XlsxSheet,
  XmlError,
  decodeBytes,
  formatCount,
  formatDate,
  formatMoney,
  readXlsx,
  sha256Hex,
  sheetRows,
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
  splitDteFile,
  tooLarge,
  totalsOf
} from '../dte-csv';
import {
  MAX_LOAD_LINES,
  MAX_XML_BYTES,
  MAX_XML_FILES,
  type XmlIssue,
  type XmlPreviewRow,
  isXmlName,
  lineCountOf,
  readDteXml,
  xmlLoadName,
  xmlRowRequest
} from '../dte-xml';

const PREVIEW_PAGE = 100;
/** SAT's export of a month is a few hundred kilobytes; 5 MB holds far more than the 2 000 rows one import takes. */
const MAX_FILE_BYTES = 5 * 1024 * 1024;
/** An XML load's DTE: 200 a load (decision 7 of 2026-12-10). */
const MAX_XML_ROWS = 200;

/** A CSV or an XLSX: one file read into rows, its header found by name (an XLSX's number cells follow the chosen separator). */
interface TableRead {
  readonly kind: 'TABLE';
  readonly source: 'CSV' | 'XLSX';
  readonly name: string;
  readonly sha256: string;
  readonly rows: string[][] | null;
  readonly sheet: XlsxSheet | null;
}

/** One or more FEL XML files, one DTE each (UC-INT-002 as revised). */
interface XmlRead {
  readonly kind: 'XML';
  readonly files: readonly { readonly name: string; readonly sha256: string }[];
  readonly rows: readonly XmlPreviewRow[];
}

type FileRead = TableRead | XmlRead;
type AnyRow = PreviewRow | XmlPreviewRow;

/**
 * "Importar archivo de SAT" (UC-INT-002, `/integraciones/dte-recibidos/importar`), a page: the preview of up to 2 000 rows is more
 * than a dialog holds. The file is read in the browser: a CSV (UTF-8 or Windows-1252, its separator found) or, since slice 17-rest,
 * an XLSX (its first sheet, `readXlsx`; an old XLS refused), its header row and its columns found by name (`DTE_HEADER_ALIASES`);
 * or up to 200 FEL XML files, one DTE each with its lines (`readDteXml`). Every row is shown with the NIT, the issuer, the type, the
 * series and number, the date, the state in SAT, the currency, the total, the IVA and the IDP (an XML's with its lines counted);
 * the rows it cannot convert are marked with their reason and left out (`omittedRows`). The decimal separator is `.` by default.
 * "Importar" sends the rows as JSON with one `Idempotency-Key`, then opens the batch with the notice of how many were imported,
 * skipped and found annulled, and of an XML's lines given to DTE imported before (A4) or refused for their other data (A5).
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
    ReasonComponent,
    SelectComponent,
    FileUploadComponent,
    TableComponent,
    StatusTagComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      [title]="'integrations.import.title' | translate"
      [subtitle]="'integrations.import.subtitle' | translate"
      [back]="cameFrom"
    />

    <form class="import" [formGroup]="form" (ngSubmit)="save()" novalidate>
      <bba-card [heading]="'integrations.import.file' | translate">
        <div class="form-stack">
          <div class="grid">
            <bba-file-upload
              data-testid="import-file"
              [label]="'integrations.import.fileLabel' | translate"
              [hint]="'integrations.import.fileHint' | translate"
              accept=".csv,.txt,.xlsx,.xls,.xml,text/csv,text/plain,text/xml,application/xml"
              [extensions]="['.csv', '.txt', '.xlsx', '.xls', '.xml']"
              [maxBytes]="maxFileBytes"
              [multiple]="true"
              (filesChange)="filesChosen($event)"
            />
            @if (file()?.kind !== 'XML') {
              <bba-select
                data-testid="decimal-separator"
                [label]="'integrations.import.separator' | translate"
                [control]="separator"
                [options]="separators"
              />
            }
          </div>
          @if (fileError(); as error) {
            <bba-banner tone="danger" data-testid="import-file-error">{{ error | translate: fileErrorParams() }}</bba-banner>
          }
          @if (problem(); as p) {
            <bba-banner tone="danger" data-testid="import-header-problem">{{ problemText(p) }}</bba-banner>
          }
          @if (header(); as h) {
            <p class="text-secondary note" data-testid="import-columns">
              {{ 'integrations.import.columns' | translate: { columns: columnsText(h) } }}
            </p>
          }
          @if (xmlLoad(); as load) {
            <p class="text-secondary note" data-testid="import-xml-lines">
              {{ 'integrations.import.xmlNote' | translate: { files: count(load.files.length), lines: count(lines()) } }}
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
                      @if (linesOf(row); as n) {
                        <span class="caption text-secondary" data-testid="preview-lines">{{
                          'integrations.import.lines' | translate: { count: count(n) }
                        }}</span>
                      }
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
          'integrations.import.tooMany' | translate: { count: count(requests().length), max: count(maxRows()) }
        }}</bba-banner>
      }
      @if (tooManyLines()) {
        <bba-banner tone="danger" data-testid="import-too-many-lines">{{
          'integrations.import.tooManyLines' | translate: { count: count(lines()), max: count(maxLoadLines) }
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
        @if (requests().length === 0 && !saving()) {
          <bba-reason data-testid="import-block" text="integrations.import.block.noRows" />
        }
        <bba-button variant="text" [label]="'integrations.common.cancel' | translate" [disabled]="saving()" (clicked)="cancel()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="upload"
          data-testid="do-import"
          [label]="'integrations.import.import' | translate"
          [loading]="saving()"
          [disabled]="saving() || requests().length === 0 || tooMany() || tooManyLines() || tooBig()"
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
    // Hidden below lg, wider than .hide-sm: shown from lg up (there is no bp.down(md), the md range has no max).
    .hide-md {
      display: none;
      @include bp.up(lg) {
        display: table-cell;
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
  private readonly origin = inject(OriginNav);
  /** "Volver a DTE recibidos (SAT)", or to the page the person came from (UX-2). */
  protected readonly cameFrom = this.origin.back({
    url: '/integraciones/dte-recibidos',
    label: this.translate.instant('integrations.batches.title') as string
  });
  private key = new IdempotencyKey();

  private readonly today = todayInGuatemala();
  protected readonly maxLoadLines = MAX_LOAD_LINES;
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
  protected readonly fileErrorParams = signal<Record<string, unknown>>({});
  protected readonly previewPage = signal(1);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);

  /** A CSV's or an XLSX's rows as text; an XLSX's number cells take the separator chosen (`sheetRows`). */
  private readonly tableRows = computed<string[][] | null>(() => {
    const file = this.file();
    if (!file || file.kind !== 'TABLE') return null;
    return file.sheet ? sheetRows(file.sheet, (this.separatorValue() ?? '.') as DecimalSeparator) : file.rows;
  });
  protected readonly xmlLoad = computed<XmlRead | null>(() => {
    const file = this.file();
    return file?.kind === 'XML' ? file : null;
  });
  private readonly found = computed<Header | HeaderProblem | null>(() => {
    const rows = this.tableRows();
    return rows ? findHeader(rows) : null;
  });
  protected readonly header = computed<Header | null>(() => {
    const found = this.found();
    return found && !isHeaderProblem(found) ? found : null;
  });
  protected readonly problem = computed<HeaderProblem | null>(() => {
    const found = this.found();
    return found && isHeaderProblem(found) ? found : null;
  });
  protected readonly rows = computed<readonly AnyRow[] | null>(() => {
    const xml = this.xmlLoad();
    if (xml) return xml.rows;
    const rows = this.tableRows();
    const header = this.header();
    if (!rows || !header) return null;
    return readRows(rows, header, (this.separatorValue() ?? '.') as DecimalSeparator, this.today);
  });
  protected readonly previewRows = computed(() => {
    const start = (this.previewPage() - 1) * PREVIEW_PAGE;
    return (this.rows() ?? []).slice(start, start + PREVIEW_PAGE);
  });
  protected readonly previewHasNext = computed(() => this.previewPage() * PREVIEW_PAGE < (this.rows() ?? []).length);
  private readonly kept = computed(() => (this.rows() ?? []).filter((row) => row.issues.length === 0));
  protected readonly requests = computed<DteRowRequest[]>(() =>
    this.kept().map((row) => ('lines' in row ? xmlRowRequest(row) : rowRequest(row)))
  );
  protected readonly totals = computed(() => totalsOf(this.kept()));
  protected readonly lines = computed(() => lineCountOf(this.kept().filter((row): row is XmlPreviewRow => 'lines' in row)));
  protected readonly marked = computed(() => (this.rows() ?? []).length - this.kept().length);
  protected readonly maxRows = computed(() => (this.xmlLoad() ? MAX_XML_ROWS : MAX_ROWS));
  protected readonly tooMany = computed(() => this.requests().length > this.maxRows());
  protected readonly tooManyLines = computed(() => !this.tooMany() && this.lines() > MAX_LOAD_LINES);
  protected readonly tooBig = computed(() => !this.tooMany() && !this.tooManyLines() && tooLarge(this.requests()));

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

  protected issueLabel(issue: RowIssue | XmlIssue): string {
    return this.t(`import.issue.${issue}`);
  }

  /** An XML row's lines, or 0 (a CSV or XLSX row has none). */
  protected linesOf(row: AnyRow): number {
    return 'lines' in row ? row.lines.length : 0;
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
    if (!this.saving()) void this.router.navigateByUrl(this.cameFrom.url);
  }

  /**
   * The files read in the browser, hashed; nothing is uploaded. One CSV (decoded, split by its separator) or one XLSX (its first
   * sheet), or only XML files, each one DTE; anything else is refused in words.
   */
  protected async filesChosen(files: File[]): Promise<void> {
    this.fileError.set(null);
    this.fileErrorParams.set({});
    this.failure.set(null);
    this.previewPage.set(1);
    this.key = new IdempotencyKey();
    this.file.set(null);
    const xml = files.filter((file) => isXmlName(file.name));
    if (xml.length > 0 && xml.length < files.length) return this.refuse('mixed');
    if (xml.length > 0) return this.readXml(xml);
    if (files.length > 1) return this.refuse('xmlOne');
    const file = files[0];
    const name = file.name.toLowerCase();
    if (name.endsWith('.xls')) return this.refuse('xls');
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const sha256 = await sha256Hex(bytes);
      const fileName = file.name.slice(0, FILE_NAME_LENGTH);
      if (name.endsWith('.xlsx')) {
        const sheet = await readXlsx(bytes);
        if (sheet.rows.every((row) => row.length === 0)) return this.refuse('emptyFile');
        this.file.set({ kind: 'TABLE', source: 'XLSX', name: fileName, sha256, rows: null, sheet });
        return;
      }
      const rows = splitDteFile(decodeBytes(bytes));
      if (rows.length === 0) return this.refuse('emptyFile');
      this.file.set({ kind: 'TABLE', source: 'CSV', name: fileName, sha256, rows, sheet: null });
    } catch (error) {
      if (error instanceof XlsxError) {
        const problem = error.problem;
        this.refuse(problem === 'XLS' ? 'xls' : problem === 'TOO_LARGE' ? 'xlsxTooLarge' : 'xlsxUnreadable');
      } else if (error instanceof XmlError) {
        this.refuse('xlsxDeclarations');
      } else {
        this.refuse(name.endsWith('.xlsx') ? 'xlsxUnreadable' : 'unreadable');
      }
    }
  }

  /** Up to 200 FEL XML files of 2 MB each, each read into one row with its lines (`readDteXml`), in the order chosen. */
  private async readXml(files: File[]): Promise<void> {
    if (files.length > MAX_XML_FILES) return this.refuse('xmlTooManyFiles', { count: files.length, max: MAX_XML_FILES });
    const big = files.find((file) => file.size > MAX_XML_BYTES);
    if (big) return this.refuse('xmlTooLarge', { name: big.name });
    try {
      const read = await Promise.all(
        files.map(async (file, index) => {
          const bytes = new Uint8Array(await file.arrayBuffer());
          const name = cleanFileName(file.name);
          return {
            file: { name, sha256: await sha256Hex(bytes) },
            row: readDteXml(decodeBytes(bytes), name, index + 1, this.today)
          };
        })
      );
      this.file.set({ kind: 'XML', files: read.map((entry) => entry.file), rows: read.map((entry) => entry.row) });
    } catch {
      this.refuse('unreadable');
    }
  }

  private refuse(key: string, params: Record<string, unknown> = {}): void {
    this.file.set(null);
    this.fileErrorParams.set(params);
    this.fileError.set(`integrations.import.${key}`);
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    const file = this.file();
    const rows = this.requests();
    if (!file || rows.length === 0 || this.tooMany() || this.tooManyLines() || this.tooBig()) return;
    // The file's name is a single line (UC-INT-002 E2): a control character in it (C0, DEL or C1) becomes a space.
    const body: ImportDteBatchRequest =
      file.kind === 'XML'
        ? {
            source: 'XML',
            fileName: cleanFileName(xmlLoadName(file.files.map((entry) => entry.name))),
            files: file.files.map((entry) => ({ name: entry.name, sha256: entry.sha256 })),
            omittedRows: this.marked(),
            rows
          }
        : { source: file.source, fileName: cleanFileName(file.name), fileSha256: file.sha256, omittedRows: this.marked(), rows };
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
      const params = { count: imported, skipped, annulled };
      const detail = result ? this.xmlDetail(result, rows) : '';
      if (detail === '') this.toast.success(`integrations.import.${base}${annulled > 0 ? 'Annulled' : ''}`, params);
      else
        this.toast.success('integrations.import.doneDetail', {
          base: this.t(`import.${base}${annulled > 0 ? 'Annulled' : ''}`, params),
          detail
        });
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

  /** A4 and A5 in words: the DTE imported before that got their lines, and the ones whose other data kept them out. */
  private xmlDetail(result: DteImportResult, rows: readonly DteRowRequest[]): string {
    const parts: string[] = [];
    if (result.attached.length > 0) parts.push(this.t('import.attached', { count: result.attached.length }));
    if (result.conflicts.length > 0) {
      const documents = result.conflicts
        .map((conflict) => rows[conflict.position - 1])
        .filter((row): row is DteRowRequest => row !== undefined)
        .map((row) => `${row.series}-${row.number}`)
        .join(', ');
      parts.push(this.t('import.conflicts', { documents }));
    }
    return parts.join(' ');
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`integrations.${key}`, params) as string;
  }
}
