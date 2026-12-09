import { Injectable, inject } from '@angular/core';
import type { ControlsResponse, MonthlyResultsResponse, PendingResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type Observable } from 'rxjs';

/**
 * The dashboard reads of UC-REP-004 and UC-REP-006, in one place for "Por atender" and the control centre, and
 * UC-REP-007's months for the card "Ventas y resultado por mes" of the home page and the board.
 */
@Injectable({ providedIn: 'root' })
export class DashboardsApi {
  private readonly api = inject(RepApi);

  /** The months of [asOf]'s year up to it; with none, the server's today (UC-REP-007 step 2). */
  monthly(asOf: string | null): Observable<MonthlyResultsResponse> {
    return this.api.getMonthlyResults({ query: asOf ? { asOf } : {} });
  }

  pending(): Observable<PendingResponse> {
    return this.api.getPendingWork();
  }

  controls(): Observable<ControlsResponse> {
    return this.api.getControls();
  }
}
