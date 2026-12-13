import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  DrillThroughTarget,
  IdResponse,
  QueryResult,
  Report,
  ReportDetailsRequest,
  ReportRunRequest,
  ReportListItem,
  ReportRequest,
  ReportVersion,
  VersionNoResponse,
  VersionSelector,
  VersionSummary,
} from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

export interface ReportListQuery {
  workspaceId?: number | null;
  datasetId?: number | null;
  q?: string | null;
}

/** Reports and their versions (/api/reports). */
@Injectable({ providedIn: 'root' })
export class ReportApi {
  private readonly http = inject(HttpClient);

  list(query: ReportListQuery = {}): Observable<ReportListItem[]> {
    return this.http.get<ReportListItem[]>('/api/reports', { params: params({ ...query }), context: readContext() });
  }

  get(id: number, version: VersionSelector = 'LATEST'): Observable<Report> {
    return this.http.get<Report>(`/api/reports/${id}`, { params: params({ version }), context: readContext() });
  }

  create(request: ReportRequest, options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>('/api/reports', request, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  /** Saves a new draft version. */
  save(id: number, request: ReportRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .put<VersionNoResponse>(`/api/reports/${id}`, request, { context: writeContext(options) })
      .pipe(map((r) => r.versionNo));
  }

  publish(id: number, versionId?: number | null, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`/api/reports/${id}/publish`, { versionId: versionId ?? null }, { context: writeContext(options) });
  }

  unpublish(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`/api/reports/${id}/unpublish`, null, { context: writeContext(options) });
  }

  versions(id: number): Observable<VersionSummary[]> {
    return this.http.get<VersionSummary[]>(`/api/reports/${id}/versions`, { context: readContext() });
  }

  version(id: number, versionId: number): Observable<ReportVersion> {
    return this.http.get<ReportVersion>(`/api/reports/${id}/versions/${versionId}`, { context: readContext() });
  }

  restore(id: number, versionId: number, options?: WriteOptions): Observable<number> {
    return this.http
      .post<VersionNoResponse>(`/api/reports/${id}/versions/${versionId}/restore`, null, { context: writeContext(options) })
      .pipe(map((r) => r.versionNo));
  }

  duplicate(id: number, name?: string | null, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>(`/api/reports/${id}/duplicate`, { name: name ?? null }, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/reports/${id}`, { context: writeContext(options) });
  }

  /** Reports a point of this report (or of its tile on `dashboardId`) can drill through to. */
  drillThroughTargets(id: number, dashboardId: number | null = null, version: VersionSelector | null = null): Observable<DrillThroughTarget[]> {
    return this.http.get<DrillThroughTarget[]>(`/api/reports/${id}/drillthrough-targets`, {
      params: params({ dashboardId, version }),
      context: readContext(),
    });
  }

  /** Runs the report; `drill` (with the drilled period in `filters`) groups its date dimension by another grain. */
  run(id: number, request: ReportRunRequest = {}): Observable<QueryResult> {
    return this.http.post<QueryResult>(`/api/reports/${id}/run`, request, { context: readContext() });
  }

  /** The rows behind a data point: every field the caller may see, at most 500 distinct rows. */
  details(id: number, request: ReportDetailsRequest = {}): Observable<QueryResult> {
    return this.http.post<QueryResult>(`/api/reports/${id}/details`, request, { context: readContext() });
  }
}
