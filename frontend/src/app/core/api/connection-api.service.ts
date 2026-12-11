import { HttpClient, HttpEvent, HttpEventType } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, filter, map } from 'rxjs';
import {
  ApiImportRequest,
  ConnectionView,
  ConnectorType,
  CopyOverview,
  CopyTableRequest,
  CreateConnectionRequest,
  FileImportRequest,
  ImportPreview,
  ImportRun,
  ImportedTable,
  ScheduleRequest,
  ScheduleView,
  TestConnectionRequest,
  TestResult,
  UpdateConnectionRequest,
  UploadEvent,
  UploadView,
} from './connection-models';
import { IdResponse } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

const BASE = '/api/connections';

/**
 * Data source connections, file and API imports, imported tables, schedules and runs (/api/connections,
 * platform and data administrators only). Secrets are only ever sent, never read back.
 */
@Injectable({ providedIn: 'root' })
export class ConnectionApi {
  private readonly http = inject(HttpClient);

  types(): Observable<ConnectorType[]> {
    return this.http.get<ConnectorType[]>(`${BASE}/types`, { context: readContext() });
  }

  list(): Observable<ConnectionView[]> {
    return this.http.get<ConnectionView[]>(BASE, { context: readContext() });
  }

  get(id: number): Observable<ConnectionView> {
    return this.http.get<ConnectionView>(`${BASE}/${id}`, { context: readContext() });
  }

  create(request: CreateConnectionRequest, options?: WriteOptions): Observable<ConnectionView> {
    return this.http.post<ConnectionView>(BASE, request, { context: writeContext(options) });
  }

  update(id: number, request: UpdateConnectionRequest, options?: WriteOptions): Observable<ConnectionView> {
    return this.http.put<ConnectionView>(`${BASE}/${id}`, request, { context: writeContext(options) });
  }

  /** 409 while datasets use the connection, unless `force`. */
  delete(id: number, force = false, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/${id}`, { params: params({ force: force || null }), context: writeContext(options) });
  }

  /** Tests unsaved settings (with `connectionId`, stored secrets fill the ones left out). */
  test(request: TestConnectionRequest, options: WriteOptions = { silent: true }): Observable<TestResult> {
    return this.http.post<TestResult>(`${BASE}/test`, request, { context: writeContext(options) });
  }

  testSaved(id: number, options: WriteOptions = { silent: true }): Observable<TestResult> {
    return this.http.post<TestResult>(`${BASE}/${id}/test`, null, { context: writeContext(options) });
  }

  /** Starts a catalog scan of the connection; resolves to the scan job id. */
  scan(id: number, type: 'FULL' | 'INCREMENTAL' | null = null, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>(`${BASE}/${id}/scan`, type ? { type } : {}, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  // ---- files ---------------------------------------------------------------------------------------------------

  /** Multipart upload (part `file`) with progress; errors are left to the caller (413, .xls 400). */
  upload(id: number, file: File): Observable<UploadEvent> {
    const body = new FormData();
    body.append('file', file, file.name);
    return this.http
      .post<UploadView>(`${BASE}/${id}/files`, body, {
        context: writeContext({ silent: true }),
        reportProgress: true,
        observe: 'events',
      })
      .pipe(
        map((event: HttpEvent<UploadView>): UploadEvent | null => {
          if (event.type === HttpEventType.UploadProgress) {
            return { kind: 'progress', loaded: event.loaded, total: event.total ?? null };
          }
          if (event.type === HttpEventType.Response && event.body) {
            return { kind: 'done', upload: event.body };
          }
          return null;
        }),
        filter((event): event is UploadEvent => event !== null),
      );
  }

  filePreview(id: number, uploadId: string, options: Record<string, unknown>): Observable<ImportPreview> {
    return this.http.post<ImportPreview>(`${BASE}/${id}/files/${encodeURIComponent(uploadId)}/preview`, { options }, {
      context: writeContext({ silent: true }),
    });
  }

  fileImport(id: number, uploadId: string, request: FileImportRequest, options: WriteOptions = { silent: true }): Observable<ImportRun> {
    return this.http.post<ImportRun>(`${BASE}/${id}/files/${encodeURIComponent(uploadId)}/import`, request, {
      context: writeContext(options),
    });
  }

  // ---- REST API ------------------------------------------------------------------------------------------------

  apiPreview(id: number, request: Record<string, unknown>): Observable<ImportPreview> {
    return this.http.post<ImportPreview>(`${BASE}/${id}/api-preview`, { request }, { context: writeContext({ silent: true }) });
  }

  apiImport(id: number, request: ApiImportRequest, options: WriteOptions = { silent: true }): Observable<ImportRun> {
    return this.http.post<ImportRun>(`${BASE}/${id}/api-import`, request, { context: writeContext(options) });
  }

  // ---- imported tables, schedules, runs -----------------------------------------------------------------------

  tables(id: number): Observable<ImportedTable[]> {
    return this.http.get<ImportedTable[]>(`${BASE}/${id}/tables`, { context: readContext() });
  }

  table(id: number, table: string): Observable<ImportedTable> {
    return this.http.get<ImportedTable>(`${BASE}/${id}/tables/${encodeURIComponent(table)}`, { context: readContext() });
  }

  deleteTable(id: number, table: string, force = false, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/${id}/tables/${encodeURIComponent(table)}`, {
      params: params({ force: force || null }),
      context: writeContext(options),
    });
  }

  /** API tables only (file tables answer 409: upload a new version instead). */
  refreshTable(id: number, table: string, options?: WriteOptions): Observable<ImportRun> {
    return this.http.post<ImportRun>(`${BASE}/${id}/tables/${encodeURIComponent(table)}/refresh`, null, { context: writeContext(options) });
  }

  schedule(id: number, table: string): Observable<ScheduleView> {
    return this.http.get<ScheduleView>(`${BASE}/${id}/tables/${encodeURIComponent(table)}/schedule`, { context: readContext() });
  }

  setSchedule(id: number, table: string, schedule: ScheduleRequest, options?: WriteOptions): Observable<ScheduleView> {
    return this.http.put<ScheduleView>(`${BASE}/${id}/tables/${encodeURIComponent(table)}/schedule`, schedule, {
      context: writeContext(options),
    });
  }

  runs(id: number, query: { table?: string | null; limit?: number } = {}): Observable<ImportRun[]> {
    return this.http.get<ImportRun[]>(`${BASE}/${id}/runs`, {
      params: params({ table: query.table, limit: query.limit ?? 50 }),
      context: readContext(),
    });
  }

  run(id: number, runId: number): Observable<ImportRun> {
    return this.http.get<ImportRun>(`${BASE}/${id}/runs/${runId}`, { context: readContext() });
  }

  // ---- import mode: copies of a live connection's tables -----------------------------------------------------

  /** The copies of live connection `id`, its copy connection and the limits. */
  copies(id: number): Observable<CopyOverview> {
    return this.http.get<CopyOverview>(`${BASE}/${id}/copy`, { context: readContext() });
  }

  /** Copies (or reloads) one catalogued table; 202 with the run on the copy connection (`run.connectionId`). */
  copyTable(id: number, request: CopyTableRequest, options: WriteOptions = { silent: true }): Observable<ImportRun> {
    return this.http.post<ImportRun>(`${BASE}/${id}/copy/tables`, request, { context: writeContext(options) });
  }
}
