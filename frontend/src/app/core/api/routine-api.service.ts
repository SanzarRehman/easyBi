import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { RoutineRequest, RoutineRun, RoutineView } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Routines (/api/routines, owner only): scheduled report checks with an optional condition. */
@Injectable({ providedIn: 'root' })
export class RoutineApi {
  private readonly http = inject(HttpClient);

  list(): Observable<RoutineView[]> {
    return this.http.get<RoutineView[]>('/api/routines', { context: readContext() });
  }

  get(id: number): Observable<RoutineView> {
    return this.http.get<RoutineView>(`/api/routines/${id}`, { context: readContext() });
  }

  create(request: RoutineRequest, options?: WriteOptions): Observable<RoutineView> {
    return this.http.post<RoutineView>('/api/routines', request, { context: writeContext(options) });
  }

  update(id: number, request: RoutineRequest, options?: WriteOptions): Observable<RoutineView> {
    return this.http.put<RoutineView>(`/api/routines/${id}`, request, { context: writeContext(options) });
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/routines/${id}`, { context: writeContext(options) });
  }

  run(id: number, options?: WriteOptions): Observable<RoutineRun> {
    return this.http.post<RoutineRun>(`/api/routines/${id}/run`, null, { context: writeContext(options) });
  }

  runs(id: number, limit = 50): Observable<RoutineRun[]> {
    return this.http.get<RoutineRun[]>(`/api/routines/${id}/runs`, { params: params({ limit }), context: readContext() });
  }
}
