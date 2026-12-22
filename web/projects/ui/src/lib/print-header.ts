import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { type PageOrigin, SessionStore } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';
import { PageHeaderComponent } from './page-header';

/**
 * The head of a screen that prints (patterns.md, "Print"): the page header with "Imprimir" (and the screen's own actions before it,
 * projected as `[actions]`, such as "Descargar CSV"; `[meta]` is the page header's, the tags under the subtitle; `[back]` its link back),
 * and the heading only paper shows (company, document, cut). Printing is the
 * browser's, from the print layout (`.no-print`, `.print-only`); `prepare` loads what is not on screen yet. Promoted on 2026-11-25
 * from the purchasing area's copy, when the receivables aging became the third screen of an area that prints (components.md).
 */
@Component({
  selector: 'bba-print-header',
  imports: [PageHeaderComponent, ButtonComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header class="no-print" [title]="title()" [subtitle]="subtitle()" [back]="back()">
      <ng-container ngProjectAs="[meta]"><ng-content select="[meta]" /></ng-container>
      <div actions class="actions">
        <ng-content select="[actions]" />
        <bba-button
          variant="outlined"
          icon="print"
          data-testid="print"
          [label]="label() ?? ('ui.print.print' | translate)"
          [loading]="preparing()"
          [disabled]="!printable()"
          (clicked)="print()"
        />
      </div>
    </bba-page-header>
    <header class="print-only" data-testid="print-head">
      <p class="company">{{ session.me()?.tenant?.name }}</p>
      <p class="document">{{ printTitle() ?? title() }}</p>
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
export class PrintHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
  /** The link back (UX-2) a record or sub-page draws in the header: `OriginNav.back(...)`; none on a top-level page. Never on paper. */
  readonly back = input<PageOrigin | null>(null);
  /** The cut date or the filters in words, for the printed heading. */
  readonly cut = input('');
  readonly printable = input(true);
  /** The print button's text when the screen names it otherwise ("Imprimir / PDF", the boards' and the loan simulator's); "Imprimir" by default. */
  readonly label = input<string | null>(null);
  /** The document's name on paper when it is not the screen's title (the simulator's screen is "Simulador de préstamos", its paper "Simulación de préstamo"). */
  readonly printTitle = input<string | null>(null);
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
