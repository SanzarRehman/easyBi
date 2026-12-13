import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { params, readContext } from './http-options';
import { SetupOverview, SetupStatus } from './setup-models';

/**
 * The guided setup flow (/api/setup, read only): every connection with its schemas' progress, and the steps of one
 * connection and schema. The actions it leads to use their own APIs (connections, knowledge).
 */
@Injectable({ providedIn: 'root' })
export class SetupApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/setup';

  connections(): Observable<SetupOverview> {
    return this.http.get<SetupOverview>(`${this.base}/connections`, { context: readContext() });
  }

  /** Without a schema the server picks the first one in the graph scope that has tables. */
  status(connectionId: number, schemaId?: number | null): Observable<SetupStatus> {
    return this.http.get<SetupStatus>(`${this.base}/status`, {
      params: params({ connection: connectionId, schema: schemaId }),
      context: readContext(),
    });
  }
}
