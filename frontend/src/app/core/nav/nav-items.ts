import { Role } from '../api/models';
import {
  ACCESS_ADMINS,
  AI_ADMINS,
  AI_SETTINGS_ADMINS,
  MAIL_SETTINGS_ADMINS,
  AI_DESCRIPTION_ADMINS,
  CATALOG_READERS,
  EMBED_ADMINS,
  CONNECTION_ADMINS,
  GLOSSARY_READERS,
  GLOSSARY_STEWARDS,
  SCAN_OPERATORS,
  SETUP_ROLES,
  USER_ADMINS,
  VIRTUAL_TABLE_READERS,
  WORKSPACE_CREATORS,
  hasAnyRole,
} from '../auth/roles';
import { FEATURES, FeatureName, FeatureState } from '../features';
import { IconName } from '../../shared/components/icon/icons';

export interface NavLink {
  label: string;
  icon: IconName;
  link: string;
  /** Any of these roles sees the link; empty = everyone signed in. */
  roles: readonly Role[];
  /** Match the link exactly instead of as a prefix. */
  exact?: boolean;
  /** A count shown next to the link in the section panel. */
  badge?: 'pendingRelationships';
}

export type RailId = 'home' | 'ask' | 'library' | 'spaces' | 'feed' | 'routines' | 'data' | 'glossary' | 'knowledge' | 'admin';

export interface RailItem extends NavLink {
  id: RailId;
  /** Tooltip: what the destination holds. */
  hint: string;
  /** Path prefixes that make the item current (besides its own link). */
  match: readonly string[];
  /** Destinations shown in the section panel next to the rail. */
  children?: readonly NavLink[];
  /** Shown only when the AI Ask feature is on. */
  needsAsk?: boolean;
  /** Phase-B screen behind a feature flag. */
  feature?: FeatureName;
  zone: 'top' | 'bottom';
  /** One of the primary tabs of the mobile tab bar. */
  primary?: boolean;
}

/** A rail item as shown to one user: children filtered by role, `soon` set from the feature flag. */
export interface VisibleRailItem extends RailItem {
  children: NavLink[];
  soon: boolean;
}

export const ADMIN_LINKS: readonly NavLink[] = [
  { label: 'Users', icon: 'users', link: '/admin/users', roles: USER_ADMINS },
  { label: 'Data access', icon: 'shield', link: '/admin/access', roles: ACCESS_ADMINS },
  { label: 'AI settings', icon: 'settings', link: '/admin/ai-settings', roles: AI_SETTINGS_ADMINS },
  { label: 'Email settings', icon: 'mail', link: '/admin/mail-settings', roles: MAIL_SETTINGS_ADMINS },
  { label: 'AI descriptions', icon: 'sparkles', link: '/admin/ai-descriptions', roles: AI_DESCRIPTION_ADMINS },
  { label: 'Search & embeddings', icon: 'search', link: '/admin/ai-search', roles: AI_ADMINS },
  { label: 'Accuracy', icon: 'check-check', link: '/admin/ai-accuracy', roles: AI_ADMINS },
  { label: 'Public embeds', icon: 'globe', link: '/admin/embed-tokens', roles: EMBED_ADMINS },
];

/** The navigation rail (Power BI-style: large icon + short label), top to bottom. */
export const RAIL_ITEMS: readonly RailItem[] = [
  { id: 'home', label: 'Home', icon: 'home', link: '/', exact: true, roles: [], hint: 'Ask, recent items and your spaces', match: [], zone: 'top', primary: true },
  { id: 'ask', label: 'Ask', icon: 'sparkles', link: '/ask', roles: [], hint: 'Ask a question about your data', match: ['/ask'], needsAsk: true, zone: 'top', primary: true },
  {
    id: 'library',
    label: 'Library',
    icon: 'library',
    link: '/library',
    roles: [],
    hint: 'Dashboards, reports and datasets',
    match: ['/library', '/dashboards', '/reports', '/datasets'],
    zone: 'top',
    primary: true,
    children: [
      { label: 'Everything', icon: 'library', link: '/library', roles: [], exact: true },
      { label: 'Dashboards', icon: 'dashboard', link: '/dashboards', roles: [] },
      { label: 'Reports', icon: 'chart', link: '/reports', roles: [] },
      { label: 'Datasets', icon: 'layers', link: '/datasets', roles: [] },
    ],
  },
  { id: 'spaces', label: 'Spaces', icon: 'spaces', link: '/workspaces', roles: [], hint: 'Team spaces and their members', match: ['/workspaces', '/spaces'], zone: 'top', primary: true },
  { id: 'feed', label: 'Feed', icon: 'activity', link: '/feed', roles: [], hint: 'What changed in your data', match: ['/feed'], feature: 'feed', zone: 'top' },
  { id: 'routines', label: 'Routines', icon: 'repeat', link: '/routines', roles: [], hint: 'Scheduled checks and summaries', match: ['/routines'], feature: 'routines', zone: 'top' },
  {
    id: 'data',
    label: 'Data',
    icon: 'database',
    link: '/catalog',
    roles: CATALOG_READERS,
    hint: 'Set up data, get data, connections, catalog and scans',
    match: ['/catalog', '/scans', '/data', '/metadata', '/setup'],
    zone: 'top',
    children: [
      { label: 'Set up data', icon: 'rocket', link: '/setup', roles: SETUP_ROLES },
      { label: 'Get data', icon: 'plug', link: '/data/get', roles: CONNECTION_ADMINS },
      { label: 'Connections', icon: 'server', link: '/data/connections', roles: CONNECTION_ADMINS },
      { label: 'Data catalog', icon: 'database', link: '/catalog', roles: CATALOG_READERS },
      { label: 'Search', icon: 'search', link: '/catalog/search', roles: CATALOG_READERS },
      { label: 'Relationships', icon: 'link', link: '/catalog/relationships', roles: CATALOG_READERS, badge: 'pendingRelationships' },
      { label: 'Graph', icon: 'graph', link: '/catalog/graph', roles: CATALOG_READERS },
      { label: 'Custom SQL', icon: 'code', link: '/catalog/custom-sql', roles: VIRTUAL_TABLE_READERS },
      { label: 'Metadata scans', icon: 'scan', link: '/scans', roles: SCAN_OPERATORS },
      { label: 'Import & export', icon: 'upload', link: '/metadata', roles: CATALOG_READERS },
    ],
  },
  { id: 'glossary', label: 'Glossary', icon: 'book', link: '/glossary', roles: GLOSSARY_READERS, hint: 'Business terms, their meaning and where they live in the data', match: ['/glossary'], zone: 'top' },
  { id: 'knowledge', label: 'Knowledge', icon: 'sliders', link: '/knowledge', roles: GLOSSARY_STEWARDS, hint: 'Prepare data for questions: readiness, review inbox, column meanings and joins', match: ['/knowledge'], zone: 'top' },
  {
    id: 'admin',
    label: 'Admin',
    icon: 'settings',
    link: '/admin',
    roles: [...new Set([...USER_ADMINS, ...ACCESS_ADMINS, ...AI_DESCRIPTION_ADMINS, ...AI_ADMINS])],
    hint: 'Users, data access and AI settings',
    match: ['/admin'],
    zone: 'bottom',
    children: ADMIN_LINKS,
  },
];

export interface NavContext {
  roles: readonly Role[];
  canAsk: boolean;
}

/** The rail for one user: role and AI filtering, flagged items hidden ('off') or marked as coming soon. */
export function railFor(
  ctx: NavContext,
  items: readonly RailItem[] = RAIL_ITEMS,
  features: Readonly<Record<FeatureName, FeatureState>> = FEATURES,
): VisibleRailItem[] {
  return items
    .filter((item) => hasAnyRole(ctx.roles, item.roles))
    .filter((item) => !item.needsAsk || ctx.canAsk)
    .filter((item) => !item.feature || features[item.feature] !== 'off')
    // A section whose destinations are all out of reach disappears.
    .filter((item) => !item.children?.length || item.children.some((c) => hasAnyRole(ctx.roles, c.roles)))
    .map((item) => {
      const children = (item.children ?? []).filter((c) => hasAnyRole(ctx.roles, c.roles));
      // A section without its own page (Admin) opens its first visible destination.
      const link = item.link === '/admin' && children.length ? children[0].link : item.link;
      return { ...item, link, children, soon: !!item.feature && features[item.feature] === 'soon' };
    });
}

/** Path without query string or fragment. */
export function pathOf(url: string): string {
  const path = url.split(/[?#]/)[0] || '/';
  return path.length > 1 ? path.replace(/\/+$/, '') : path;
}

function matches(path: string, prefix: string): boolean {
  return path === prefix || path.startsWith(prefix + '/');
}

/** The rail item the URL belongs to (Home only for "/"). */
export function activeRailId(url: string, items: readonly Pick<RailItem, 'id' | 'link' | 'match' | 'exact'>[]): RailId | null {
  const path = pathOf(url);
  if (path === '/') return items.some((i) => i.id === 'home') ? 'home' : null;
  let best: { id: RailId; length: number } | null = null;
  for (const item of items) {
    for (const prefix of [item.link, ...item.match]) {
      if (prefix !== '/' && matches(path, prefix) && (!best || prefix.length > best.length)) {
        best = { id: item.id, length: prefix.length };
      }
    }
  }
  return best?.id ?? null;
}

/** Whether a link matches the URL (exactly, or as a path prefix). */
export function isLinkActive(url: string, link: Pick<NavLink, 'link' | 'exact'>): boolean {
  const path = pathOf(url);
  return link.exact ? path === link.link : matches(path, link.link);
}

/** The section panel link of the current page: the most specific match. */
export function activeChildLink(url: string, links: readonly Pick<NavLink, 'link' | 'exact'>[]): string | null {
  return links.filter((l) => isLinkActive(url, l)).sort((a, b) => b.link.length - a.link.length)[0]?.link ?? null;
}

/**
 * The section panel sits next to the rail on list and browse pages; editors, viewers and canvases
 * (a report, a dashboard, a dataset builder) get the full width.
 */
export function showsSectionPanel(url: string): boolean {
  const path = pathOf(url);
  return !/^\/(reports|dashboards|datasets)\/(\d+|new)(\/|$)/.test(path);
}

/** Who may create what from the rail's Create menu. */
export const CREATE_ROLES = { space: WORKSPACE_CREATORS, dataset: CATALOG_READERS, data: CONNECTION_ADMINS } as const;
