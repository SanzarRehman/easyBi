import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { RelationshipItem } from './graph-models';
import { WriteOptions, params, readContext, writeContext } from './http-options';
import {
  ApplyName,
  ColumnNamePage,
  DecideResult,
  InboxItemRef,
  InboxPage,
  InboxType,
  JoinAmbiguity,
  JoinCheck,
  JoinPreference,
  KnowledgeAiUse,
  KnowledgeDecision,
  Readiness,
  TypedJoin,
} from './knowledge-models';

export interface InboxQuery {
  schemaId?: number | null;
  type?: InboxType;
  page?: number;
  size?: number;
}

export interface ColumnNameQuery {
  schemaId: number;
  q?: string | null;
  minTables?: number;
  page?: number;
  size?: number;
}

/**
 * Knowledge preparation (/api/knowledge). Stewards (PLATFORM_ADMIN, DATA_ADMIN, DATA_STEWARD) read and type joins;
 * only PLATFORM_ADMIN and DATA_ADMIN decide inbox items, apply column meanings and change a schema's AI use.
 */
@Injectable({ providedIn: 'root' })
export class KnowledgeApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/knowledge';

  readiness(schemaId?: number | null): Observable<Readiness[]> {
    return this.http.get<Readiness[]>(`${this.base}/readiness`, { params: params({ schemaId }), context: readContext() });
  }

  inbox(query: InboxQuery = {}): Observable<InboxPage> {
    return this.http.get<InboxPage>(`${this.base}/inbox`, {
      params: params({ schemaId: query.schemaId, type: query.type ?? 'DESCRIPTION', page: query.page ?? 0, size: query.size ?? 50 }),
      context: readContext(),
    });
  }

  decide(items: InboxItemRef[], decision: KnowledgeDecision, options?: WriteOptions): Observable<DecideResult> {
    return this.http.post<DecideResult>(`${this.base}/inbox/decide`, { items, decision }, { context: writeContext(options) });
  }

  columnNames(query: ColumnNameQuery): Observable<ColumnNamePage> {
    return this.http.get<ColumnNamePage>(`${this.base}/column-names`, {
      params: params({ schemaId: query.schemaId, q: query.q?.trim() || null, minTables: query.minTables ?? 2, page: query.page ?? 0, size: query.size ?? 50 }),
      context: readContext(),
    });
  }

  applyName(body: ApplyName, options?: WriteOptions): Observable<{ columns: number }> {
    return this.http.post<{ columns: number }>(`${this.base}/column-names/apply`, body, { context: writeContext(options) });
  }

  setAiUse(schemaId: number, aiUse: KnowledgeAiUse, options?: WriteOptions): Observable<Readiness> {
    return this.http.put<Readiness>(`${this.base}/schemas/${schemaId}/ai-use`, { aiUse }, { context: writeContext(options) });
  }

  /** Silent: the form shows the parser's message next to the text box. */
  typeJoin(body: TypedJoin): Observable<RelationshipItem> {
    return this.http.post<RelationshipItem>(`${this.base}/joins`, body, { context: writeContext({ silent: true }) });
  }

  /** Starts a check of the schema's joins against its data (administrators); 409 while one runs. */
  startJoinCheck(schemaId: number): Observable<JoinCheck> {
    return this.http.post<JoinCheck>(`${this.base}/join-checks`, { schemaId }, { context: writeContext() });
  }

  joinChecks(schemaId?: number | null, limit = 5): Observable<JoinCheck[]> {
    return this.http.get<JoinCheck[]>(`${this.base}/join-checks`, { params: params({ schemaId, limit }), context: readContext() });
  }

  joinCheck(id: number): Observable<JoinCheck> {
    return this.http.get<JoinCheck>(`${this.base}/join-checks/${id}`, { context: readContext() });
  }

  joinAmbiguities(schemaId?: number | null): Observable<JoinAmbiguity[]> {
    return this.http.get<JoinAmbiguity[]>(`${this.base}/join-ambiguities`, { params: params({ schemaId }), context: readContext() });
  }

  joinPreferences(schemaId?: number | null): Observable<JoinPreference[]> {
    return this.http.get<JoinPreference[]>(`${this.base}/join-preferences`, { params: params({ schemaId }), context: readContext() });
  }

  prefer(relationshipIds: number[], note?: string | null): Observable<JoinPreference> {
    return this.http.post<JoinPreference>(`${this.base}/join-preferences`, { relationshipIds, note: note ?? null }, { context: writeContext() });
  }

  removePreference(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/join-preferences/${id}`, { context: writeContext() });
  }
}
