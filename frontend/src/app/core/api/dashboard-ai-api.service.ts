import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { DashboardBuild, DashboardBuildRequest, DashboardPlan, DashboardPlanRequest } from './dashboard-ai-models';
import { readContext, writeContext } from './http-options';

/**
 * Dashboards built by AI (/api/ai/dashboards): plan from one request, then build the reviewed plan as a job.
 * Every call is silent: the page shows friendly messages itself (see core/ai/ai-errors.ts).
 */
@Injectable({ providedIn: 'root' })
export class DashboardAiApi {
  private readonly http = inject(HttpClient);

  plan(request: DashboardPlanRequest): Observable<DashboardPlan> {
    return this.http.post<DashboardPlan>('/api/ai/dashboards/plan', request, { context: writeContext({ silent: true }) });
  }

  start(request: DashboardBuildRequest): Observable<DashboardBuild> {
    return this.http.post<DashboardBuild>('/api/ai/dashboards/builds', request, { context: writeContext({ silent: true }) });
  }

  /** The caller's recent builds, running ones first; summaries without their charts. */
  list(limit = 10): Observable<DashboardBuild[]> {
    return this.http.get<DashboardBuild[]>('/api/ai/dashboards/builds', { params: { limit }, context: readContext() });
  }

  get(id: number): Observable<DashboardBuild> {
    return this.http.get<DashboardBuild>(`/api/ai/dashboards/builds/${id}`, { context: readContext() });
  }

  cancel(id: number): Observable<DashboardBuild> {
    return this.http.post<DashboardBuild>(`/api/ai/dashboards/builds/${id}/cancel`, {}, { context: writeContext({ silent: true }) });
  }

  retry(id: number, ordinal: number): Observable<DashboardBuild> {
    return this.http.post<DashboardBuild>(`/api/ai/dashboards/builds/${id}/charts/${ordinal}/retry`, {}, { context: writeContext({ silent: true }) });
  }
}
