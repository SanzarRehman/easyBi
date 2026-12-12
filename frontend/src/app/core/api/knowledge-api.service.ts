import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { RelationshipItem } from './graph-models';
import { Page } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';
import {
  AnswerFeedback,
  ApplyName,
  AskExample,
  ExampleQuery,
  ExampleUpdate,
  FeedbackQuery,
  PromoteRequest,
  ColumnNamePage,
  DecideResult,
  DocumentExcerpt,
  DocumentFact,
  DocumentImpact,
  DocumentKind,
  FactPage,
  FactPayload,
  FactQuery,
  FactsDecided,
  InboxItemRef,
  InboxPage,
  InboxType,
  KnowledgeChange,
  ChangeStatus,
  PrepareRequest,
  PrepareResult,
  JoinAmbiguity,
  JoinCheck,
  JoinPreference,
  KnowledgeAiUse,
  KnowledgeDecision,
  KnowledgeDocument,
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

  // ---- Documents

  documents(schemaId?: number | null): Observable<KnowledgeDocument[]> {
    return this.http.get<KnowledgeDocument[]>(`${this.base}/documents`, { params: params({ schemaId }), context: readContext() });
  }

  document(id: number): Observable<KnowledgeDocument> {
    return this.http.get<KnowledgeDocument>(`${this.base}/documents/${id}`, { context: readContext() });
  }

  /** Silent: the upload form shows 400 (type, no text), 409 (already uploaded) and 413 itself. */
  uploadDocument(schemaId: number, file: File, title: string | null, kind: DocumentKind): Observable<KnowledgeDocument> {
    const body = new FormData();
    body.append('file', file, file.name);
    body.append('schemaId', String(schemaId));
    body.append('kind', kind);
    if (title?.trim()) body.append('title', title.trim());
    return this.http.post<KnowledgeDocument>(`${this.base}/documents`, body, { context: writeContext({ silent: true }) });
  }

  deleteDocument(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/documents/${id}`, { context: writeContext() });
  }

  /** Starts reading with the AI (administrators); 409 while it runs, 503 when the AI is off. */
  readDocument(id: number): Observable<KnowledgeDocument> {
    return this.http.post<KnowledgeDocument>(`${this.base}/documents/${id}/read`, null, { context: writeContext() });
  }

  facts(documentId: number, query: FactQuery = {}): Observable<FactPage> {
    return this.http.get<FactPage>(`${this.base}/documents/${documentId}/facts`, {
      params: params({ status: query.status, kind: query.kind, page: query.page ?? 0, size: query.size ?? 50 }),
      context: readContext(),
    });
  }

  excerpt(documentId: number, chunk: number): Observable<DocumentExcerpt> {
    return this.http.get<DocumentExcerpt>(`${this.base}/documents/${documentId}/excerpts/${chunk}`, { context: readContext() });
  }

  /** Silent: the fact card shows 409 problems (an unknown table, a formula) next to the fact. */
  decideFact(id: number, decision: 'APPROVE' | 'REJECT', payload?: FactPayload | null, note?: string | null): Observable<DocumentFact> {
    return this.http.post<DocumentFact>(
      `${this.base}/facts/${id}/decision`,
      { decision, payload: payload ?? null, note: note ?? null },
      { context: writeContext({ silent: true }) },
    );
  }

  decideFacts(documentId: number, ids: number[], decision: 'APPROVE' | 'REJECT'): Observable<FactsDecided> {
    return this.http.post<FactsDecided>(`${this.base}/documents/${documentId}/facts/decide`, { ids, decision }, { context: writeContext() });
  }

  documentImpact(documentId: number): Observable<DocumentImpact> {
    return this.http.get<DocumentImpact>(`${this.base}/documents/${documentId}/impact`, { context: readContext() });
  }

  // ---- Changes and preparing

  changes(schemaId?: number | null, status?: ChangeStatus | null, limit = 50): Observable<KnowledgeChange[]> {
    return this.http.get<KnowledgeChange[]>(`${this.base}/changes`, { params: params({ schemaId, status, limit }), context: readContext() });
  }

  markChangeHandled(id: number): Observable<KnowledgeChange> {
    return this.http.post<KnowledgeChange>(`${this.base}/changes/${id}/handled`, null, { context: writeContext() });
  }

  /** Administrators: describe the undescribed tables and check the joins of a schema. */
  prepare(schemaId: number, request: PrepareRequest = {}): Observable<PrepareResult> {
    return this.http.post<PrepareResult>(`${this.base}/schemas/${schemaId}/prepare`, request, { context: writeContext() });
  }

  // ---- Ratings of answers and verified examples

  feedback(query: FeedbackQuery = {}): Observable<Page<AnswerFeedback>> {
    return this.http.get<Page<AnswerFeedback>>(`${this.base}/feedback`, {
      params: params({ status: query.status, rating: query.rating, workspaceId: query.workspaceId, page: query.page ?? 0, size: query.size ?? 25 }),
      context: readContext(),
    });
  }

  reviewFeedback(id: number, note: string | null = null): Observable<AnswerFeedback> {
    return this.http.post<AnswerFeedback>(`${this.base}/feedback/${id}/review`, { note }, { context: writeContext() });
  }

  /** Silent: the form shows why the answer cannot be saved (an invalid query, no access to the dataset). */
  promoteFeedback(id: number, request: PromoteRequest): Observable<AnswerFeedback> {
    return this.http.post<AnswerFeedback>(`${this.base}/feedback/${id}/example`, request, { context: writeContext({ silent: true }) });
  }

  examples(query: ExampleQuery = {}): Observable<Page<AskExample>> {
    return this.http.get<Page<AskExample>>(`${this.base}/examples`, {
      params: params({ workspaceId: query.workspaceId, status: query.status, q: query.q?.trim(), page: query.page ?? 0, size: query.size ?? 25 }),
      context: readContext(),
    });
  }

  /** Silent: the card shows why the change was refused. */
  updateExample(id: number, update: ExampleUpdate): Observable<AskExample> {
    return this.http.patch<AskExample>(`${this.base}/examples/${id}`, update, { context: writeContext({ silent: true }) });
  }

  deleteExample(id: number): Observable<void> {
    return this.http.delete<void>(`${this.base}/examples/${id}`, { context: writeContext() });
  }
}
