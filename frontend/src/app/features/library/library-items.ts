import { LibraryItem, LibraryTab, LibraryType } from '@core/api/models';
import { VISUAL_ICONS } from '@features/reports/visual-icons';
import { IconName } from '@shared/components/icon/icons';

export interface LibraryTabDef {
  id: LibraryTab;
  label: string;
}

/** Library tabs in display order; Recent is the default. */
export const LIBRARY_TABS: readonly LibraryTabDef[] = [
  { id: 'recent', label: 'Recent' },
  { id: 'favorites', label: 'Favorites' },
  { id: 'shared', label: 'Shared with me' },
  { id: 'all', label: 'All' },
];
export const DEFAULT_TAB: LibraryTab = 'recent';

export const LIBRARY_TYPES: readonly LibraryType[] = ['DASHBOARD', 'REPORT', 'DATASET', 'CONVERSATION', 'SPACE'];

export const TYPE_LABELS: Record<LibraryType, string> = {
  DASHBOARD: 'Dashboard',
  REPORT: 'Report',
  DATASET: 'Dataset',
  CONVERSATION: 'Conversation',
  SPACE: 'Space',
};

export const TYPE_PLURALS: Record<LibraryType, string> = {
  DASHBOARD: 'Dashboards',
  REPORT: 'Reports',
  DATASET: 'Datasets',
  CONVERSATION: 'Conversations',
  SPACE: 'Spaces',
};

export const TYPE_ICONS: Record<LibraryType, IconName> = {
  DASHBOARD: 'dashboard',
  REPORT: 'chart',
  DATASET: 'layers',
  CONVERSATION: 'messages',
  SPACE: 'spaces',
};

export interface EmptyCopy {
  icon: IconName;
  title: string;
  message: string;
}

/** What an empty tab says (no filters applied). */
export const EMPTY_COPY: Record<LibraryTab, EmptyCopy> = {
  recent: { icon: 'clock', title: 'Nothing opened yet', message: 'Items you open show up here, so you can get back to them quickly.' },
  favorites: { icon: 'star', title: 'No favorites yet', message: 'Star dashboards and reports to keep them here.' },
  shared: { icon: 'users', title: 'Nothing shared with you yet', message: 'Items people share with you, and dashboards, reports and datasets others create in your spaces, show up here.' },
  all: { icon: 'library', title: 'Your library is empty', message: 'Dashboards, reports and datasets you can open show up here. Use Create on the left to start one.' },
};

/** Tab from a URL value; anything unknown falls back to Recent. */
export function parseTab(value: unknown): LibraryTab {
  return LIBRARY_TABS.some((t) => t.id === value) ? (value as LibraryTab) : DEFAULT_TAB;
}

/** Type filter from a URL value (case-insensitive); anything unknown means all types. */
export function parseType(value: unknown): LibraryType | null {
  if (typeof value !== 'string') return null;
  const upper = value.toUpperCase();
  return LIBRARY_TYPES.includes(upper as LibraryType) ? (upper as LibraryType) : null;
}

/** Router link of an item. */
export function itemLink(item: Pick<LibraryItem, 'type' | 'id'>): (string | number)[] {
  switch (item.type) {
    case 'DASHBOARD':
      return ['/dashboards', item.id];
    case 'REPORT':
      return ['/reports', item.id];
    case 'DATASET':
      return ['/datasets', item.id];
    case 'CONVERSATION':
      return ['/ask', item.id];
    case 'SPACE':
      return ['/workspaces', item.id];
  }
}

/** Reports show their visual type; everything else its type icon. */
export function itemIcon(item: Pick<LibraryItem, 'type' | 'visualType'>): IconName {
  if (item.type === 'REPORT' && item.visualType && VISUAL_ICONS[item.visualType]) return VISUAL_ICONS[item.visualType];
  return TYPE_ICONS[item.type];
}

export interface ItemStatus {
  label: string;
  published: boolean;
}

/** Draft / Published for dashboards, reports and datasets; nothing for conversations and spaces. */
export function itemStatus(item: Pick<LibraryItem, 'type' | 'status'>): ItemStatus | null {
  if (item.type === 'CONVERSATION' || item.type === 'SPACE' || !item.status) return null;
  return item.status === 'PUBLISHED' ? { label: 'Published', published: true } : { label: 'Draft', published: false };
}

export function itemKey(item: Pick<LibraryItem, 'type' | 'id'>): string {
  return `${item.type}:${item.id}`;
}

/** Accessible name of an item's star button. */
export function favoriteLabel(name: string, favorite: boolean): string {
  return favorite ? `Remove ${name} from favorites` : `Add ${name} to favorites`;
}

/** Appends a page, skipping items already shown (pages can shift while the user reads). */
export function appendPage(current: readonly LibraryItem[], next: readonly LibraryItem[]): LibraryItem[] {
  const seen = new Set(current.map(itemKey));
  return [...current, ...next.filter((i) => !seen.has(itemKey(i)))];
}
