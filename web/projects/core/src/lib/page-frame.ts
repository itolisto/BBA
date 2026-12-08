import { Injectable, Signal, signal } from '@angular/core';

/** The print a page hands to its frame: the page's own print (with what it loads first), and whether it is busy or not ready. */
export interface FramePrint {
  readonly run: () => void;
  readonly loading: Signal<boolean>;
  readonly disabled: Signal<boolean>;
}

/**
 * A frame around routed pages that shows their title and their print (ADR-0024, stage 5b: the boards' frame, V231's `.ex-header`
 * with its h1 and "Imprimir / PDF"). The frame provides it; a page header inside injects it (optional: outside a frame there is
 * none and the header draws itself), gives it the title and the print, and draws neither. One print path: the frame's button runs
 * the page's own print, so the printed heading (company, legal name and NIT) and what the page loads first stay the page's.
 */
@Injectable()
export class PageFrame {
  private readonly titleValue = signal<string | null>(null);
  private readonly printValue = signal<FramePrint | null>(null);

  readonly title = this.titleValue.asReadonly();
  readonly print = this.printValue.asReadonly();

  setTitle(title: string | null): void {
    this.titleValue.set(title);
  }

  setPrint(print: FramePrint | null): void {
    this.printValue.set(print);
  }
}
