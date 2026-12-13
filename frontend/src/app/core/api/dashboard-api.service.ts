import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  Dashboard,
  DashboardListItem,
  DashboardRequest,
  DashboardRun,
  DashboardRunRequest,
  DashboardVersion,
  IdResponse,
  VersionNoResponse,
  VersionSelector,
  VersionSummary,
} from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Dashboards and their versions (/api/dashboards). */
@Injectable({ providedIn: 'root' })
export class DashboardApi {
  private readonly http = inject(HttpClient);

  list(query: { workspaceId?: number | null; q?: string | null } = {}): Observable<DashboardListItem[]> {
    return this.http.get<DashboardListItem[]>('/api/dashboards', { params: params({ ...query }), context: readContext() });
  }

  get(id: number, version: VersionSelector = 'LATEST'): Observable<Dashboard> {
    return this.http.get<Dashboard>(`/api/dashboards/${id}`, { params: params({ version }), context: readContext() });
  }

  create(request: DashboardRequest, options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>('/api/dashboards', request, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  save(id: number, request: DashboardRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .put<VersionNoResponse>(`/api/dashboards/${id}`, request, { context: writeContext(options) })
      .pipe(map((r) => r.versionNo));
  }

  publish(id: number, versionId?: number | null, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`/api/dashboards/${id}/publish`, { versionId: versionId ?? null }, { context: writeContext(options) });
  }

  unpublish(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`/api/dashboards/${id}/unpublish`, null, { context: writeContext(options) });
  }

  versions(id: number): Observable<VersionSummary[]> {
    return this.http.get<VersionSummary[]>(`/api/dashboards/${id}/versions`, { context: readContext() });
  }

  version(id: number, versionId: number): Observable<DashboardVersion> {
    return this.http.get<DashboardVersion>(`/api/dashboards/${id}/versions/${versionId}`, { context: readContext() });
  }

  restore(id: number, versionId: number, options?: WriteOptions): Observable<number> {
    return this.http
      .post<VersionNoResponse>(`/api/dashboards/${id}/versions/${versionId}/restore`, null, { context: writeContext(options) })
      .pipe(map((r) => r.versionNo));
  }

  duplicate(id: number, name?: string | null, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>(`/api/dashboards/${id}/duplicate`, { name: name ?? null }, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/dashboards/${id}`, { context: writeContext(options) });
  }

  /** Runs every report tile at once; `filters` replace the saved ones; cross-filters and drills are per tile. */
  run(id: number, request: DashboardRunRequest = {}): Observable<DashboardRun> {
    return this.http.post<DashboardRun>(`/api/dashboards/${id}/run`, request, { context: readContext() });
  }
}
