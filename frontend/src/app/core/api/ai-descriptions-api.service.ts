import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { AiDescriptionStatus, DescriptionJob, DescriptionJobRequest, DescriptionView, IdResponse, Page, ReviewRequest, TableSummary } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

export interface DescriptionQueueQuery {
  status?: AiDescriptionStatus | null;
  schemaId?: number | null;
  page?: number;
  size?: number;
}

/** AI descriptions of catalog tables and columns (/api/ai/descriptions, PLATFORM_ADMIN and DATA_ADMIN). */
@Injectable({ providedIn: 'root' })
export class AiDescriptionsApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/ai/descriptions';

  table(tableId: number): Observable<DescriptionView> {
    return this.http.get<DescriptionView>(`${this.base}/tables/${tableId}`, { context: readContext() });
  }

  /** Generates (or regenerates) the suggestion and waits for it. Silent: the caller maps AI errors itself. */
  generate(tableId: number): Observable<DescriptionView> {
    return this.http.post<DescriptionView>(`${this.base}/tables/${tableId}/generate`, null, { context: writeContext({ silent: true }) });
  }

  review(tableId: number, body: ReviewRequest, options?: WriteOptions): Observable<DescriptionView> {
    return this.http.post<DescriptionView>(`${this.base}/tables/${tableId}/review`, body, { context: writeContext(options) });
  }

  queue(query: DescriptionQueueQuery = {}): Observable<Page<TableSummary>> {
    return this.http.get<Page<TableSummary>>(`${this.base}/tables`, {
      params: params({ status: query.status ?? 'SUGGESTED', schemaId: query.schemaId, page: query.page ?? 0, size: query.size ?? 50 }),
      context: readContext(),
    });
  }

  startJob(body: DescriptionJobRequest, options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>(`${this.base}/jobs`, body, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  jobs(limit = 20): Observable<DescriptionJob[]> {
    return this.http.get<DescriptionJob[]>(`${this.base}/jobs`, { params: params({ limit }), context: readContext() });
  }

  job(id: number): Observable<DescriptionJob> {
    return this.http.get<DescriptionJob>(`${this.base}/jobs/${id}`, { context: readContext() });
  }

  cancelJob(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`${this.base}/jobs/${id}/cancel`, null, { context: writeContext(options) });
  }
}
