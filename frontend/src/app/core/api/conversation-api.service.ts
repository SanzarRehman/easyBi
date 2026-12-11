import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ConversationCreate, ConversationDetail, ConversationQuery, ConversationSummary, Page } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/**
 * Saved Ask conversations (/api/conversations, owner only). Asking is silent like the rest of the AI calls: the
 * conversation view shows friendly messages itself (core/ai/ai-errors.ts).
 */
@Injectable({ providedIn: 'root' })
export class ConversationApi {
  private readonly http = inject(HttpClient);

  list(query: ConversationQuery = {}): Observable<Page<ConversationSummary>> {
    return this.http.get<Page<ConversationSummary>>('/api/conversations', {
      params: params({ q: query.q, archived: query.archived ?? false, page: query.page ?? 0, size: query.size ?? 20 }),
      context: readContext(),
    });
  }

  get(id: number): Observable<ConversationDetail> {
    return this.http.get<ConversationDetail>(`/api/conversations/${id}`, { context: readContext() });
  }

  create(request: ConversationCreate): Observable<ConversationDetail> {
    return this.http.post<ConversationDetail>('/api/conversations', { run: true, ...request }, { context: readContext() });
  }

  ask(id: number, question: string, datasetId: number | null = null): Observable<ConversationDetail> {
    return this.http.post<ConversationDetail>(`/api/conversations/${id}/messages`, { question, datasetId, run: true }, { context: readContext() });
  }

  /** Answers a stored clarification of the conversation with the index of the chosen option. */
  choose(id: number, clarificationId: number, choice: number): Observable<ConversationDetail> {
    return this.http.post<ConversationDetail>(`/api/conversations/${id}/messages`, { clarificationId, choice, run: true }, { context: readContext() });
  }

  update(id: number, patch: { title?: string; archived?: boolean }, options?: WriteOptions): Observable<ConversationDetail> {
    return this.http.patch<ConversationDetail>(`/api/conversations/${id}`, patch, { context: writeContext(options) });
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/conversations/${id}`, { context: writeContext(options) });
  }
}
