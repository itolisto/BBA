import { Injectable, inject } from '@angular/core';
import { type ControlsResponse, type DashboardResponse, type PendingResponse, RepApi } from '@bba/api';
import { type Observable } from 'rxjs';
import { dashboardQuery } from './params';

/** The three dashboard reads of UC-REP-003, UC-REP-004 and UC-REP-006, in one place for the home page, its card and the control centre. */
@Injectable({ providedIn: 'root' })
export class DashboardsApi {
  private readonly api = inject(RepApi);

  /** The home page's tiles at [asOf]; at [today] with no `asOf`, so the server's today applies ([dashboardQuery]). */
  dashboard(asOf: string, today: string): Observable<DashboardResponse> {
    return this.api.getDashboard({ query: dashboardQuery(asOf, today) });
  }

  pending(): Observable<PendingResponse> {
    return this.api.getPendingWork();
  }

  controls(): Observable<ControlsResponse> {
    return this.api.getControls();
  }
}
