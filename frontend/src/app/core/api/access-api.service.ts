import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import {
  Attribute,
  AttributeRequest,
  ColumnPolicy,
  ColumnPolicyRequest,
  IdResponse,
  RowPolicy,
  RowPolicyRequest,
  TableAccessPlan,
  UserValues,
} from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

/** Data access administration: attributes, user values, row and column policies, effective access (/api/access). */
@Injectable({ providedIn: 'root' })
export class AccessApi {
  private readonly http = inject(HttpClient);

  attributes(): Observable<Attribute[]> {
    return this.http.get<Attribute[]>('/api/access/attributes', { context: readContext() });
  }

  createAttribute(body: AttributeRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>('/api/access/attributes', body, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  updateAttribute(id: number, body: AttributeRequest, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/access/attributes/${id}`, body, { context: writeContext(options) });
  }

  deleteAttribute(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/access/attributes/${id}`, { context: writeContext(options) });
  }

  userValues(userId: number): Observable<UserValues> {
    return this.http.get<UserValues>(`/api/access/users/${userId}/values`, { context: readContext() });
  }

  setUserValues(userId: number, attributeId: number, values: string[], options?: WriteOptions): Observable<void> {
    return this.http.put<void>(
      `/api/access/users/${userId}/values/${attributeId}`,
      { values },
      { context: writeContext(options) },
    );
  }

  rowPolicies(tableId?: number | null): Observable<RowPolicy[]> {
    return this.http.get<RowPolicy[]>('/api/access/row-policies', {
      params: params({ tableId }),
      context: readContext(),
    });
  }

  createRowPolicy(body: RowPolicyRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>('/api/access/row-policies', body, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  updateRowPolicy(id: number, body: RowPolicyRequest, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/access/row-policies/${id}`, body, { context: writeContext(options) });
  }

  /** Turns a row policy on or off (PATCH, nothing else changes). */
  setRowPolicyEnabled(id: number, enabled: boolean, options?: WriteOptions): Observable<void> {
    return this.http.patch<void>(`/api/access/row-policies/${id}`, { enabled }, { context: writeContext(options) });
  }

  deleteRowPolicy(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/access/row-policies/${id}`, { context: writeContext(options) });
  }

  columnPolicies(tableId?: number | null): Observable<ColumnPolicy[]> {
    return this.http.get<ColumnPolicy[]>('/api/access/column-policies', {
      params: params({ tableId }),
      context: readContext(),
    });
  }

  createColumnPolicy(body: ColumnPolicyRequest, options?: WriteOptions): Observable<number> {
    return this.http
      .post<IdResponse>('/api/access/column-policies', body, { context: writeContext(options) })
      .pipe(map((r) => r.id));
  }

  updateColumnPolicy(id: number, body: ColumnPolicyRequest, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/access/column-policies/${id}`, body, { context: writeContext(options) });
  }

  /** Turns a column policy on or off (PATCH, nothing else changes). */
  setColumnPolicyEnabled(id: number, enabled: boolean, options?: WriteOptions): Observable<void> {
    return this.http.patch<void>(`/api/access/column-policies/${id}`, { enabled }, { context: writeContext(options) });
  }

  deleteColumnPolicy(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/access/column-policies/${id}`, { context: writeContext(options) });
  }

  effective(userId: number, tableId: number): Observable<TableAccessPlan> {
    return this.http.get<TableAccessPlan>('/api/access/effective', {
      params: params({ userId, tableId }),
      context: readContext(),
    });
  }
}
