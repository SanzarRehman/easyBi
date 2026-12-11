import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AiStatus, AskRequest, AskResponse, ExplainRequest, ExplainResponse } from './models';
import { readContext } from './http-options';

/**
 * The AI assistant (/api/ai): status, Ask (question → report draft) and Explain (insights about a result).
 * Every call is silent: the AI panels show friendly messages themselves (see core/ai/ai-errors.ts).
 */
@Injectable({ providedIn: 'root' })
export class AiApi {
  private readonly http = inject(HttpClient);

  status(): Observable<AiStatus> {
    return this.http.get<AiStatus>('/api/ai/status', { context: readContext() });
  }

  ask(request: AskRequest): Observable<AskResponse> {
    return this.http.post<AskResponse>('/api/ai/ask', request, { context: readContext() });
  }

  explain(request: ExplainRequest): Observable<ExplainResponse> {
    return this.http.post<ExplainResponse>('/api/ai/explain', request, { context: readContext() });
  }
}
