import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { SessionStore } from '@bba/core';
import { ButtonComponent, PageHeaderComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The head of a purchasing report that prints (UC-PAY-005 A3): the page header with "Imprimir", and the heading only paper shows
 * (company, document, cut). Printing is the browser's, from the print layout of `@bba/ui` (`.no-print`, `.print-only`; patterns.md,
 * "Print"); `prepare` loads what is not on screen yet. The same shape as the reports' header of `reporting` and the inventory's
 * document header, which this area may not import (web/CLAUDE.md, "Areas never import each other"); a third copy, so the next
 * screen that prints promotes it to `@bba/ui`.
 */
@Component({
  selector: 'bba-purchasing-print-header',
  imports: [PageHeaderComponent, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header class="no-print" [title]="title()" [subtitle]="subtitle()">
      <div actions>
        <bba-button
          variant="outlined"
          icon="print"
          data-testid="print"
          [label]="'purchasing.common.print' | translate"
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
export class PrintHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
  /** The cut date or the filters in words, for the printed heading. */
  readonly cut = input('');
  readonly printable = input(true);
  /** Runs before the print dialog: a paged screen loads the rest. Answers false when it cannot. */
  readonly prepare = input<(() => Promise<boolean>) | null>(null);

  private readonly document = inject(DOCUMENT);
  protected readonly session = inject(SessionStore);
  protected readonly preparing = signal(false);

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
