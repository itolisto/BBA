import { Injectable, Injector, inject, signal } from '@angular/core';
import type { PendingResponse } from '@bba/api';
import { firstValueFrom } from 'rxjs';

/**
 * The work waiting for the person: the API's own `total` (UC-REP-004), the sum of the lines that are work to decide or do. It leaves
 * out DTE_ALERTS, LOW_STOCK and SALE_FEL_REJECTED, which are warnings (UX-4, UX-53): the server decides, so the badge and the page's
 * heading never disagree.
 */
export function totalPending(response: Pick<PendingResponse, 'total'>): number {
  return response.total;
}

/**
 * The count of the badge on "Por atender" and of the landing after sign-in (UX-4): the `total` of the one `GET /api/v1/reports/pending` the
 * page "Por atender" itself reads (UC-REP-004). The generated client is loaded when asked, not at start: the shell's initial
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
