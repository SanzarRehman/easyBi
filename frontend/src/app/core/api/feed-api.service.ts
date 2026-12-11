import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { FeedPage, FeedRefresh, FollowView } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** The feed (/api/feed) and followed reports (/api/follows). */
@Injectable({ providedIn: 'root' })
export class FeedApi {
  private readonly http = inject(HttpClient);

  list(query: { before?: number | null; limit?: number; unreadOnly?: boolean } = {}): Observable<FeedPage> {
    return this.http.get<FeedPage>('/api/feed', {
      params: params({ before: query.before, limit: query.limit ?? 20, unreadOnly: query.unreadOnly ?? false }),
      context: readContext(),
    });
  }

  unreadCount(): Observable<number> {
    return this.http.get<{ count: number }>('/api/feed/unread-count', { context: readContext() }).pipe(map((r) => r.count));
  }

  markRead(id: number, options: WriteOptions = { silent: true }): Observable<void> {
    return this.http.post<void>(`/api/feed/${id}/read`, null, { context: writeContext(options) });
  }

  markAllRead(options?: WriteOptions): Observable<number> {
    return this.http.post<{ updated: number }>('/api/feed/read-all', null, { context: writeContext(options) }).pipe(map((r) => r.updated));
  }

  /** Checks followed reports now; a second call within 5 minutes answers 429 with the wait in the message. */
  refresh(options?: WriteOptions): Observable<FeedRefresh> {
    return this.http.post<FeedRefresh>('/api/feed/refresh', null, { context: writeContext(options) });
  }

  follows(): Observable<FollowView[]> {
    return this.http.get<FollowView[]>('/api/follows', { context: readContext() });
  }

  setFollow(reportId: number, follow: boolean, options?: WriteOptions): Observable<void> {
    const url = `/api/follows/reports/${reportId}`;
    return follow ? this.http.put<void>(url, null, { context: writeContext(options) }) : this.http.delete<void>(url, { context: writeContext(options) });
  }
}
