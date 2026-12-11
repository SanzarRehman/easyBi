import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { QueryDefinition, QueryHistoryEntry, QueryResult } from './models';
import { params, readContext } from './http-options';

/** Ad-hoc queries on datasets (/api/query). Runs are reads: the caller shows errors inline. */
@Injectable({ providedIn: 'root' })
export class QueryApi {
  private readonly http = inject(HttpClient);

  run(definition: QueryDefinition): Observable<QueryResult> {
    return this.http.post<QueryResult>('/api/query', definition, { context: readContext() });
  }

  history(datasetId?: number | null, limit = 20): Observable<QueryHistoryEntry[]> {
    return this.http.get<QueryHistoryEntry[]>('/api/query/history', { params: params({ datasetId, limit }), context: readContext() });
  }
}
