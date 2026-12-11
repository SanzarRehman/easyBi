import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { WriteOptions, params, readContext, writeContext } from './http-options';
import { VirtualTableCreate, VirtualTableUpdate, VirtualTableView, VirtualValidation } from './virtual-table-models';

const BASE = '/api/virtual-tables';

/**
 * Custom SQL tables. Readers: PLATFORM_ADMIN, DATA_ADMIN, BI_DEVELOPER, DATA_STEWARD, AUDITOR; authors (validate,
 * create, change, refresh, delete): PLATFORM_ADMIN and DATA_ADMIN. SQL errors are 400 with `errors[]` (code, message,
 * path "sql", position), so checks and saves are silent: the editor shows them in place.
 */
@Injectable({ providedIn: 'root' })
export class VirtualTableApi {
  private readonly http = inject(HttpClient);

  list(connectionId: number | null = null): Observable<VirtualTableView[]> {
    return this.http.get<VirtualTableView[]>(BASE, { params: params({ connectionId }), context: readContext() });
  }

  get(id: number): Observable<VirtualTableView> {
    return this.http.get<VirtualTableView>(`${BASE}/${id}`, { context: readContext() });
  }

  validate(connectionId: number, sql: string): Observable<VirtualValidation> {
    return this.http.post<VirtualValidation>(`${BASE}/validate`, { connectionId, sql }, { context: writeContext({ silent: true }) });
  }

  /** 409 when the connection already has a custom SQL table of that name. */
  create(request: VirtualTableCreate): Observable<VirtualTableView> {
    return this.http.post<VirtualTableView>(BASE, request, { context: writeContext({ silent: true }) });
  }

  update(id: number, request: VirtualTableUpdate): Observable<VirtualTableView> {
    return this.http.put<VirtualTableView>(`${BASE}/${id}`, request, { context: writeContext({ silent: true }) });
  }

  /** Runs the SQL again: OK, SOURCE_CHANGED (with `drift`) or ERROR (with `lastError`). */
  refresh(id: number, options?: WriteOptions): Observable<VirtualTableView> {
    return this.http.post<VirtualTableView>(`${BASE}/${id}/refresh`, null, { context: writeContext(options) });
  }

  /** 409 while datasets use it, unless `force`. */
  delete(id: number, force = false, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/${id}`, { params: params({ force: force || null }), context: writeContext(options) });
  }
}
