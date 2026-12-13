import { HttpClient, HttpContext, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ALLOW_ANONYMOUS, SILENT_ERRORS } from '../http/api-error';
import { DashboardRun, DashboardRunRequest, QueryResult } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';
import {
  CreateEmbedTokenRequest,
  CreatedEmbedToken,
  CreatedShareLink,
  EmbedConfig,
  EmbedDashboard,
  EmbedReport,
  EmbedReportRunRequest,
  EmbedToken,
  RedeemedShare,
  ShareItemType,
  ShareLevel,
  SharedItem,
  SharesView,
  itemPath,
} from './share-models';

/** The header that carries a public embed token to the API (never the URL). */
export const EMBED_TOKEN_HEADER = 'X-Embed-Token';

/** Sharing one item with people or by link (/api/shares) and embed tokens (/api/embed). */
@Injectable({ providedIn: 'root' })
export class ShareApi {
  private readonly http = inject(HttpClient);

  shares(type: ShareItemType, id: number): Observable<SharesView> {
    return this.http.get<SharesView>(`/api/shares/${itemPath(type, id)}`, { context: readContext() });
  }

  share(type: ShareItemType, id: number, userId: number, level: ShareLevel, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/shares/${itemPath(type, id)}/users/${userId}`, { level }, { context: writeContext(options) });
  }

  unshare(type: ShareItemType, id: number, userId: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/shares/${itemPath(type, id)}/users/${userId}`, { context: writeContext(options) });
  }

  createLink(type: ShareItemType, id: number, options?: WriteOptions): Observable<CreatedShareLink> {
    return this.http.post<CreatedShareLink>(`/api/shares/${itemPath(type, id)}/link`, null, { context: writeContext(options) });
  }

  revokeLink(type: ShareItemType, id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/shares/${itemPath(type, id)}/link`, { context: writeContext(options) });
  }

  /** Opens an organisation link: the token goes in the body. */
  redeem(token: string): Observable<RedeemedShare> {
    return this.http.post<RedeemedShare>('/api/shares/redeem', { token }, { context: writeContext({ silent: true }) });
  }

  sharedWithMe(): Observable<SharedItem[]> {
    return this.http.get<SharedItem[]>('/api/shares/with-me', { context: readContext() });
  }

  embedConfig(): Observable<EmbedConfig> {
    return this.http.get<EmbedConfig>('/api/embed/config', { context: readContext() });
  }

  /** One item's public tokens, or every token (platform administrators) without an item. */
  embedTokens(type?: ShareItemType, id?: number): Observable<EmbedToken[]> {
    return this.http.get<EmbedToken[]>('/api/embed/tokens', {
      params: params({ type: type?.toLowerCase(), id }),
      context: readContext(),
    });
  }

  createEmbedToken(request: CreateEmbedTokenRequest, options?: WriteOptions): Observable<CreatedEmbedToken> {
    return this.http.post<CreatedEmbedToken>('/api/embed/tokens', request, { context: writeContext(options) });
  }

  revokeEmbedToken(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`/api/embed/tokens/${id}`, { context: writeContext(options) });
  }

  // ---- anonymous public embeds (no session; the token is a header) --------------------------------------------

  publicDashboard(id: number, token: string): Observable<EmbedDashboard> {
    return this.http.get<EmbedDashboard>(`/api/embed/public/dashboards/${id}`, publicOptions(token));
  }

  runPublicDashboard(id: number, token: string, request: DashboardRunRequest): Observable<DashboardRun> {
    return this.http.post<DashboardRun>(`/api/embed/public/dashboards/${id}/run`, request, publicOptions(token));
  }

  publicReport(id: number, token: string): Observable<EmbedReport> {
    return this.http.get<EmbedReport>(`/api/embed/public/reports/${id}`, publicOptions(token));
  }

  runPublicReport(id: number, token: string, request: EmbedReportRunRequest): Observable<QueryResult> {
    return this.http.post<QueryResult>(`/api/embed/public/reports/${id}/run`, request, publicOptions(token));
  }
}

function publicOptions(token: string): { headers: HttpHeaders; context: HttpContext } {
  return {
    headers: new HttpHeaders({ [EMBED_TOKEN_HEADER]: token }),
    // The embed page shows its own error state; a 401 here must never send anyone to the sign-in page.
    context: new HttpContext().set(SILENT_ERRORS, true).set(ALLOW_ANONYMOUS, true),
  };
}
