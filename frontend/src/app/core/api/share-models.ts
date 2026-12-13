// Sharing one dashboard or report, organisation links and embeds (/api/shares, /api/embed).

import { DashboardFilter, DashboardLayout, DashboardReportRef, FieldDataType, QueryDefinition, QueryFilter, ReportDrill, VisualSpec } from './models';

export type ShareItemType = 'DASHBOARD' | 'REPORT';
/** VIEW runs the published version; EDIT acts as a contributor on that one item (workspace members only). */
export type ShareLevel = 'VIEW' | 'EDIT';

export interface ShareEntry {
  userId: number;
  username: string;
  displayName: string | null;
  level: ShareLevel;
  /** They opened the organisation link (revoking it removes this access). */
  viaLink: boolean;
  workspaceMember: boolean;
  sharedBy: string;
  sharedAt: string;
}

/** The item's active link; its token is only ever shown once, when created. */
export interface ShareLinkInfo {
  id: number;
  createdBy: string;
  createdAt: string;
  usedBy: number;
}

export interface SharesView {
  itemType: ShareItemType;
  itemId: number;
  people: ShareEntry[];
  link: ShareLinkInfo | null;
}

export interface CreatedShareLink {
  id: number;
  token: string;
  createdAt: string;
}

export interface RedeemedShare {
  itemType: ShareItemType;
  itemId: number;
}

export interface SharedItem {
  itemType: ShareItemType;
  itemId: number;
  name: string;
  description: string | null;
  visualType: string | null;
  level: ShareLevel;
  viaLink: boolean;
  sharedBy: string;
  sharedAt: string;
}

export interface EmbedConfig {
  publicEnabled: boolean;
  /** Sites (besides EasyBI) that may frame SECURE embeds. */
  allowedOrigins: string[];
  defaultExpiryDays: number;
  maxExpiryDays: number;
}

export type EmbedTokenStatus = 'ACTIVE' | 'EXPIRED' | 'REVOKED';

export interface EmbedToken {
  id: number;
  itemType: ShareItemType;
  itemId: number;
  itemName: string | null;
  label: string | null;
  allowedOrigins: string[];
  createdBy: string;
  createdAt: string;
  expiresAt: string;
  revokedAt: string | null;
  revokedBy: string | null;
  useCount: number;
  lastUsedAt: string | null;
  status: EmbedTokenStatus;
}

export interface CreateEmbedTokenRequest {
  itemType: ShareItemType;
  itemId: number;
  label?: string | null;
  expiresInDays?: number | null;
  allowedOrigins?: string[];
}

/** `token` is shown this once and never stored. */
export interface CreatedEmbedToken {
  view: EmbedToken;
  token: string;
}

/** A field an embed can filter on (as the token's creator sees it). */
export interface EmbedField {
  datasetId: number;
  name: string;
  label: string;
  dataType: FieldDataType;
  masked: boolean;
}

/** A hierarchy an embed may drill along (cut before the first level hidden from the token's creator). */
export interface EmbedHierarchy {
  datasetId: number;
  name: string;
  levels: string[];
}

export interface EmbedDashboard {
  id: number;
  name: string;
  description: string | null;
  layout: DashboardLayout;
  filters: DashboardFilter[];
  reports: DashboardReportRef[];
  fields: EmbedField[];
  hierarchies?: EmbedHierarchy[];
}

export interface EmbedReport {
  id: number;
  name: string;
  description: string | null;
  datasetId: number;
  visual: VisualSpec;
  query: QueryDefinition;
  fields: EmbedField[];
  hierarchies?: EmbedHierarchy[];
}

export interface EmbedReportRunRequest {
  filters?: QueryFilter[];
  drill?: ReportDrill | null;
}

/** The share and embed URLs of an item, from the app's own origin. */
export function itemPath(type: ShareItemType, id: number): string {
  return type === 'DASHBOARD' ? `dashboards/${id}` : `reports/${id}`;
}

export function shareLinkUrl(origin: string, token: string): string {
  // The token is in the fragment: browsers never send it to a server or put it in a Referer.
  return `${origin}/share#${token}`;
}

export function embedUrl(origin: string, type: ShareItemType, id: number, token?: string | null): string {
  const base = `${origin}/embed/${itemPath(type, id)}`;
  return token ? `${base}?token=${encodeURIComponent(token)}` : base;
}

export function iframeSnippet(src: string, title: string): string {
  const safeTitle = title.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');
  return `<iframe src="${src}" title="${safeTitle}" width="100%" height="600" style="border:0" loading="lazy" referrerpolicy="no-referrer"></iframe>`;
}
