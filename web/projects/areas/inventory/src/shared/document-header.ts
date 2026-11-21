import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { FileDownload, SessionStore, errorKey, toApiError } from '@bba/core';
import { ButtonComponent, PageHeaderComponent, ToastService } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';

/** A CSV download: the path of the generated operation, the query the screen read with, and the name when the API gives none. */
export interface CsvDownload {
  readonly path: string;
  readonly query: Record<string, string | number>;
  readonly fileName: string;
}

/**
 * The head of the stock matrix and the inventory book: the page header with "Imprimir" (and "Descargar CSV" when the screen has
 * one), and the heading that only paper shows (company, document, cut). Printing is the browser's, from the print layout of
 * `@bba/ui` (`.no-print`, `.print-only`); `prepare` loads what is not on screen yet. The same shape as the reports' header of the
 * `reporting` area, which this area may not import (web/CLAUDE.md, "Areas never import each other").
 */
@Component({
  selector: 'bba-inventory-document-header',
  imports: [PageHeaderComponent, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header class="no-print" [title]="title()" [subtitle]="subtitle()">
      <div actions class="actions">
        @if (csv() !== undefined) {
          <bba-button
            variant="outlined"
            icon="download"
            data-testid="csv"
            [label]="'inventory.common.csv' | translate"
            [loading]="downloading()"
            [disabled]="!csv()"
            (clicked)="download()"
          />
        }
        <bba-button
          variant="outlined"
          icon="print"
          data-testid="print"
          [label]="'inventory.common.print' | translate"
          [loading]="preparing()"
          [disabled]="!printable()"
          (clicked)="print()"
        />
      </div>
    </bba-page-header>
    <header class="print-only" data-testid="print-head">
      <p class="company">{{ session.me()?.tenant?.name }}</p>
      <p class="document">{{ title() }}</p>
      @if (cut()) {
        <p class="cut">{{ cut() }}</p>
      }
    </header>
  `,
  styles: `
    :host {
      display: block;
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
    }
    .print-only {
      margin-bottom: var(--space-4);
      padding-bottom: var(--space-2);
      border-bottom: 2px solid var(--text-primary);
      text-align: center;
    }
    .print-only p {
      margin: 0;
    }
    .company {
      font-weight: var(--font-weight-semibold);
    }
    .document {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .cut {
      color: var(--text-secondary);
    }
  `
})
export class DocumentHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
  /** The cut date or the filters in words, for the printed heading. */
  readonly cut = input('');
  /** What to download: undefined for a screen without CSV; null while there is nothing to download (the button is off). */
  readonly csv = input<CsvDownload | null | undefined>(undefined);
  readonly printable = input(true);
  /** Runs before the print dialog: a paged screen loads the rest. Answers false when it cannot. */
  readonly prepare = input<(() => Promise<boolean>) | null>(null);

  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly document = inject(DOCUMENT);
  protected readonly session = inject(SessionStore);
  protected readonly downloading = signal(false);
  protected readonly preparing = signal(false);

  protected async download(): Promise<void> {
    const csv = this.csv();
    if (!csv || this.downloading()) return;
    this.downloading.set(true);
    try {
      await this.files.get(csv.path, csv.query, 'text/csv', csv.fileName);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  protected async print(): Promise<void> {
    if (this.preparing()) return;
    const prepare = this.prepare();
    if (prepare) {
      this.preparing.set(true);
      try {
        if (!(await prepare())) return;
      } finally {
        this.preparing.set(false);
      }
      // The rows just loaded are on screen after the next task.
      await new Promise((resolve) => setTimeout(resolve));
    }
    this.document.defaultView?.print();
  }
}
