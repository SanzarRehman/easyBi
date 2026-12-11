import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { QueryDefinition, QueryExplain, QueryHistoryEntry, QueryResult, QueryValidation } from './models';
import { params, readContext } from './http-options';

/** Ad-hoc queries on datasets (/api/query). Runs are reads: the caller shows errors inline. */
@Injectable({ providedIn: 'root' })
export class QueryApi {
  private readonly http = inject(HttpClient);

  run(definition: QueryDefinition): Observable<QueryResult> {
    return this.http.post<QueryResult>('/api/query', definition, { context: readContext() });
  }

  /** Checks a definition and returns its columns without running it (any dataset reader). Silent. */
  validate(definition: QueryDefinition): Observable<QueryValidation> {
    return this.http.post<QueryValidation>('/api/query/validate', definition, { context: readContext() });
  }

  /** The compiled SQL and parameters (PLATFORM_ADMIN, DATA_ADMIN, BI_DEVELOPER only; audited). Silent. */
  explain(definition: QueryDefinition): Observable<QueryExplain> {
    return this.http.post<QueryExplain>('/api/query/explain', definition, { context: readContext() });
  }

  history(datasetId?: number | null, limit = 20): Observable<QueryHistoryEntry[]> {
    return this.http.get<QueryHistoryEntry[]>('/api/query/history', { params: params({ datasetId, limit }), context: readContext() });
  }
}
