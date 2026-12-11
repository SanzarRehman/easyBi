import { LibraryQuery, LibraryType, WorkspaceView } from '@core/api/models';
import { IconName } from '@shared/components/icon/icons';
import { TabItem } from '@shared/components/tabs/tabs.component';

export type SpaceTab = 'overview' | 'dashboards' | 'reports' | 'datasets' | 'members';

export const SPACE_TABS: readonly SpaceTab[] = ['overview', 'dashboards', 'reports', 'datasets', 'members'];
export const DEFAULT_SPACE_TAB: SpaceTab = 'overview';
export const SPACE_PAGE_SIZE = 24;
/** Items in "Recently updated" on the Overview tab. */
export const OVERVIEW_SIZE = 6;

export type ContentTab = 'dashboards' | 'reports' | 'datasets';

export const CONTENT_TYPES: Record<ContentTab, LibraryType> = {
  dashboards: 'DASHBOARD',
  reports: 'REPORT',
  datasets: 'DATASET',
};

const LABELS: Record<SpaceTab, string> = {
  overview: 'Overview',
  dashboards: 'Dashboards',
  reports: 'Reports',
  datasets: 'Datasets',
  members: 'Members',
};

export interface ContentCopy {
  icon: IconName;
  title: string;
  message: string;
}

export const CONTENT_EMPTY: Record<ContentTab, ContentCopy> = {
  dashboards: { icon: 'dashboard', title: 'No dashboards here yet', message: 'Dashboards created in this space show up here. Use Create on the left to start one.' },
  reports: { icon: 'chart', title: 'No reports here yet', message: 'Reports created in this space show up here. Use Create on the left to start one.' },
  datasets: { icon: 'layers', title: 'No datasets here yet', message: 'Datasets built in this space show up here.' },
};

/** Tab from the URL (`?tab=reports`); anything unknown is the Overview. */
export function parseSpaceTab(value: unknown): SpaceTab {
  return SPACE_TABS.includes(value as SpaceTab) ? (value as SpaceTab) : DEFAULT_SPACE_TAB;
}

export function isContentTab(tab: SpaceTab): tab is ContentTab {
  return tab in CONTENT_TYPES;
}

/** Tabs with counts (content counts come with the space; members from the member list). */
export function spaceTabs(space: WorkspaceView, memberCount: number): TabItem[] {
  const counts: Partial<Record<SpaceTab, number | undefined>> = {
    dashboards: space.dashboardCount,
    reports: space.reportCount,
    datasets: space.datasetCount,
    members: memberCount,
  };
  return SPACE_TABS.map((id) => ({ id, label: LABELS[id], count: counts[id] ?? null }));
}

/** Library query behind a tab. Overview and Members share one, so moving between them does not reload. */
export function spaceQuery(tab: SpaceTab, workspaceId: number): LibraryQuery {
  return isContentTab(tab)
    ? { tab: 'all', type: CONTENT_TYPES[tab], workspaceId, size: SPACE_PAGE_SIZE }
    : { tab: 'all', type: null, workspaceId, size: OVERVIEW_SIZE };
}

export function sameQuery(a: LibraryQuery, b: LibraryQuery): boolean {
  return a.tab === b.tab && a.type === b.type && a.workspaceId === b.workspaceId && a.size === b.size && (a.q ?? null) === (b.q ?? null);
}
