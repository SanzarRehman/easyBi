import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  CatalogOverview,
  IdResponse,
  Page,
  Preview,
  ScanChange,
  ScanJob,
  ScanType,
  SchemaView,
  SearchResult,
  SourceView,
  TableDetail,
  TableSummary,
} from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Metadata catalog, data preview, scans and source status (/api/catalog, /api/source). */
@Injectable({ providedIn: 'root' })
export class CatalogApi {
  private readonly http = inject(HttpClient);

  /** `connectionId` limits the numbers to one data connection. */
  overview(connectionId: number | null = null): Observable<CatalogOverview> {
    return this.http.get<CatalogOverview>('/api/catalog/overview', { params: params({ connectionId }), context: readContext() });
  }

  schemas(connectionId: number | null = null): Observable<SchemaView[]> {
    return this.http.get<SchemaView[]>('/api/catalog/schemas', { params: params({ connectionId }), context: readContext() });
  }

  tables(schemaId: number, filter: string | null, page: number, size = 100): Observable<Page<TableSummary>> {
    return this.http.get<Page<TableSummary>>(`/api/catalog/schemas/${schemaId}/tables`, {
      params: params({ filter: filter?.trim(), page, size }),
      context: readContext(),
    });
  }

  table(tableId: number): Observable<TableDetail> {
    return this.http.get<TableDetail>(`/api/catalog/tables/${tableId}`, { context: readContext() });
  }

  preview(tableId: number, rows = 50): Observable<Preview> {
    return this.http.get<Preview>(`/api/catalog/tables/${tableId}/preview`, {
      params: params({ rows }),
      context: readContext(),
    });
  }

  search(query: string, limit = 30, connectionId: number | null = null): Observable<SearchResult> {
    return this.http.get<SearchResult>('/api/catalog/search', {
      params: params({ q: query.trim().slice(0, 200), limit, connectionId }),
      context: readContext(),
    });
  }

  scans(limit = 20, connectionId: number | null = null): Observable<ScanJob[]> {
    return this.http.get<ScanJob[]>('/api/catalog/scans', { params: params({ limit, connectionId }), context: readContext() });
  }

  scan(id: number): Observable<ScanJob> {
    return this.http.get<ScanJob>(`/api/catalog/scans/${id}`, { context: readContext() });
  }

  scanChanges(id: number, limit = 500): Observable<ScanChange[]> {
    return this.http.get<ScanChange[]>(`/api/catalog/scans/${id}/changes`, {
      params: params({ limit }),
      context: readContext(),
    });
  }

  /** Without `connectionId` the server scans the source configured in its properties. */
  startScan(type: ScanType, options?: WriteOptions, connectionId: number | null = null): Observable<number> {
    return this.http
      .post<IdResponse>('/api/catalog/scans', connectionId === null ? { type } : { type, connectionId }, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  source(): Observable<SourceView> {
    return this.http.get<SourceView>('/api/source', { context: readContext() });
  }
}
