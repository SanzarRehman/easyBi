import { MemberRole, SpaceAppearance, SpaceColor, SpaceIcon, WorkspaceView } from '@core/api/models';
import { SPACE_COLORS } from '@shared/spaces/space-style';

export const ROLE_LABELS: Record<MemberRole, string> = { ADMIN: 'Admin', CONTRIBUTOR: 'Contributor', VIEWER: 'Viewer' };

export const SPACE_ICON_LABELS: Record<SpaceIcon, string> = {
  FOLDER: 'Folder',
  CHART: 'Chart',
  DASHBOARD: 'Dashboard',
  DATABASE: 'Database',
  USERS: 'People',
  BRIEFCASE: 'Briefcase',
  ROCKET: 'Rocket',
  STAR: 'Star',
  GLOBE: 'Globe',
  SHIELD: 'Shield',
  CART: 'Cart',
  FACTORY: 'Factory',
};

/** Used when GET /api/workspaces/appearance is not available. */
export const DEFAULT_APPEARANCE: SpaceAppearance = {
  colors: Object.keys(SPACE_COLORS) as SpaceColor[],
  icons: Object.keys(SPACE_ICON_LABELS) as SpaceIcon[],
};

/** "1 dashboard" / "3 reports". */
export function countOf(n: number, singular: string): string {
  return `${n} ${n === 1 ? singular : `${singular}s`}`;
}

/** "1 dashboard, 3 reports" (only what the space has), or "No content yet". */
export function contentSummary(space: Pick<WorkspaceView, 'dashboardCount' | 'reportCount' | 'datasetCount'>): string {
  const parts = (
    [
      [space.dashboardCount ?? 0, 'dashboard'],
      [space.reportCount ?? 0, 'report'],
      [space.datasetCount ?? 0, 'dataset'],
    ] as const
  )
    .filter(([n]) => n > 0)
    .map(([n, word]) => countOf(n, word));
  return parts.length ? parts.join(', ') : 'No content yet';
}

/** Favorites first, then by name. */
export function sortSpaces<T extends Pick<WorkspaceView, 'name' | 'favorite'>>(spaces: readonly T[]): T[] {
  return [...spaces].sort((a, b) => Number(!!b.favorite) - Number(!!a.favorite) || a.name.localeCompare(b.name));
}

/** Icon colour on the white tile of a cover: the first colour of the space's gradient. */
export function spaceInk(space: Pick<WorkspaceView, 'color'>): string {
  return space.color ? SPACE_COLORS[space.color][0] : 'var(--eb-brand-violet)';
}
