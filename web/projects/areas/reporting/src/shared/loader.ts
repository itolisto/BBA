import { signal } from '@angular/core';
import { type ApiError, toApiError } from '@bba/core';

export type Load<T> = { state: 'idle' } | { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; data: T };

/**
 * The state of one read of a report: loading, the answer, or the error. A newer request wins: an answer that arrives after the
 * filters changed again is dropped.
 */
export class Loader<T> {
  readonly load = signal<Load<T>>({ state: 'loading' });
  private generation = 0;

  async run(request: () => Promise<T>): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const data = await request();
      if (generation === this.generation) this.load.set({ state: 'ready', data });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Nothing to ask yet (no account chosen, a range the API would refuse). */
  idle(): void {
    this.generation++;
    this.load.set({ state: 'idle' });
  }

  /** Replaces the answer in place (a further page of a book). */
  update(change: (data: T) => T): void {
    const current = this.load();
    if (current.state === 'ready') this.load.set({ state: 'ready', data: change(current.data) });
  }

  get data(): T | null {
    const current = this.load();
    return current.state === 'ready' ? current.data : null;
  }
}
