import { Injectable, inject } from '@angular/core';
import type { ControlsResponse, DashboardResponse, MonthlyResultsResponse, PendingResponse } from '@bba/api';
import { RepApi } from '@bba/api/rep';
import { type Observable } from 'rxjs';
import { dashboardQuery } from './params';

/**
 * The dashboard reads of UC-REP-003, UC-REP-004 and UC-REP-006, in one place for the home page, its card and the control centre, and
 * UC-REP-007's months for the card "Ventas y resultado por mes" of the home page and the board.
 */
@Injectable({ providedIn: 'root' })
export class DashboardsApi {
  private readonly api = inject(RepApi);

  /** The home page's tiles at [asOf]; at [today] with no `asOf`, so the server's today applies ([dashboardQuery]). */
  dashboard(asOf: string, today: string): Observable<DashboardResponse> {
    return this.api.getDashboard({ query: dashboardQuery(asOf, today) });
  }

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
