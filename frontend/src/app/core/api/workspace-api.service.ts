import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { IdResponse, MemberRole, SpaceAppearance, SpaceColor, SpaceIcon, SpaceUpdate, WorkspaceDetail, WorkspaceView } from './models';
import { WriteOptions, readContext, writeContext } from './http-options';

/** Workspaces and their members (/api/workspaces). */
@Injectable({ providedIn: 'root' })
export class WorkspaceApi {
  private readonly http = inject(HttpClient);

  list(): Observable<WorkspaceView[]> {
    return this.http.get<WorkspaceView[]>('/api/workspaces', { context: readContext() });
  }

  get(id: number): Observable<WorkspaceDetail> {
    return this.http.get<WorkspaceDetail>(`/api/workspaces/${id}`, { context: readContext() });
  }

  create(
    name: string,
    description: string | null,
    options?: WriteOptions,
    appearance: { color?: SpaceColor | null; icon?: SpaceIcon | null } = {},
  ): Observable<number> {
    return this.http
      .post<IdResponse>('/api/workspaces', { name, description, ...appearance }, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  /** Name, description, colour and icon (workspace ADMIN). */
  update(id: number, update: SpaceUpdate, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/workspaces/${id}`, update, { context: writeContext(options) });
  }

  appearance(): Observable<SpaceAppearance> {
    return this.http.get<SpaceAppearance>('/api/workspaces/appearance', { context: readContext() });
  }

  setMember(id: number, userId: number, role: MemberRole, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/workspaces/${id}/members/${userId}`, { role }, { context: writeContext(options) });
  }

  removeMember(id: number, userId: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/workspaces/${id}/members/${userId}`, { context: writeContext(options) });
  }

  archive(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/workspaces/${id}`, { context: writeContext(options) });
  }
}
