import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { EmbeddingJob, EmbeddingStatus, EvalRun, EvalRunRequest, GoldSetSummary } from './ai-admin-models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/**
 * Embeddings for hybrid retrieval (/api/ai/embeddings, PLATFORM_ADMIN and DATA_ADMIN). A rebuild answers 409 while a
 * job runs, without a model or without pgvector, and 503 when the assistant is off.
 */
@Injectable({ providedIn: 'root' })
export class EmbeddingApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/ai/embeddings';

  status(): Observable<EmbeddingStatus> {
    return this.http.get<EmbeddingStatus>(`${this.base}/status`, { context: readContext() });
  }

  rebuild(full: boolean, options: WriteOptions = { silent: true }): Observable<EmbeddingJob> {
    return this.http.post<EmbeddingJob>(`${this.base}/rebuild`, full ? { full: true } : {}, { context: writeContext(options) });
  }

  jobs(limit = 20): Observable<EmbeddingJob[]> {
    return this.http.get<EmbeddingJob[]>(`${this.base}/jobs`, { params: params({ limit }), context: readContext() });
  }

  job(id: number): Observable<EmbeddingJob> {
    return this.http.get<EmbeddingJob>(`${this.base}/jobs/${id}`, { context: readContext() });
  }

  cancel(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`${this.base}/jobs/${id}/cancel`, null, { context: writeContext(options) });
  }
}

/**
 * The Ask accuracy eval harness (/api/ai/eval, PLATFORM_ADMIN and DATA_ADMIN; one run at a time). Starting a run
 * answers 503 when the assistant is off and 409 while another run is going.
 */
@Injectable({ providedIn: 'root' })
export class EvalApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/ai/eval';

  goldSets(): Observable<GoldSetSummary[]> {
    return this.http.get<GoldSetSummary[]>(`${this.base}/gold-sets`, { context: readContext() });
  }

  start(request: EvalRunRequest, options: WriteOptions = { silent: true }): Observable<EvalRun> {
    return this.http.post<EvalRun>(`${this.base}/runs`, request, { context: writeContext(options) });
  }

  /** Newest first, without results. */
  runs(goldSetId: string | null = null, limit = 50): Observable<EvalRun[]> {
    return this.http.get<EvalRun[]>(`${this.base}/runs`, { params: params({ goldSetId, limit }), context: readContext() });
  }

  /** One run with its `results`. */
  run(id: number): Observable<EvalRun> {
    return this.http.get<EvalRun>(`${this.base}/runs/${id}`, { context: readContext() });
  }

  cancel(id: number, options?: WriteOptions): Observable<void> {
    return this.http.post<void>(`${this.base}/runs/${id}/cancel`, null, { context: writeContext(options) });
  }
}
