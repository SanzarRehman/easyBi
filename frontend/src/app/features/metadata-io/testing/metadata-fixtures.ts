import { signal } from '@angular/core';
import { ImportCounts, ImportJob, ImportJobSummary, PlanAction, PlanRow } from '@core/api/metadata-io-models';
import { Page, Role } from '@core/api/models';
import { hasAnyRole } from '@core/auth/roles';

/** An AuthService stand-in with the given roles. */
export function fakeAuth(roles: Role[]) {
  const state = signal<readonly Role[]>(roles);
  return {
    roles: state,
    user: signal({ id: 1, username: 'u', displayName: 'U', roles }),
    hasAnyRole: (wanted: readonly Role[]) => hasAnyRole(state(), wanted),
  };
}

export function planRow(overrides: Partial<PlanRow> = {}): PlanRow {
  return { sheet: 'Terms', row: 1, objectType: 'TERM', ref: 'net_revenue', action: 'CREATE', reason: null, changes: [], ...overrides };
}

export function countsOf(rows: readonly PlanRow[]): ImportCounts {
  const n = (a: PlanAction) => rows.filter((r) => r.action === a).length;
  return { total: rows.length, create: n('CREATE'), update: n('UPDATE'), unchanged: n('UNCHANGED'), conflict: n('CONFLICT'), error: n('ERROR') };
}

export function job(overrides: Partial<ImportJob> = {}): ImportJob {
  const plan = overrides.plan ?? [planRow(), planRow({ row: 2, ref: 'gross_margin', action: 'UPDATE', changes: ['definition'] })];
  return {
    id: 12,
    artifact: 'GLOSSARY',
    format: 'CSV',
    mode: 'DRY_RUN',
    status: 'SUCCEEDED',
    applied: false,
    fileName: 'glossary.csv',
    fileSize: 2048,
    fileSha256: 'abc123',
    options: { asApproved: false, skipErrors: false },
    counts: countsOf(plan),
    error: null,
    username: 'bi.admin',
    startedAt: '2026-12-11T10:00:00Z',
    finishedAt: '2026-12-11T10:00:02Z',
    ...overrides,
    plan,
  };
}

export function summary(overrides: Partial<ImportJobSummary> = {}): ImportJobSummary {
  const { plan: _plan, options: _options, fileSha256: _sha, ...rest } = job();
  return { ...rest, ...overrides };
}

export function page<T>(items: T[], total = items.length, pageNo = 0, size = 20): Page<T> {
  return { items, page: pageNo, size, total };
}

export function csvFile(name = 'glossary.csv', content = 'record,key,name\nTERM,a,A\n'): File {
  return new File([content], name, { type: 'text/csv' });
}
