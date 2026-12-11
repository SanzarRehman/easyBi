import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { CreateUserRequest, DirectoryUser, IdResponse, Role, UserView } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/**
 * User administration (/api/admin/users, PLATFORM_ADMIN only). In OIDC mode the backend answers 409
 * "managed in Keycloak" to create / roles / password; enabling and disabling still works.
 */
@Injectable({ providedIn: 'root' })
export class UsersApi {
  private readonly http = inject(HttpClient);

  /**
   * People picker (GET /api/users/directory): enabled users matching `q`, at most `limit` (≤ 50). Open to every
   * role except plain viewers, and to viewers who administer a workspace.
   */
  directory(q?: string | null, limit = 20): Observable<DirectoryUser[]> {
    return this.http.get<DirectoryUser[]>('/api/users/directory', {
      params: params({ q: q?.trim().slice(0, 100), limit: Math.min(Math.max(limit, 1), 50) }),
      context: readContext(),
    });
  }

  list(): Observable<UserView[]> {
    return this.http.get<UserView[]>('/api/admin/users', { context: readContext() });
  }

  create(body: CreateUserRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>('/api/admin/users', body, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  setRoles(id: number, roles: Role[], options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/admin/users/${id}/roles`, { roles }, { context: writeContext(options) });
  }

  setEnabled(id: number, enabled: boolean, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/admin/users/${id}/enabled`, { enabled }, { context: writeContext(options) });
  }

  resetPassword(id: number, password: string, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/admin/users/${id}/password`, { password }, { context: writeContext(options) });
  }
}
