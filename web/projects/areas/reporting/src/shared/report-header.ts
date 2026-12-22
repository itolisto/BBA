import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, signal, viewChild } from '@angular/core';
import { FileDownload, PageFrame, type PageOrigin, errorKey, toApiError } from '@bba/core';
import { ButtonComponent, InfoTipComponent, PageHeaderComponent, ReasonComponent, StatusTagComponent, ToastService } from '@bba/ui';
import { PrintIssuerComponent } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The CSV of a report: the operation's path under `/api/v1/reports/` (or, starting with `/api/`, the whole path of an operation
 * outside it, a budget version's, UC-REP-011) and the same query the screen read with.
 */
export interface CsvRequest {
  readonly path: string;
  readonly query: Record<string, string | number>;
  /** The file's name when the answer names none, without `.csv`; the path by default. */
  readonly fileName?: string;
}

/**
 * The head of every report (UseCase-FIN.md, "Common to every report"): the page header with the two actions, download as CSV and
 * print, and the heading that only paper shows (company, report, range). Printing is the browser's, from the print layout of
 * `@bba/ui`; a book that pages gives `prepare` to load what is not on screen yet. The printed heading names the company by its
 * legal name and NIT (UC-ORG-001, read when the user prints; slice 23a, decision 4), or by its name in the system while the
 * profile was never saved or cannot be read; the CSVs do not change. Inside a frame (`PageFrame`, the boards' frame of ADR-0024)
 * "Imprimir" is the frame's "Imprimir / PDF", which runs this header's print: one print path, with its heading.
 */
@Component({
  selector: 'bba-report-header',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    InfoTipComponent,
    ReasonComponent,
    StatusTagComponent,
    PrintIssuerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header class="no-print" [title]="title()" [subtitle]="subtitle()" [back]="back()">
      @if (preliminary() && preliminaryTag()) {
        <span meta class="preliminary">
          <bba-status-tag tone="warning" data-testid="preliminary" [label]="'reporting.common.preliminary' | translate" />
          <bba-info-tip text="reporting.common.preliminaryTip" [topic]="'reporting.common.preliminary' | translate" />
        </span>
      }
      <!-- A screen's own state beside the title (a budget version's status, UC-REP-011). -->
      <ng-container ngProjectAs="[meta]"><ng-content select="[meta]" /></ng-container>
      <div actions class="actions">
        <ng-content select="[actions]" />
        @if (withCsv()) {
          <bba-button
            variant="outlined"
            icon="download"
            data-testid="csv"
            [label]="'reporting.common.csv' | translate"
            [loading]="downloading()"
            [disabled]="!csv()"
            (clicked)="download()"
          />
        }
        @if (!framed) {
          <bba-button
            variant="outlined"
            icon="print"
            data-testid="print"
            [label]="'reporting.common.print' | translate"
            [loading]="preparing()"
            [disabled]="printDisabled()"
            (clicked)="print()"
          />
        }
      </div>
    </bba-page-header>
    @if (needs(); as key) {
      @if (!csv()) {
        <bba-reason class="no-print" [text]="key" />
      }
    }
    <header class="print-only" data-testid="print-head">
      <bba-print-issuer />
      <p class="report">{{ title() }}</p>
      <p class="range">{{ range() }}</p>
      @if (preliminary()) {
        <p class="note">{{ 'reporting.common.preliminaryNote' | translate }}</p>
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
    // The heading is a column: the tag keeps its own width instead of stretching across it.
    .preliminary {
      display: inline-flex;
      align-items: center;
      gap: var(--space-1);
      align-self: flex-start;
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
    .report {
      font-size: var(--font-size-subheading);
      font-weight: var(--font-weight-semibold);
    }
    .range,
    .note {
      color: var(--text-secondary);
    }
  `
})
export class ReportHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
  /** The screen the person came from, for a record page (UX-2). */
  readonly back = input<PageOrigin | null>(null);
  /** Why the CSV and print are off while no CSV is offered (UX-1): a translation key, shown as a reason line. */
  readonly needs = input<string | null>(null);
  /** The range or cut-off date in words, for the printed heading. */
  readonly range = input('');
  /** What to download; null while there is nothing to (no account chosen, a range the API would refuse): both actions are off. */
  readonly csv = input<CsvRequest | null>(null);
  /** The statements are preliminary until the accountant reviews their composition (BR-FIN-004..006). */
  readonly preliminary = input(false);
  /** Whether the tag "Preliminar" shows on screen too ("Inicio ejecutivo" tags each section instead); paper always says it. */
  readonly preliminaryTag = input(true);
  /** False for a report with no CSV (the board and the control centre, UC-REP-005 and UC-REP-006): only "Imprimir" is offered. */
  readonly withCsv = input(true);
  /** Without a CSV, whether there is something to print yet (the answer came back). */
  readonly printable = input(false);
  /** Runs before the print dialog: a paged book loads the rest. Answers false when it cannot (the range is too large). */
  readonly prepare = input<(() => Promise<boolean>) | null>(null);

  private readonly files = inject(FileDownload);
  private readonly toast = inject(ToastService);
  private readonly document = inject(DOCUMENT);
  protected readonly downloading = signal(false);
  protected readonly preparing = signal(false);
  /** The company's legal name and NIT for the printed heading, read at the first print. */
  protected readonly issuer = viewChild(PrintIssuerComponent);
  protected readonly printDisabled = computed(() => (this.withCsv() ? !this.csv() : !this.printable()));
  private readonly frame = inject(PageFrame, { optional: true });
  protected readonly framed = this.frame !== null;

  constructor() {
    const frame = this.frame;
    if (frame) {
      const print = { run: () => void this.print(), loading: this.preparing.asReadonly(), disabled: this.printDisabled };
      frame.setPrint(print);
      inject(DestroyRef).onDestroy(() => {
        if (frame.print() === print) frame.setPrint(null);
      });
    }
  }

  protected async download(): Promise<void> {
    const csv = this.csv();
    if (!csv || this.downloading()) return;
    this.downloading.set(true);
    try {
      const url = csv.path.startsWith('/api/') ? csv.path : `/api/v1/reports/${csv.path}`;
      await this.files.get(url, csv.query, 'text/csv', `${csv.fileName ?? csv.path}.csv`);
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
    } finally {
      this.downloading.set(false);
    }
  }

  protected async print(): Promise<void> {
    if (this.preparing()) return;
    await this.issuer()?.load();
    const prepare = this.prepare();
    if (prepare) {
      this.preparing.set(true);
      try {
        if (!(await prepare())) return;
      } finally {
        this.preparing.set(false);
      }
    }
    // The rows just loaded, and the heading, are on screen after the next frame.
    await new Promise((resolve) => setTimeout(resolve));
    this.document.defaultView?.print();
  }
}
