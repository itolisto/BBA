import { afterNextRender, ChangeDetectorRef, computed, DestroyRef, ElementRef, inject, type Signal, signal } from '@angular/core';
import { DOCUMENT } from '@angular/common';

/**
 * What `bba-column-chart` and `bba-bar-chart` share beyond their arithmetic (components.md, "Charts"): the width they draw at, and
 * the keyboard and pointer state of their bands. Kept in one place so the two behave alike.
 */

/**
 * The width a chart draws at, 1:1 with its host: measured by a `ResizeObserver` (`initial` until measured, never under 200), and
 * `printWidth` while the page prints. The browser lays the sheet out without telling the observer, so the screen's drawing scaled to
 * the paper would have unreadable labels; it is redrawn inside `beforeprint` itself (the change detection is run there, not
 * scheduled) and back on `afterprint`. Call it in the component's injection context.
 */
export function chartWidth(initial: number, printWidth: number): Signal<number> {
  const host: HTMLElement = inject(ElementRef).nativeElement;
  const destroyRef = inject(DestroyRef);
  const changes = inject(ChangeDetectorRef);
  const view = inject(DOCUMENT).defaultView;
  const measured = signal(initial);
  const printing = signal(false);
  afterNextRender(() => {
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(([entry]) => {
      const width = Math.round(entry.contentRect.width);
      if (width > 0) measured.set(width);
    });
    observer.observe(host);
    destroyRef.onDestroy(() => observer.disconnect());
  });
  const print = (on: boolean) => () => {
    printing.set(on);
    changes.detectChanges();
  };
  const before = print(true);
  const after = print(false);
  view?.addEventListener('beforeprint', before);
  view?.addEventListener('afterprint', after);
  destroyRef.onDestroy(() => {
    view?.removeEventListener('beforeprint', before);
    view?.removeEventListener('afterprint', after);
  });
  return computed(() => (printing() ? printWidth : Math.max(measured(), 200)));
}

/**
 * The bands' state: one tab stop moved by the arrow keys (a roving `tabindex`), the band hovered and the band focused, and which one
 * shows the tooltip: the latest gesture's (a band reached by the keyboard shows its own, not the one the pointer left behind), none
 * once Escape dismissed it or when the band no longer exists (a refetch with fewer categories).
 */
export class ChartBands {
  readonly hovered = signal<number | null>(null);
  private readonly focused = signal<number | null>(null);
  private readonly dismissed = signal(false);
  private readonly roving = signal(0);

  /** The band that takes the tab stop, kept inside the bands when they change. */
  readonly tabStop = computed(() => Math.max(0, Math.min(this.roving(), this.count() - 1)));
  /** The band whose tooltip shows: hovered, else focused. */
  readonly active = computed(() => {
    const index = this.dismissed() ? null : (this.hovered() ?? this.focused());
    return index !== null && index < this.count() ? index : null;
  });

  /**
   * `count` is the number of bands; `previous` and `next` the keys that move (Left and Right for columns, Up and Down for rows);
   * `focusBand` moves the focus to a band element.
   */
  constructor(
    private readonly count: () => number,
    private readonly keys: { previous: string; next: string },
    private readonly focusBand: (index: number) => void
  ) {}

  hover(index: number): void {
    this.dismissed.set(false);
    this.hovered.set(index);
  }

  focus(index: number): void {
    this.dismissed.set(false);
    this.hovered.set(null);
    this.roving.set(index);
    this.focused.set(index);
  }

  focusOut(event: FocusEvent): void {
    if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) this.focused.set(null);
  }

  /** Arrows, Home and End move the tab stop and the focus; Escape hides the tooltip. */
  key(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      this.dismissed.set(true);
      return;
    }
    const last = this.count() - 1;
    const current = this.tabStop();
    const moves: Record<string, number> = {
      [this.keys.previous]: Math.max(0, current - 1),
      [this.keys.next]: Math.min(last, current + 1),
      Home: 0,
      End: last
    };
    const next = moves[event.key];
    if (next === undefined) return;
    event.preventDefault();
    this.roving.set(next);
    this.focusBand(next);
  }
}
