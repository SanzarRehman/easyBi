import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { Dataset, DatasetListItem, DatasetRequest, DatasetSuggestion, DatasetValidation, FieldValues, IdResponse } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Datasets of the semantic layer (/api/datasets). */
@Injectable({ providedIn: 'root' })
export class DatasetApi {
  private readonly http = inject(HttpClient);

  list(workspaceId: number | null, q?: string | null): Observable<DatasetListItem[]> {
    return this.http.get<DatasetListItem[]>('/api/datasets', { params: params({ workspaceId, q }), context: readContext() });
  }

  get(id: number): Observable<Dataset> {
    return this.http.get<Dataset>(`/api/datasets/${id}`, { context: readContext() });
  }

  suggest(tableId: number): Observable<DatasetSuggestion> {
    return this.http.get<DatasetSuggestion>('/api/datasets/suggest', { params: params({ tableId }), context: readContext() });
  }

  /** Silent: the builder shows the 400 reason inline. */
  validate(request: DatasetRequest): Observable<DatasetValidation> {
    return this.http.post<DatasetValidation>('/api/datasets/validate', request, { context: readContext() });
  }

  create(request: DatasetRequest, options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>('/api/datasets', request, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  update(id: number, request: DatasetRequest, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/datasets/${id}`, request, { context: writeContext(options) });
  }

  /** 409 with `unverifiedJoins` when a join is not verified; send `acknowledgeUnverifiedJoins` to publish anyway. */
  publish(id: number, options?: WriteOptions, acknowledgeUnverifiedJoins = false): Observable<void> {
    const body = acknowledgeUnverifiedJoins ? { acknowledgeUnverifiedJoins: true } : null;
    return this.http.post<void>(`/api/datasets/${id}/publish`, body, { context: writeContext(options) });
  }

  unpublish(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`/api/datasets/${id}/unpublish`, null, { context: writeContext(options) });
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/datasets/${id}`, { context: writeContext(options) });
  }

  /** Distinct values of a field (row security and masking apply). At most 200. */
  values(id: number, field: string, prefix?: string | null, limit = 50): Observable<FieldValues> {
    return this.http.get<FieldValues>(`/api/datasets/${id}/fields/${encodeURIComponent(field)}/values`, {
      params: params({ prefix, limit: Math.min(limit, 200) }),
      context: readContext(),
    });
  }
}
