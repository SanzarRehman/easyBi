import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { LibraryItem, LibraryQuery, LibraryType, Page } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** The Library (/api/library) and favorites (/api/favorites/{type}/{id}). */
@Injectable({ providedIn: 'root' })
export class LibraryApi {
  private readonly http = inject(HttpClient);

  list(query: LibraryQuery = {}): Observable<Page<LibraryItem>> {
    return this.http.get<Page<LibraryItem>>('/api/library', {
      params: params({
        tab: query.tab ?? 'all',
        type: query.type,
        q: query.q,
        workspaceId: query.workspaceId,
        page: query.page ?? 0,
        size: query.size ?? 24,
      }),
      context: readContext(),
    });
  }

  setFavorite(type: LibraryType, id: number, favorite: boolean, options?: WriteOptions): Observable<void> {
    const url = `/api/favorites/${type}/${id}`;
    return favorite
      ? this.http.put<void>(url, null, { context: writeContext(options) })
      : this.http.delete<void>(url, { context: writeContext(options) });
  }
}
