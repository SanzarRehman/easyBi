import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { SubscriptionRequest, SubscriptionRun, SubscriptionView } from './delivery-models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/**
 * Subscriptions (/api/subscriptions): scheduled emails of a report or dashboard. Each recipient gets their own data.
 * The list holds the caller's own subscriptions and those they receive; only the owner changes, sends or deletes.
 */
@Injectable({ providedIn: 'root' })
export class SubscriptionApi {
  private readonly http = inject(HttpClient);

  list(): Observable<SubscriptionView[]> {
    return this.http.get<SubscriptionView[]>('/api/subscriptions', { context: readContext() });
  }

  create(request: SubscriptionRequest, options?: WriteOptions): Observable<SubscriptionView> {
    return this.http.post<SubscriptionView>('/api/subscriptions', request, { context: writeContext(options) });
  }

  update(id: number, request: SubscriptionRequest, options?: WriteOptions): Observable<SubscriptionView> {
    return this.http.put<SubscriptionView>(`/api/subscriptions/${id}`, request, { context: writeContext(options) });
  }

  setEnabled(id: number, enabled: boolean, options?: WriteOptions): Observable<SubscriptionView> {
    return this.http.post<SubscriptionView>(`/api/subscriptions/${id}/${enabled ? 'resume' : 'pause'}`, null, {
      context: writeContext(options),
    });
  }

  delete(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/subscriptions/${id}`, { context: writeContext(options) });
  }

  /** Takes the caller off the recipients. */
  unsubscribe(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/subscriptions/${id}/recipients/me`, { context: writeContext(options) });
  }

  sendNow(id: number, options?: WriteOptions): Observable<SubscriptionRun> {
    return this.http.post<SubscriptionRun>(`/api/subscriptions/${id}/send`, null, { context: writeContext(options) });
  }

  runs(id: number, limit = 20): Observable<SubscriptionRun[]> {
    return this.http.get<SubscriptionRun[]>(`/api/subscriptions/${id}/runs`, { params: params({ limit }), context: readContext() });
  }
}
