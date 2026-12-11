// Glossary test data (imported by specs only).
import { signal } from '@angular/core';
import { DomainView, MappingView, TermForObject, TermSummary, TermVersion, TermView } from '@core/api/glossary-models';
import { Page, Role } from '@core/api/models';
import { hasAnyRole } from '@core/auth/roles';

export function domain(patch: Partial<DomainView> = {}): DomainView {
  return {
    id: 1,
    key: 'finance',
    name: 'Finance',
    description: null,
    owner: null,
    parent: null,
    termCount: 2,
    childCount: 0,
    createdBy: 'bi.admin',
    createdAt: '2026-12-01T10:00:00Z',
    updatedBy: null,
    updatedAt: null,
    ...patch,
  };
}

export const DOMAINS: DomainView[] = [
  domain({ id: 1, key: 'finance', name: 'Finance', termCount: 2, childCount: 1 }),
  domain({ id: 2, key: 'revenue', name: 'Revenue', termCount: 3, parent: { id: 1, key: 'finance', name: 'Finance' } }),
  domain({ id: 3, key: 'ops', name: 'Operations', termCount: 0 }),
];

export function summary(patch: Partial<TermSummary> = {}): TermSummary {
  return {
    id: 7,
    key: 'net_revenue',
    name: 'Net revenue',
    definition: 'Revenue after returns and discounts.',
    status: 'APPROVED',
    domain: { id: 2, key: 'revenue', name: 'Revenue' },
    owner: { id: 4, username: 'sam', displayName: 'Sam Steward' },
    certified: true,
    version: 3,
    synonyms: ['Net sales', 'Turnover', 'Income', 'Takings'],
    mappingCount: 2,
    hasPendingRevision: false,
    replacement: null,
    updatedBy: 'sam',
    updatedAt: '2026-12-10T10:00:00Z',
    ...patch,
  };
}

export function page<T>(items: T[], patch: Partial<Page<T>> = {}): Page<T> {
  return { items, page: 0, size: 20, total: items.length, ...patch };
}

export function mapping(patch: Partial<MappingView> = {}): MappingView {
  return {
    id: 5,
    targetType: 'TABLE',
    targetId: 85,
    tableId: 85,
    canonicalId: 'pg/sales/orders',
    datasetId: null,
    field: null,
    label: 'sales.orders',
    targetStatus: 'ACTIVE',
    connectionId: 1,
    createdBy: 'sam',
    createdAt: '2026-12-10T10:00:00Z',
    ...patch,
  };
}

export function term(patch: Partial<TermView> = {}): TermView {
  return {
    id: 7,
    key: 'net_revenue',
    name: 'Net revenue',
    definition: 'Revenue after returns and discounts.',
    status: 'APPROVED',
    domain: { id: 2, key: 'revenue', name: 'Revenue' },
    owner: { id: 4, username: 'sam', displayName: 'Sam Steward' },
    certified: true,
    certificationRequested: true,
    version: 3,
    synonyms: [
      { id: 1, synonym: 'Net sales' },
      { id: 2, synonym: 'Turnover' },
    ],
    mappings: [mapping(), mapping({ id: 6, targetType: 'COLUMN', targetId: 901, tableId: 85, label: 'sales.orders.net_amount' })],
    replacement: null,
    replaces: [],
    pendingRevision: null,
    reviewComment: null,
    submittedBy: 'sam',
    submittedAt: '2026-12-09T10:00:00Z',
    createdBy: 'sam',
    createdAt: '2026-12-08T10:00:00Z',
    updatedBy: 'sam',
    updatedAt: '2026-12-10T10:00:00Z',
    approvedBy: 'bi.admin',
    approvedAt: '2026-12-10T10:00:00Z',
    ...patch,
  };
}

export function version(patch: Partial<TermVersion> = {}): TermVersion {
  return { version: 3, changeType: 'APPROVED', status: 'APPROVED', comment: 'Looks good', author: 'bi.admin', createdAt: '2026-12-10T10:00:00Z', snapshot: {}, ...patch };
}

export function termForObject(patch: Partial<TermForObject> = {}): TermForObject {
  return {
    termId: 7,
    key: 'net_revenue',
    name: 'Net revenue',
    definition: 'Revenue after returns and discounts.',
    status: 'APPROVED',
    certified: true,
    replacement: null,
    mapping: mapping(),
    ...patch,
  };
}

/** AuthService stand-in with fixed roles. */
export function fakeAuth(roles: Role[]) {
  const state = signal<readonly Role[]>(roles);
  return {
    roles: state,
    user: signal({ id: 1, username: 'u', displayName: 'U', roles }),
    hasAnyRole: (wanted: readonly Role[]) => hasAnyRole(state(), wanted),
  };
}
