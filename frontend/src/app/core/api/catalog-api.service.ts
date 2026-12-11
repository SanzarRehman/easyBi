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

  overview(): Observable<CatalogOverview> {
    return this.http.get<CatalogOverview>('/api/catalog/overview', { context: readContext() });
  }

  schemas(): Observable<SchemaView[]> {
    return this.http.get<SchemaView[]>('/api/catalog/schemas', { context: readContext() });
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

  search(query: string, limit = 30): Observable<SearchResult> {
    return this.http.get<SearchResult>('/api/catalog/search', {
      params: params({ q: query.trim().slice(0, 200), limit }),
      context: readContext(),
    });
  }

  scans(limit = 20): Observable<ScanJob[]> {
    return this.http.get<ScanJob[]>('/api/catalog/scans', { params: params({ limit }), context: readContext() });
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

  startScan(type: ScanType, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>('/api/catalog/scans', { type }, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  source(): Observable<SourceView> {
    return this.http.get<SourceView>('/api/source', { context: readContext() });
  }
}
