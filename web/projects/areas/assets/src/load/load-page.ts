import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { Router } from '@angular/router';
import type { FixedAssetClassResponse, OpeningLoadRequest } from '@bba/api';
import { AstApi } from '@bba/api/ast';
import { type ApiError, IdempotencyKey, OriginNav, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  FileUploadComponent,
  PageHeaderComponent,
  SpinnerComponent,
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
import { firstValueFrom } from 'rxjs';
import {
  LOAD_TEMPLATE,
  type CellIssue,
  type LoadColumn,
  type LoadRow,
  MAX_LOAD_ROWS,
  loadTotals,
  monthText,
  rateText,
  readLoadFile,
  withApiIssues
} from '../asset-rules';
import { periodText } from '../asset/asset-dialog';

type Classes = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: FixedAssetClassResponse[] };
type Chosen =
  | { kind: 'none' }
  | { kind: 'problem'; key: string; params: Record<string, unknown> }
  | { kind: 'rows'; name: string; sha256: string; rows: LoadRow[] };

const FILE_NAME_LENGTH = 200;
const MAX_FILE_BYTES = 1024 * 1024;

/**
 * "Carga inicial de activos fijos" (UC-AST-006): the CSV file read in the browser by its header names, each row checked against the
 * company's classes (UC-AST-001) and the formats, a preview of every row with its problems and the totals, and "Cargar" (only with no
 * row marked), which sends the rows as JSON with codes and one `Idempotency-Key`. The file is not uploaded: its name and SHA-256 go
 * with the rows for the audit. A refusal of the API is put back on its row; a closed month is said in words. "Descargar plantilla"
 * gives the header and an example row.
 */
@Component({
  selector: 'bba-load-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    FileUploadComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    MatIcon,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'assets.load.title' | translate" [subtitle]="'assets.load.subtitle' | translate" [back]="origin">
      <div actions class="actions">
        <bba-button
          variant="outlined"
          icon="download"
          data-testid="template"
          [label]="'assets.load.template' | translate"
          (clicked)="downloadTemplate()"
        />
      </div>
    </bba-page-header>

    @switch (classes().state) {
      @case ('loading') {
        <bba-spinner [label]="'assets.classes.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(classes()).error" (retry)="loadClasses()" />
      }
      @default {
        <bba-card [heading]="'assets.load.fileHeading' | translate">
          <p class="text-secondary note">{{ 'assets.load.format' | translate }}</p>
          <p class="text-secondary note">{{ 'assets.load.provisional' | translate }}</p>
          <bba-file-upload
            data-testid="load-file"
            [label]="'assets.load.file' | translate"
            accept=".csv,text/csv"
            [extensions]="['csv']"
            [maxBytes]="maxBytes"
            (fileChange)="fileChosen($event)"
          />
        </bba-card>

        @switch (chosen().kind) {
          @case ('problem') {
            <bba-banner tone="danger" data-testid="file-problem">{{ $any(chosen()).key | translate: $any(chosen()).params }}</bba-banner>
          }
          @case ('rows') {
            @if (totals(); as total) {
              <dl class="summary" data-testid="load-totals">
                <div>
                  <dt>{{ 'assets.load.rows' | translate }}</dt>
                  <dd data-testid="load-count">{{ count(total.count) }}</dd>
                </div>
                <div>
                  <dt>{{ 'assets.common.cost' | translate }}</dt>
                  <dd data-testid="load-cost">{{ money(total.cost) }}</dd>
                </div>
                <div>
                  <dt>{{ 'assets.common.accumulated' | translate }}</dt>
                  <dd>{{ money(total.accumulated) }}</dd>
                </div>
                <div>
                  <dt>{{ 'assets.common.bookValue' | translate }}</dt>
                  <dd>{{ money(total.bookValue) }}</dd>
                </div>
              </dl>
            }
            @if (marked() > 0) {
              <bba-banner tone="warning" data-testid="load-marked">{{ 'assets.load.marked' | translate: { count: marked() } }}</bba-banner>
            }
            @if (tooMany()) {
              <bba-banner tone="warning" data-testid="load-too-many">{{ 'assets.load.tooMany' | translate: { max: maxRows } }}</bba-banner>
            }
            @if (failure(); as failure) {
              <bba-banner tone="danger" data-testid="load-failure">{{ failure.key | translate: failure.params }}</bba-banner>
            }
            <bba-table data-testid="load-preview" [label]="'assets.load.preview' | translate">
              <thead>
                <tr>
                  <th scope="col" class="num">{{ 'assets.load.line' | translate }}</th>
                  <th scope="col">{{ 'assets.common.class' | translate }}</th>
                  <th scope="col">{{ 'assets.common.description' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.common.acquisitionDate' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.common.cost' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'assets.common.accumulated' | translate }}</th>
                  <th scope="col" class="num">{{ 'assets.common.bookValue' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.load.months' | translate }}</th>
                  <th scope="col" class="num hide-xs">{{ 'assets.load.rate' | translate }}</th>
                  <th scope="col" class="hide-xs">{{ 'assets.load.location' | translate }}</th>
                  <th scope="col">{{ 'assets.load.check' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of $any(chosen()).rows; track row.line) {
                  <tr data-testid="load-row" [attr.data-line]="row.line" [attr.data-marked]="row.issues.length > 0">
                    <td class="num">{{ row.line }}</td>
                    <td class="cell-nowrap">
                      <span class="mono">{{ row.classCode || '—' }}</span> {{ row.className ?? '' }}
                    </td>
                    <td>{{ row.description || '—' }}</td>
                    <td class="cell-nowrap hide-xs">{{ row.acquisitionDate ? date(row.acquisitionDate) : '—' }}</td>
                    <td class="num cell-nowrap">{{ moneyOrDash(row.cost) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ moneyOrDash(row.accumulated) }}</td>
                    <td class="num cell-nowrap">{{ bookValue(row) }}</td>
                    <td class="cell-nowrap hide-xs">{{ monthsOf(row) }}</td>
                    <td class="num cell-nowrap hide-xs">{{ row.rateBp === null ? '—' : rate(row.rateBp) }}</td>
                    <td class="mono cell-nowrap hide-xs">{{ row.location }}</td>
                    <td>
                      @if (row.issues.length === 0) {
                        <bba-status-tag tone="success" [label]="'assets.load.ok' | translate" />
                      } @else {
                        <ul class="issues" data-testid="row-issues">
                          @for (issue of row.issues; track $index) {
                            <li><mat-icon aria-hidden="true">warning</mat-icon>{{ issueText(issue) }}</li>
                          }
                        </ul>
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
            <div class="footer">
              <bba-button variant="text" [label]="'assets.load.cancel' | translate" [disabled]="saving()" (clicked)="back()" />
              <bba-button
                variant="filled"
                icon="upload"
                data-testid="load-submit"
                [label]="'assets.load.submit' | translate: { count: count(totals()?.count ?? 0) }"
                [loading]="saving()"
                [disabled]="!sendable()"
                (clicked)="save()"
              />
            </div>
          }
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
    .actions,
    .footer {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .footer {
      justify-content: flex-end;
    }
    .note {
      margin: 0 0 var(--space-2);
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-6);
      margin: 0;
    }
    .summary dt {
      color: var(--text-secondary);
    }
    .summary dd {
      margin: 0;
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .issues {
      margin: 0;
      padding: 0;
      list-style: none;
      color: var(--text-primary);
    }
    .issues li {
      display: flex;
      gap: var(--space-1);
      align-items: flex-start;
    }
    .issues mat-icon {
      flex: none;
      width: var(--icon-sm);
      height: var(--icon-sm);
      font-size: var(--icon-sm);
      color: var(--warning);
    }
  `
})
export class LoadPage implements OnInit {
  private readonly api = inject(AstApi);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);
  /** "Volver a <the page that opened it>": the master (UX-2). */
  protected readonly origin = inject(OriginNav).back({
    url: '/activos-fijos/maestro',
    label: this.translate.instant('assets.register.title') as string
  });

  protected readonly maxBytes = MAX_FILE_BYTES;
  protected readonly maxRows = MAX_LOAD_ROWS;
  private readonly today = todayInGuatemala();
  protected readonly classes = signal<Classes>({ state: 'loading' });
  protected readonly chosen = signal<Chosen>({ kind: 'none' });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private key = new IdempotencyKey();

  private readonly rows = computed(() => {
    const chosen = this.chosen();
    return chosen.kind === 'rows' ? chosen.rows : [];
  });
  protected readonly totals = computed(() => (this.rows().length > 0 ? loadTotals(this.rows()) : null));
  protected readonly marked = computed(() => this.rows().filter((row) => row.issues.length > 0).length);
  protected readonly tooMany = computed(() => this.rows().length > MAX_LOAD_ROWS);
  protected readonly sendable = computed(() => this.rows().length > 0 && this.marked() === 0 && !this.tooMany());

  ngOnInit(): void {
    void this.loadClasses();
  }

  protected async loadClasses(): Promise<void> {
    this.classes.set({ state: 'loading' });
    try {
      this.classes.set({ state: 'ready', items: (await firstValueFrom(this.api.listFixedAssetClasses())).items });
    } catch (error) {
      this.classes.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected moneyOrDash(cents: number | null): string {
    return cents === null ? '—' : formatMoney(cents);
  }

  protected bookValue(row: LoadRow): string {
    return row.cost === null || row.accumulated === null ? '—' : formatMoney(row.cost - row.accumulated);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected rate(bp: number): string {
    return rateText(bp);
  }

  /** The start month and, with an opening amount, the month it is depreciated through: "02/2025 → 12/2025". */
  protected monthsOf(row: LoadRow): string {
    const start = monthText(row.startMonth) || '—';
    return row.depreciatedThrough ? `${start} → ${monthText(row.depreciatedThrough)}` : start;
  }

  protected issueText(issue: CellIssue): string {
    const column = this.t(`column.${issue.column}`);
    const text =
      issue.code === 'API'
        ? (this.translate.instant(fieldErrorKey(issue.apiCode ?? ''), issue.params) as string)
        : this.t(`issue.${issue.code}`, issue.params);
    return `${column}: ${text}`;
  }

  protected back(): void {
    if (!this.saving()) void this.router.navigate(['/activos-fijos/maestro']);
  }

  /** "Descargar plantilla": the header and an example row, made in the browser. */
  protected downloadTemplate(): void {
    const href = URL.createObjectURL(new Blob([LOAD_TEMPLATE], { type: 'text/csv;charset=utf-8' }));
    const link = this.document.createElement('a');
    link.href = href;
    link.download = 'plantilla-activos-fijos.csv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(href), 1000);
  }

  /** The file read in the browser: decoded, read by its header, checked, hashed; nothing is uploaded. */
  protected async fileChosen(file: File): Promise<void> {
    const classes = this.classes();
    if (classes.state !== 'ready') return;
    this.failure.set(null);
    this.key = new IdempotencyKey();
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      const read = readLoadFile(decodeBytes(bytes), classes.items, this.today);
      if (read.kind === 'empty') this.chosen.set({ kind: 'problem', key: 'assets.load.emptyFile', params: {} });
      else if (read.kind === 'missing')
        this.chosen.set({
          kind: 'problem',
          key: 'assets.load.missingColumns',
          params: { columns: read.columns.map((column: LoadColumn) => column).join(', ') }
        });
      else this.chosen.set({ kind: 'rows', name: file.name, sha256: await sha256Hex(bytes), rows: [...read.rows] });
    } catch {
      this.chosen.set({ kind: 'problem', key: 'assets.load.unreadable', params: {} });
    }
  }

  protected async save(): Promise<void> {
    const chosen = this.chosen();
    if (this.saving() || chosen.kind !== 'rows' || !this.sendable()) return;
    const body: OpeningLoadRequest = {
      // The name is one line: a control character in it becomes a space.
      fileName: chosen.name.replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ').slice(0, FILE_NAME_LENGTH),
      fileSha256: chosen.sha256,
      rows: chosen.rows.map((row) => row.request)
    };
    this.saving.set(true);
    this.failure.set(null);
    try {
      const answer = await firstValueFrom(this.api.loadFixedAssets({ header: { 'Idempotency-Key': this.key.current() } }, body));
      this.key = new IdempotencyKey();
      this.toast.success(answer.count === 1 ? 'assets.load.doneOne' : 'assets.load.done', { count: answer.count });
      void this.router.navigate(['/activos-fijos/maestro']);
    } catch (error) {
      const failure = toApiError(error);
      // A refusal loaded nothing, so the next try is another request. A lost answer (no envelope, a 5xx) or a load still running
      // keeps the key: a second load is not detected by the server (UC-AST-006), so a retry must replay the first one.
      if (failure.status >= 400 && failure.status < 500 && failure.code !== 'IDEMPOTENCY_IN_PROGRESS') this.key = new IdempotencyKey();
      if (failure.fieldErrors.length > 0) {
        const { rows, rest } = withApiIssues(chosen.rows, failure.fieldErrors);
        this.chosen.set({ ...chosen, rows });
        this.failure.set(
          rest.length > 0
            ? {
                key: 'assets.load.fieldError',
                params: { field: rest[0].field, error: this.translate.instant(fieldErrorKey(rest[0].code), rest[0].params) }
              }
            : { key: 'assets.load.refused', params: {} }
        );
      } else if (failure.code === 'AST_DIMENSION_REQUIRED') {
        const index = Number(failure.params['index'] ?? -1);
        const dimension = String(failure.params['dimension'] ?? '');
        // A business line the class's expense account requires is marked on the row; a project an asset cannot carry is said above.
        const rows = chosen.rows.map((row, i) =>
          i === index && dimension === 'BUSINESS_LINE'
            ? { ...row, issues: [...row.issues, { column: 'linea_negocio' as const, code: 'REQUIRED' as const }] }
            : row
        );
        this.chosen.set({ ...chosen, rows });
        this.failure.set({ key: `assets.dialog.dimensionRequired.${dimension}`, params: {} });
      } else if (failure.code === 'JRN_PERIOD_CLOSED' || failure.code === 'JRN_PERIOD_MISSING') {
        this.failure.set({ key: `assets.periodRefused.${failure.code}`, params: { month: periodText(failure.params) } });
      } else {
        this.failure.set({ key: errorKey(failure.code), params: { ...failure.params } });
      }
    } finally {
      this.saving.set(false);
    }
  }

  private t(key: string, params?: Readonly<Record<string, unknown>>): string {
    return this.translate.instant(`assets.load.${key}`, params) as string;
  }
}
