import { Injectable, Injector, inject, signal } from '@angular/core';
import type { PendingResponse } from '@bba/api';
import { firstValueFrom } from 'rxjs';

/**
 * The lines of "Por atender" that are information, not something to decide or do: the received DTEs' alerts and the products low on
 * stock (UC-REP-004). They stay on the page and out of the badge's total, which counts what waits for the person's action.
 */
const INFORMATIONAL: ReadonlySet<string> = new Set(['DTE_ALERTS', 'LOW_STOCK']);

/** The work waiting for the person: the sum of the actionable lines of "Por atender" that have something to do (UC-REP-004 step 5 shows only those). */
export function totalPending(response: Pick<PendingResponse, 'lines'>): number {
  return response.lines.reduce((sum, line) => (line.count > 0 && !INFORMATIONAL.has(line.kind) ? sum + line.count : sum), 0);
}

/**
 * The count of the badge on "Por atender" and of the landing after sign-in (UX-4): the one `GET /api/v1/reports/pending` the page
 * "Por atender" itself reads (UC-REP-004), summed. The generated client is loaded when asked, not at start: the shell's initial
 * bundle holds `AuthApi` only (web/CLAUDE.md, "The initial bundle"). A failed read is "no count", never an error on screen.
 */
@Injectable({ providedIn: 'root' })
export class PendingCount {
  private readonly injector = inject(Injector);
  private readonly value = signal<number | null>(null);

  /** The last count read, or null before the first one (and after a failure on the first). */
  readonly count = this.value.asReadonly();

  /** Reads the count now. Resolves to it, or to null when the read failed (the last good count stays on the badge). */
  async refresh(): Promise<number | null> {
    try {
      const { RepApi } = await import('@bba/api/rep');
      const total = totalPending(await firstValueFrom(this.injector.get(RepApi).getPendingWork()));
      this.value.set(total);
      return total;
    } catch {
      return null;
    }
  }

  /** The count was invalidated by signing out or switching company: the next session starts blank. */
  clear(): void {
    this.value.set(null);
  }
}
