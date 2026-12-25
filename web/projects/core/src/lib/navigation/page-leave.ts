import { DOCUMENT } from '@angular/common';
import { Injectable, Signal, computed, effect, inject, signal } from '@angular/core';

/** The question asked before the page on show is left and its unsaved work lost. Every text is a translation key. */
export interface OpenPage {
  readonly kind: 'open';
  readonly title: string;
  /** What is lost: the question's message, and the warning line of a question the app already asks (sign-out, company switch). */
  readonly message: string;
  readonly confirmLabel: string;
  readonly cancelLabel: string;
  readonly params?: Record<string, unknown>;
}

/** What leaving the page on show would cost: nothing, unsaved work, or work being sent, when it may not be left at all. */
export type PageLeaveState =
  { readonly kind: 'free' } | OpenPage | { readonly kind: 'busy'; readonly message: string; readonly params?: Record<string, unknown> };

const FREE: PageLeaveState = { kind: 'free' };

/**
 * The state of the page on show for whoever is about to take the person away from it: the route's `leaveGuard` (`@bba/ui/leave-guard`),
 * the shell's "Cerrar sesión" and "Cambiar empresa", and the browser's own prompt on closing or reloading the tab, which is listened
 * to only while the page is not free (its text is the browser's). A page hands its state with [hold]; one page holds it at a time.
 * Without `@bba/ui`, so the shell has it without loading a dialog.
 */
@Injectable({ providedIn: 'root' })
export class PageLeave {
  private readonly view = inject(DOCUMENT).defaultView;
  private readonly source = signal<Signal<PageLeaveState> | null>(null);
  private released = false;
  private listening = false;

  /** Read from the page's own signals, so it is never behind them. */
  readonly state = computed(() => this.source()?.() ?? FREE);

  constructor() {
    effect(() => this.listen(this.state().kind !== 'free'));
  }

  /** Takes [state] as the page's; the answer gives it back when the page is destroyed. */
  hold(state: Signal<PageLeaveState>): () => void {
    this.source.set(state);
    return () => this.source.update((current) => (current === state ? null : current));
  }

  /**
   * Lets a full reload the app itself orders (a company switch, this tab's or another's) pass with no browser prompt. It takes effect
   * at once and for good: the reload ends this instance.
   */
  release(): void {
    this.released = true;
    this.listen(false);
  }

  private readonly ask = (event: BeforeUnloadEvent): void => {
    event.preventDefault();
    // Older browsers ask only when a value is returned; its text is never shown.
    event.returnValue = true;
  };

  private listen(wanted: boolean): void {
    const listen = wanted && !this.released;
    if (listen === this.listening) return;
    this.listening = listen;
    if (listen) this.view?.addEventListener('beforeunload', this.ask);
    else this.view?.removeEventListener('beforeunload', this.ask);
  }
}
