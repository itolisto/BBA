import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import type { ImportNode, ImportProblem, ImportRowResult, ProductImportResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  FileUploadComponent,
  KpiTileComponent,
  PageHeaderComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  decodeBytes,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  CSV_TEMPLATE,
  type CellIssue,
  type ImportFileRow,
  MAX_ROWS,
  chunks,
  readImportCsv,
  rowPath,
  sendable,
  statusCounts
} from './import-rules';

/** The file chosen: a problem with the whole file, or its rows. */
type Chosen =
  | { kind: 'none' }
  | { kind: 'problem'; key: string; params: Record<string, unknown> }
  | { kind: 'rows'; name: string; rows: readonly ImportFileRow[] };

/** The API's answer for the file's parts: each part's rows (in part order), or nothing yet. */
interface Checked {
  readonly results: readonly ImportRowResult[][];
  readonly newNodes: readonly ImportNode[];
}

/** What the import did so far, part by part. */
interface Imported {
  readonly parts: readonly ProductImportResponse[];
}

const MAX_FILE_BYTES = 10 * 1024 * 1024;

/**
 * "Importar artículos" (UC-INV-035, UC-INV-036; slice 12g): the client's item master read in the browser from a CSV, the rows its
 * load status or kind blocks and the rows with a bad cell shown and never sent, the rest split into parts of at most 499. "Comprobar"
 * asks the API about every part (new, existing or refused, and the families and subfamilies it would create); "Importar", once no
 * row is refused, sends the parts one after the other, each with its own `Idempotency-Key` kept on a retry, and a refused part
 * stops there (the parts before it stay imported; "Importar" again goes on from it). No price, cost or stock is read from the file.
 */
@Component({
  selector: 'bba-product-import-page',
  imports: [
    RouterLink,
    MatIcon,
    PageHeaderComponent,
    ButtonComponent,
    BannerComponent,
    CardComponent,
    FileUploadComponent,
    KpiTileComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.productImport.title' | translate" [subtitle]="'inventory.productImport.subtitle' | translate">
      <div actions>
        <bba-button variant="text" icon="arrow_back" [label]="'inventory.productImport.back' | translate" (clicked)="back()" />
      </div>
    </bba-page-header>

    <bba-card [heading]="'inventory.productImport.file' | translate">
      <p class="hint">{{ 'inventory.productImport.fileHelp' | translate }}</p>
      <div class="file-row">
        <bba-file-upload
          data-testid="import-file"
          [label]="'inventory.productImport.chooseFile' | translate"
          [hint]="'inventory.productImport.fileHint' | translate"
          accept=".csv,text/csv"
          [extensions]="['csv']"
          [maxBytes]="maxBytes"
          (fileChange)="fileChosen($event)"
        />
        <bba-button
          variant="text"
          icon="download"
          data-testid="import-template"
          [label]="'inventory.productImport.template' | translate"
          (clicked)="downloadTemplate()"
        />
      </div>
    </bba-card>

    @switch (chosen().kind) {
      @case ('problem') {
        <bba-banner tone="danger" data-testid="file-problem">{{ $any(chosen()).key | translate: $any(chosen()).params }}</bba-banner>
      }
      @case ('rows') {
        <ul class="tiles" data-testid="import-tiles" [attr.aria-label]="'inventory.productImport.tiles' | translate">
          <li>
            <bba-kpi-tile data-tile="rows" [label]="'inventory.productImport.tile.rows' | translate" [value]="count(rows().length)" />
          </li>
          <li>
            <bba-kpi-tile
              data-tile="blocked"
              [label]="'inventory.productImport.tile.blocked' | translate"
              [value]="count(blocked().length)"
            />
          </li>
          <li>
            <bba-kpi-tile
              data-tile="invalid"
              [label]="'inventory.productImport.tile.invalid' | translate"
              [value]="count(invalid().length)"
            />
          </li>
          <li>
            <bba-kpi-tile
              data-tile="sendable"
              [label]="'inventory.productImport.tile.sendable' | translate"
              [value]="count(toSend().length)"
              [caption]="'inventory.productImport.parts' | translate: { parts: parts().length, max: maxRows }"
            />
          </li>
        </ul>

        <section class="statuses" data-testid="status-counts" [attr.aria-label]="'inventory.productImport.statuses' | translate">
          <h2 class="section-title">{{ 'inventory.productImport.statuses' | translate }}</h2>
          <ul>
            @for (item of statuses(); track item.status) {
              <li [attr.data-status]="item.status">
                <span>{{ item.status || ('inventory.productImport.noStatus' | translate) }}</span>
                <span class="amount">{{ count(item.count) }}</span>
              </li>
            }
          </ul>
        </section>

        @if (checked(); as result) {
          <ul class="tiles" data-testid="check-tiles" [attr.aria-label]="'inventory.productImport.checkTiles' | translate">
            <li>
              <bba-kpi-tile data-tile="new" [label]="'inventory.productImport.tile.new' | translate" [value]="count(outcomes().new)" />
            </li>
            <li>
              <bba-kpi-tile
                data-tile="exists"
                [label]="'inventory.productImport.tile.exists' | translate"
                [value]="count(outcomes().exists)"
              />
            </li>
            <li>
              <bba-kpi-tile
                data-tile="refused"
                [label]="'inventory.productImport.tile.refused' | translate"
                [value]="count(outcomes().refused)"
              />
            </li>
            <li>
              <bba-kpi-tile
                data-tile="nodes"
                [label]="'inventory.productImport.tile.nodes' | translate"
                [value]="count(result.newNodes.length)"
              />
            </li>
          </ul>
        }

        @if (failure(); as fault) {
          <bba-banner tone="danger" data-testid="import-failure">{{ fault.key | translate: fault.params }}</bba-banner>
        }
        @if (imported(); as done) {
          <bba-banner [tone]="importedAll() ? 'success' : 'info'" data-testid="import-done">{{
            'inventory.productImport.done'
              | translate: { parts: done.parts.length, of: parts().length, created: count(createdCount()), skipped: count(skippedCount()) }
          }}</bba-banner>
        }

        <div class="actions">
          <bba-button
            variant="outlined"
            icon="fact_check"
            data-testid="import-check"
            [label]="'inventory.productImport.check' | translate"
            [disabled]="busy() !== null || toSend().length === 0 || imported() !== null"
            (clicked)="check()"
          />
          <bba-button
            variant="filled"
            icon="upload"
            data-testid="import-send"
            [label]="'inventory.productImport.import' | translate"
            [disabled]="!importable()"
            (clicked)="importAll()"
          />
          @if (busy(); as progress) {
            <span class="progress" role="status" data-testid="import-progress">{{
              'inventory.productImport.progress.' + progress.kind | translate: { done: progress.done, of: progress.of }
            }}</span>
          }
          @if (importedAll()) {
            <a routerLink="/inventario/articulos" data-testid="import-to-products">{{
              'inventory.productImport.toProducts' | translate
            }}</a>
          }
        </div>

        @if (attention().length > 0) {
          <bba-table data-testid="import-rows" [label]="'inventory.productImport.attention' | translate: { name: $any(chosen()).name }">
            <thead>
              <tr>
                <th scope="col" class="num">{{ 'inventory.productImport.line' | translate }}</th>
                <th scope="col">{{ 'inventory.productImport.item' | translate }}</th>
                <th scope="col" class="hide-xs">{{ 'inventory.productImport.status' | translate }}</th>
                <th scope="col">{{ 'inventory.productImport.reason' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (item of attention(); track item.row.line) {
                <tr data-testid="import-row" [attr.data-line]="item.row.line" [attr.data-kind]="item.kind">
                  <td class="num">{{ item.row.line }}</td>
                  <td>
                    <span class="mono">{{ item.row.code || '—' }}</span> {{ item.row.name }}
                  </td>
                  <td class="hide-xs">{{ item.row.status || '—' }}</td>
                  <td>
                    <ul class="issues">
                      @for (text of item.texts; track $index) {
                        <li>
                          <mat-icon aria-hidden="true">{{ item.kind === 'blocked' ? 'block' : 'warning' }}</mat-icon
                          >{{ text }}
                        </li>
                      }
                    </ul>
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        } @else if (checked() && outcomes().refused === 0) {
          <bba-status-tag tone="success" data-testid="import-ready" [label]="'inventory.productImport.ready' | translate" />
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
    .hint {
      margin: 0 0 var(--space-3);
      color: var(--text-secondary);
    }
    .file-row,
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
      @include bp.down(xs) {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
    }
    .statuses ul {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-5);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .statuses li {
      display: flex;
      gap: var(--space-2);
    }
    .section-title {
      margin: 0 0 var(--space-2);
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .amount {
      font-variant-numeric: tabular-nums;
      font-weight: var(--font-weight-semibold);
    }
    .issues {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .issues li {
      display: flex;
      gap: var(--space-1);
      align-items: flex-start;
    }
    .progress {
      color: var(--text-secondary);
    }
  `
})
export class ProductImportPage {
  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly document = inject(DOCUMENT);

  protected readonly maxBytes = MAX_FILE_BYTES;
  protected readonly maxRows = MAX_ROWS;
  protected readonly chosen = signal<Chosen>({ kind: 'none' });
  protected readonly checked = signal<Checked | null>(null);
  protected readonly imported = signal<Imported | null>(null);
  protected readonly busy = signal<{ kind: 'check' | 'import'; done: number; of: number } | null>(null);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** A refused part's row: its API refusal, by the row's line in the file. */
  private readonly refusals = signal<ReadonlyMap<number, string>>(new Map());
  /** One key per part, kept on a retry and renewed when the file changes. */
  private keys: IdempotencyKey[] = [];
  /** The confirmation is open: no second one. Not `busy`, which would take the focus Material gives back on "Cancelar". */
  private asking = false;

  protected readonly rows = computed(() => {
    const chosen = this.chosen();
    return chosen.kind === 'rows' ? chosen.rows : [];
  });
  protected readonly blocked = computed(() => this.rows().filter((row) => row.block !== null));
  protected readonly invalid = computed(() => this.rows().filter((row) => row.block === null && row.issues.length > 0));
  protected readonly toSend = computed(() => sendable(this.rows()));
  protected readonly parts = computed(() => chunks(this.toSend()));
  protected readonly statuses = computed(() => statusCounts(this.rows()));

  protected readonly outcomes = computed(() => {
    const results = this.checked()?.results.flat() ?? [];
    return {
      new: results.filter((row) => row.outcome === 'NEW').length,
      exists: results.filter((row) => row.outcome === 'EXISTS').length,
      refused: results.filter((row) => row.outcome === 'REFUSED').length
    };
  });

  protected readonly createdCount = computed(() => (this.imported()?.parts ?? []).reduce((sum, part) => sum + part.created.length, 0));
  protected readonly skippedCount = computed(() => (this.imported()?.parts ?? []).reduce((sum, part) => sum + part.skipped.length, 0));
  protected readonly importedAll = computed(() => (this.imported()?.parts.length ?? 0) === this.parts().length && this.parts().length > 0);

  /** "Importar": every part checked with no row refused, something new, and not everything imported yet. */
  protected readonly importable = computed(
    () => this.busy() === null && this.checked() !== null && this.outcomes().refused === 0 && this.outcomes().new > 0 && !this.importedAll()
  );

  /** The rows to look at: blocked (never sent), with a bad cell (never sent), refused by the check or by an import, in file order. */
  protected readonly attention = computed(() => {
    const sentLines = new Map<number, ImportRowResult>();
    const checked = this.checked();
    if (checked) {
      this.parts().forEach((part, p) => part.forEach((row, r) => sentLines.set(row.line, checked.results[p]?.[r])));
    }
    const refusals = this.refusals();
    const items: { row: ImportFileRow; kind: 'blocked' | 'invalid' | 'refused'; texts: string[] }[] = [];
    for (const row of this.rows()) {
      if (row.block) items.push({ row, kind: 'blocked', texts: [this.t(`productImport.block.${row.block}`, { status: row.status })] });
      else if (row.issues.length > 0) items.push({ row, kind: 'invalid', texts: row.issues.map((issue) => this.issueText(issue)) });
      else if (refusals.has(row.line)) items.push({ row, kind: 'refused', texts: [refusals.get(row.line)!] });
      else {
        const result = sentLines.get(row.line);
        if (result?.outcome === 'REFUSED') {
          items.push({ row, kind: 'refused', texts: result.problems.map((problem) => this.problemText(problem, row.line)) });
        }
      }
    }
    return items;
  });

  protected count(value: number): string {
    return formatCount(value);
  }

  protected back(): void {
    if (!this.busy()) void this.router.navigate(['/inventario/articulos']);
  }

  /** "Descargar plantilla": the header and a synthetic example row, made in the browser. */
  protected downloadTemplate(): void {
    const href = URL.createObjectURL(new Blob([CSV_TEMPLATE], { type: 'text/csv;charset=utf-8' }));
    const link = this.document.createElement('a');
    link.href = href;
    link.download = 'plantilla-articulos.csv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(href), 1000);
  }

  /** The file read in the browser (UC-INV-035 step 1): nothing is uploaded until "Comprobar". */
  protected async fileChosen(file: File): Promise<void> {
    if (this.busy()) return;
    this.failure.set(null);
    this.checked.set(null);
    this.imported.set(null);
    this.refusals.set(new Map());
    try {
      const read = readImportCsv(decodeBytes(new Uint8Array(await file.arrayBuffer())));
      if (read.kind === 'empty') this.chosen.set({ kind: 'problem', key: 'inventory.productImport.emptyFile', params: {} });
      else if (read.kind === 'missing')
        this.chosen.set({
          kind: 'problem',
          key: 'inventory.productImport.missingColumns',
          params: { columns: read.columns.join(', ') }
        });
      else this.chosen.set({ kind: 'rows', name: file.name, rows: read.rows });
    } catch {
      this.chosen.set({ kind: 'problem', key: 'inventory.productImport.unreadable', params: {} });
    }
    this.keys = this.parts().map(() => new IdempotencyKey());
  }

  /** "Comprobar" (UC-INV-035): every part asked, one after the other; nothing is written. */
  protected async check(): Promise<void> {
    if (this.busy()) return;
    this.failure.set(null);
    this.refusals.set(new Map());
    const parts = this.parts();
    const results: ImportRowResult[][] = [];
    const nodes = new Map<string, ImportNode>();
    for (let index = 0; index < parts.length; index++) {
      this.busy.set({ kind: 'check', done: index + 1, of: parts.length });
      try {
        const answer = await firstValueFrom(this.api.checkProductImport({ rows: parts[index].map((row) => row.request!) }));
        results.push(answer.rows);
        // A node a later part names again is the same node: once by path (the API checks each part alone).
        for (const node of answer.newNodes) if (!nodes.has(node.path)) nodes.set(node.path, node);
      } catch (error) {
        this.refused(toApiError(error), parts[index]);
        this.busy.set(null);
        return;
      }
    }
    this.checked.set({ results, newNodes: [...nodes.values()] });
    this.busy.set(null);
  }

  /** "Importar" (UC-INV-036): confirmed, then each part not yet imported, one after the other. */
  protected async importAll(): Promise<void> {
    if (this.busy() || this.asking) return;
    if (!this.importable()) return;
    const done = this.imported()?.parts.length ?? 0;
    const parts = this.parts();
    this.asking = true;
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'inventory.productImport.confirm.title',
        message: 'inventory.productImport.confirm.message',
        warning: 'inventory.productImport.confirm.warning',
        params: {
          created: formatCount(this.outcomes().new),
          skipped: formatCount(this.outcomes().exists),
          nodes: formatCount(this.checked()!.newNodes.length),
          parts: parts.length - done
        },
        confirmLabel: 'inventory.productImport.confirm.confirm',
        icon: 'upload'
      })
    );
    this.asking = false;
    if (!confirmed) return;
    this.failure.set(null);
    this.refusals.set(new Map());
    const imported = [...(this.imported()?.parts ?? [])];
    for (let index = done; index < parts.length; index++) {
      this.busy.set({ kind: 'import', done: index + 1, of: parts.length });
      try {
        const answer = await firstValueFrom(
          this.api.importProducts(
            { header: { 'Idempotency-Key': this.keys[index].current() } },
            { rows: parts[index].map((row) => row.request!) }
          )
        );
        imported.push(answer);
        this.imported.set({ parts: [...imported] });
      } catch (error) {
        this.refused(toApiError(error), parts[index]);
        this.busy.set(null);
        return;
      }
    }
    this.busy.set(null);
    this.toast.success('inventory.productImport.importedToast', { created: formatCount(this.createdCount()) });
  }

  /** A refused part: its field errors and its row refusal on the rows they name, and the answer's text above. */
  private refused(error: ReturnType<typeof toApiError>, part: readonly ImportFileRow[]): void {
    const marks = new Map(this.refusals());
    for (const item of error.fieldErrors) {
      const at = rowPath(item.field);
      if (at && part[at.row]) {
        const error = this.translate.instant(fieldErrorKey(item.code), item.params) as string;
        marks.set(part[at.row].line, this.t('productImport.fieldError', { field: this.t(`productImport.field.${at.field}`), error }));
      }
    }
    const params: Record<string, unknown> = { ...error.params };
    if (typeof params['row'] === 'number' && part[params['row'] - 1]) {
      const line = part[params['row'] - 1].line;
      params['row'] = line;
      marks.set(line, this.translate.instant(errorKey(error.code), params) as string);
    }
    this.refusals.set(marks);
    this.failure.set({ key: errorKey(error.code), params });
  }

  private issueText(issue: CellIssue): string {
    return this.t(`productImport.issue.${issue.code}`, { column: issue.column, ...(issue.params ?? {}) });
  }

  private problemText(problem: ImportProblem, line: number): string {
    if (problem.code === 'REFERENCE_INACTIVE') {
      return this.t('productImport.problem.REFERENCE_INACTIVE', { field: this.t(`productImport.field.${problem.field}`) });
    }
    return this.translate.instant(errorKey(problem.code), { ...problem.params, row: line }) as string;
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`inventory.${key}`, params) as string;
  }
}
