import { SpaceColor, SpaceIcon, WorkspaceView } from '@core/api/models';
import { IconName } from '@shared/components/icon/icons';

/** Cover colours of a space: [from, to] of the cover gradient (white text/icons on top stay readable). */
export const SPACE_COLORS: Record<SpaceColor, readonly [string, string]> = {
  SLATE: ['#475569', '#64748b'],
  BLUE: ['#2563eb', '#0ea5e9'],
  TEAL: ['#0f766e', '#14b8a6'],
  GREEN: ['#15803d', '#4ade80'],
  AMBER: ['#b45309', '#f59e0b'],
  ORANGE: ['#c2410c', '#fb923c'],
  RED: ['#b91c1c', '#f87171'],
  PURPLE: ['#6d28d9', '#c026d3'],
};

export const SPACE_COLOR_LABELS: Record<SpaceColor, string> = {
  SLATE: 'Slate',
  BLUE: 'Blue',
  TEAL: 'Teal',
  GREEN: 'Green',
  AMBER: 'Amber',
  ORANGE: 'Orange',
  RED: 'Red',
  PURPLE: 'Purple',
};

export const SPACE_ICONS: Record<SpaceIcon, IconName> = {
  FOLDER: 'folder',
  CHART: 'chart',
  DASHBOARD: 'dashboard',
  DATABASE: 'database',
  USERS: 'users',
  BRIEFCASE: 'briefcase',
  ROCKET: 'rocket',
  STAR: 'star',
  GLOBE: 'globe',
  SHIELD: 'shield',
  CART: 'cart',
  FACTORY: 'factory',
};

/** CSS background of a space cover; spaces without a colour use the brand gradient. */
export function spaceCover(space: Pick<WorkspaceView, 'color'>): string {
  const pair = space.color ? SPACE_COLORS[space.color] : null;
  return pair ? `linear-gradient(135deg, ${pair[0]} 0%, ${pair[1]} 100%)` : 'var(--eb-brand-gradient)';
}

export function spaceIcon(space: Pick<WorkspaceView, 'icon'>): IconName {
  return space.icon ? SPACE_ICONS[space.icon] : 'spaces';
}
