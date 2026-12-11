export interface RecentEntry {
  kind: 'dashboard' | 'report';
  id: number;
  name: string;
  space: string;
  updatedAt: string;
}

interface Named {
  id: number;
  name: string;
  workspaceName: string;
  updatedAt: string;
}

/** The most recently updated dashboards and reports together, newest first. */
export function mergeRecent(dashboards: readonly Named[], reports: readonly Named[], count = 6): RecentEntry[] {
  const entry = (kind: RecentEntry['kind'], x: Named): RecentEntry => ({ kind, id: x.id, name: x.name, space: x.workspaceName, updatedAt: x.updatedAt });
  return [...dashboards.map((d) => entry('dashboard', d)), ...reports.map((r) => entry('report', r))]
    .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
    .slice(0, count);
}

export function recentLink(entry: Pick<RecentEntry, 'kind' | 'id'>): (string | number)[] {
  return [entry.kind === 'dashboard' ? '/dashboards' : '/reports', entry.id];
}
