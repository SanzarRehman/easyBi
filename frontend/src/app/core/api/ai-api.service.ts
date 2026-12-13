import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AiStatus, AskRequest, AskResponse, AskSaveRequest, AskSaveResponse, ExplainRequest, ExplainResponse } from './models';
import { readContext, writeContext } from './http-options';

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

  /** Saves an answer as a report in one step (its proposed dataset too). Silent: the save dialog shows the error. */
  saveAnswer(request: AskSaveRequest): Observable<AskSaveResponse> {
    return this.http.post<AskSaveResponse>('/api/ai/ask/save', request, { context: writeContext({ silent: true }) });
  }

  explain(request: ExplainRequest): Observable<ExplainResponse> {
    return this.http.post<ExplainResponse>('/api/ai/explain', request, { context: readContext() });
  }
}
