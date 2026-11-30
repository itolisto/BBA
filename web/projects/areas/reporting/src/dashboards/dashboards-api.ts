import { Injectable, inject } from '@angular/core';
import { type ControlsResponse, type DashboardResponse, type PendingResponse, RepApi } from '@bba/api';
import { type Observable } from 'rxjs';

/** The three dashboard reads of UC-REP-003, UC-REP-004 and UC-REP-006, in one place for the home page, its card and the control centre. */
@Injectable({ providedIn: 'root' })
export class DashboardsApi {
  private readonly api = inject(RepApi);

  dashboard(asOf: string): Observable<DashboardResponse> {
    return this.api.getDashboard({ query: { asOf } });
  }

  pending(): Observable<PendingResponse> {
    return this.api.getPendingWork();
  }

  controls(): Observable<ControlsResponse> {
    return this.api.getControls();
  }
}
