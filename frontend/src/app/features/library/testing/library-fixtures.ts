// List-item builders for Library, Spaces, Home and shell specs (imported by specs only).
import { DashboardListItem, DatasetListItem, LibraryItem, Page, ReportListItem, WorkspaceView } from '@core/api/models';

const common = (id: number, name: string, updatedAt: string, workspaceName = 'Sales', description: string | null = null) => ({
  id,
  name,
  description,
  workspaceId: 1,
  workspaceName,
  createdBy: 'ada',
  createdAt: '2026-01-01T00:00:00Z',
  updatedBy: 'bob',
  updatedAt,
});

export const dashboardItem = (id: number, name: string, updatedAt: string, space?: string, description?: string | null): DashboardListItem => ({
  ...common(id, name, updatedAt, space, description),
  tileCount: 2,
  latestVersionNo: 1,
  publishedVersionNo: null,
  unpublishedChanges: false,
  publishedAt: null,
});

export const reportItem = (id: number, name: string, updatedAt: string, space?: string): ReportListItem =>
  ({
    ...common(id, name, updatedAt, space),
    datasetId: 1,
    visualType: 'BAR',
    latestVersionNo: 1,
    publishedVersionNo: null,
    unpublishedChanges: false,
    publishedAt: null,
  }) as unknown as ReportListItem;

export const datasetItem = (id: number, name: string, updatedAt: string, space?: string): DatasetListItem =>
  ({ ...common(id, name, updatedAt, space), status: 'DRAFT', baseTableId: 1, baseTable: 't', tableCount: 1, fieldCount: 3 }) as DatasetListItem;

export const workspace = (id: number, name: string, myRole: WorkspaceView['myRole'] = 'CONTRIBUTOR', memberCount = 3): WorkspaceView => ({
  id,
  name,
  description: null,
  createdBy: 'ada',
  createdAt: '2026-01-01T00:00:00Z',
  myRole,
  memberCount,
});

/** GET /api/library item (wave 4). */
export const libraryItem = (type: LibraryItem['type'], id: number, name: string, extra: Partial<LibraryItem> = {}): LibraryItem => ({
  type,
  id,
  name,
  description: null,
  workspaceId: 1,
  workspaceName: 'Sales',
  status: type === 'CONVERSATION' || type === 'SPACE' ? null : 'PUBLISHED',
  published: type === 'CONVERSATION' || type === 'SPACE' ? null : true,
  visualType: null,
  updatedAt: '2026-01-02T00:00:00Z',
  updatedBy: 'bob',
  favorite: false,
  lastViewedAt: null,
  ...extra,
});

/** A Page envelope around items. */
export const page = <T>(items: T[], total = items.length, pageNo = 0, size = 24): Page<T> => ({ items, page: pageNo, size, total });
