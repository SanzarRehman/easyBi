import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  FailedObject,
  FailedStatusFilter,
  GraphStatus,
  GraphSync,
  ImpactResult,
  JoinPathResult,
  LineageResult,
  LineageType,
  Neighbourhood,
  ProfileJob,
  RelationshipCreate,
  RelationshipItem,
  RelationshipPage,
  RelationshipPatch,
  RelationshipQuery,
  RetryResult,
  TableProfile,
} from './graph-models';
import { IdResponse } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Relationship registry (/api/relationships): readers list, reviewers approve, reject, edit, create and delete. */
@Injectable({ providedIn: 'root' })
export class RelationshipApi {
  private readonly http = inject(HttpClient);

  list(query: RelationshipQuery = {}): Observable<RelationshipPage> {
    return this.http.get<RelationshipPage>('/api/relationships', {
      params: params({
        state: query.state,
        method: query.method,
        tableId: query.tableId,
        q: query.q?.trim() || null,
        schemaId: query.schemaId,
        connectionId: query.connectionId,
        minConfidence: query.minConfidence,
        includeRemoved: query.includeRemoved || null,
        page: query.page ?? 0,
        size: Math.min(query.size ?? 50, 100),
      }),
      context: readContext(),
    });
  }

  /** The number of relationships waiting for a review (one tiny page, read `total`). */
  pendingCount(): Observable<number> {
    return this.list({ state: 'PENDING_REVIEW', size: 1 }).pipe(map((p) => p.total));
  }

  get(id: number): Observable<RelationshipItem> {
    return this.http.get<RelationshipItem>(`/api/relationships/${id}`, { context: readContext() });
  }

  approve(id: number, note: string | null = null, options?: WriteOptions): Observable<RelationshipItem> {
    return this.http.post<RelationshipItem>(`/api/relationships/${id}/approve`, note ? { note } : {}, { context: writeContext(options) });
  }

  reject(id: number, note: string | null = null, options?: WriteOptions): Observable<RelationshipItem> {
    return this.http.post<RelationshipItem>(`/api/relationships/${id}/reject`, note ? { note } : {}, { context: writeContext(options) });
  }

  update(id: number, patch: RelationshipPatch, options?: WriteOptions): Observable<RelationshipItem> {
    return this.http.patch<RelationshipItem>(`/api/relationships/${id}`, patch, { context: writeContext(options) });
  }

  create(request: RelationshipCreate, options?: WriteOptions): Observable<RelationshipItem> {
    return this.http.post<RelationshipItem>('/api/relationships', request, { context: writeContext(options) });
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/relationships/${id}`, { context: writeContext(options) });
  }
}

/** Graph status, sync, join paths, lineage, impact and neighbourhoods (/api/graph). */
@Injectable({ providedIn: 'root' })
export class GraphApi {
  private readonly http = inject(HttpClient);

  status(): Observable<GraphStatus> {
    return this.http.get<GraphStatus>('/api/graph/status', { context: readContext() });
  }

  syncs(limit = 20): Observable<GraphSync[]> {
    return this.http.get<GraphSync[]>('/api/graph/syncs', { params: params({ limit }), context: readContext() });
  }

  sync(id: number): Observable<GraphSync> {
    return this.http.get<GraphSync>(`/api/graph/syncs/${id}`, { context: readContext() });
  }

  /** A full rebuild (reviewers). 503 when Neo4j is down. */
  rebuild(options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>('/api/graph/sync', {}, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  joinPath(from: number, to: number, includePending = false): Observable<JoinPathResult> {
    return this.http.get<JoinPathResult>('/api/graph/join-path', {
      params: params({ from, to, includePending }),
      context: readContext(),
    });
  }

  lineage(type: LineageType, id: number, depth = 3): Observable<LineageResult> {
    return this.http.get<LineageResult>('/api/graph/lineage', {
      params: params({ type, id, depth: Math.max(1, Math.min(depth, 10)) }),
      context: readContext(),
    });
  }

  impact(type: 'TABLE' | 'COLUMN', id: number): Observable<ImpactResult> {
    return this.http.get<ImpactResult>('/api/graph/impact', { params: params({ type, id }), context: readContext() });
  }

  /** Needs Neo4j: 503 "Graph unavailable" when it is down. */
  neighbourhood(target: { uid: string } | { type: LineageType; id: number }, hops = 1, limit = 150): Observable<Neighbourhood> {
    return this.http.get<Neighbourhood>('/api/graph/neighbourhood', {
      params: params({
        ...('uid' in target ? { uid: target.uid } : { type: target.type, id: target.id }),
        hops: Math.max(1, Math.min(hops, 3)),
        limit: Math.max(1, Math.min(limit, 300)),
      }),
      context: readContext(),
    });
  }

  failedObjects(connectionId: number | null = null, status: FailedStatusFilter = 'FAILED'): Observable<FailedObject[]> {
    return this.http.get<FailedObject[]>('/api/catalog/failed-objects', {
      params: params({ connectionId, status }),
      context: readContext(),
    });
  }

  /** Scan operators. Without ids: every open failure of the connection. */
  retryFailed(connectionId: number, ids: number[] | null = null, options?: WriteOptions): Observable<RetryResult> {
    return this.http.post<RetryResult>(
      '/api/catalog/failed-objects/retry',
      ids?.length ? { connectionId, ids } : { connectionId },
      { context: writeContext(options) },
    );
  }
}

/** Column profiling (/api/profiles): PLATFORM_ADMIN, DATA_ADMIN and DATA_STEWARD only. */
@Injectable({ providedIn: 'root' })
export class ProfileApi {
  private readonly http = inject(HttpClient);

  /** 400 out of the graph scope, 404 unknown, 409 while a job runs on the same connection. */
  start(target: { tableId: number } | { schemaId: number }, options?: WriteOptions): Observable<number> {
    return this.http.post<IdResponse>('/api/profiles/jobs', target, { context: writeContext(options) }).pipe(map((r) => r.id));
  }

  /** Latest jobs, newest first; `tableId` keeps one table's jobs. */
  jobs(limit = 20, tableId: number | null = null): Observable<ProfileJob[]> {
    return this.http.get<ProfileJob[]>('/api/profiles/jobs', { params: params({ limit, tableId }), context: readContext() });
  }

  job(id: number): Observable<ProfileJob> {
    return this.http.get<ProfileJob>(`/api/profiles/jobs/${id}`, { context: readContext() });
  }

  /** 404 when the table was never profiled. */
  table(tableId: number): Observable<TableProfile> {
    return this.http.get<TableProfile>(`/api/profiles/tables/${tableId}`, { context: readContext() });
  }
}
