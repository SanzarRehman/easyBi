import { Role } from '../api/models';
import { FEATURES } from '../features';
import {
  RAIL_ITEMS,
  RailItem,
  activeChildLink,
  activeRailId,
  isLinkActive,
  pathOf,
  railFor,
  showsSectionPanel,
} from './nav-items';

const rail = (roles: Role[], canAsk = false) => railFor({ roles, canAsk });
const ids = (roles: Role[], canAsk = false) => rail(roles, canAsk).map((i) => i.id);

describe('railFor', () => {
  it('analysts see Data and the Glossary but no Admin', () => {
    expect(ids(['ANALYST'])).toContain('data');
    expect(ids(['ANALYST'])).toContain('glossary');
    expect(activeRailId('/glossary/terms/7', rail(['ANALYST']))).toBe('glossary');
    expect(ids(['ANALYST'])).not.toContain('admin');
  });

  it('viewers see neither Data nor Admin', () => {
    expect(ids(['VIEWER'])).toEqual(['home', 'library', 'spaces', 'feed', 'routines']);
  });

  it('a user without roles sees only the items open to everyone', () => {
    expect(railFor({ roles: [], canAsk: true }).map((i) => i.id)).toEqual(['home', 'ask', 'library', 'spaces', 'feed', 'routines']);
  });

  it('platform admins get Admin opening Users, with all three admin pages', () => {
    const admin = rail(['PLATFORM_ADMIN']).find((i) => i.id === 'admin')!;
    expect(admin.link).toBe('/admin/users');
    expect(admin.zone).toBe('bottom');
    expect(admin.children.map((c) => c.label)).toEqual(['Users', 'Data access', 'AI settings', 'Email settings', 'AI descriptions', 'Search & embeddings', 'Accuracy', 'Public embeds']);
  });

  it('data admins get Admin opening Data access (no Users page)', () => {
    const admin = rail(['DATA_ADMIN']).find((i) => i.id === 'admin')!;
    expect(admin.link).toBe('/admin/access');
    expect(admin.children.map((c) => c.label)).toEqual(['Data access', 'AI descriptions', 'Search & embeddings', 'Accuracy']);
    expect(admin.children.some((c) => c.link === '/admin/ai-settings')).toBeFalse();
    expect(admin.children.find((c) => c.label === 'Accuracy')!.link).toBe('/admin/ai-accuracy');
  });

  it('filters section children by role: analysts do not see Metadata scans', () => {
    const data = rail(['ANALYST']).find((i) => i.id === 'data')!;
    expect(data.children.map((c) => c.link)).toEqual(['/catalog', '/catalog/search', '/catalog/relationships', '/catalog/graph', '/metadata']);
    expect(data.children.find((c) => c.link === '/catalog/relationships')!.badge).toBe('pendingRelationships');
    const developer = rail(['BI_DEVELOPER']).find((i) => i.id === 'data')!;
    expect(developer.children.map((c) => c.link)).toContain('/catalog/custom-sql');
    expect(rail(['BI_DEVELOPER']).find((i) => i.id === 'admin')).toBeUndefined();
    const adminData = rail(['DATA_ADMIN']).find((i) => i.id === 'data')!;
    expect(adminData.children.map((c) => c.link)).toContain('/scans');
  });

  it('data admins get Get data and Connections first in the Data section; /data pages belong to it', () => {
    const data = rail(['DATA_ADMIN']).find((i) => i.id === 'data')!;
    expect(data.children.map((c) => c.link)).toEqual(['/setup', '/data/get', '/data/connections', '/catalog', '/catalog/search', '/catalog/relationships', '/catalog/graph', '/catalog/custom-sql', '/scans', '/metadata']);
    expect(activeRailId('/data/connections/3/upload', rail(['DATA_ADMIN']))).toBe('data');
    expect(activeRailId('/metadata/history/4', rail(['DATA_ADMIN']))).toBe('data');
    expect(activeChildLink('/data/connections/3', data.children)).toBe('/data/connections');
  });

  it('stewards get Set up data first in the Data section; /setup pages belong to it', () => {
    const data = rail(['DATA_STEWARD']).find((i) => i.id === 'data')!;
    expect(data.children[0]).toEqual(jasmine.objectContaining({ label: 'Set up data', link: '/setup' }));
    expect(activeRailId('/setup/4/9', rail(['DATA_STEWARD']))).toBe('data');
    expect(rail(['ANALYST']).find((i) => i.id === 'data')!.children.some((c) => c.link === '/setup')).toBeFalse();
  });

  it('shows Ask only when the user can ask', () => {
    expect(ids(['VIEWER'])).not.toContain('ask');
    expect(ids(['VIEWER'], true)).toEqual(['home', 'ask', 'library', 'spaces', 'feed', 'routines']);
  });

  it('marks flagged items from the feature flags', () => {
    const items = rail(['VIEWER']);
    expect(items.find((i) => i.id === 'feed')!.soon).toBe(FEATURES.feed === 'soon');
    expect(items.find((i) => i.id === 'routines')!.soon).toBe(FEATURES.routines === 'soon');
    expect(items.find((i) => i.id === 'library')!.soon).toBeFalse();
    expect(items.find((i) => i.id === 'home')!.children).toEqual([]);
  });

  it('hides an item whose feature is off', () => {
    const offItem: RailItem = { id: 'feed', label: 'X', icon: 'home', link: '/x', roles: [], hint: '', match: [], zone: 'top', feature: 'conversations' };
    const features = { feed: 'on', routines: 'soon', conversations: 'off' } as const;
    expect(railFor({ roles: ['VIEWER'], canAsk: true }, [offItem], features)).toEqual([]);
    const soonItem: RailItem = { ...offItem, feature: 'routines' };
    expect(railFor({ roles: ['VIEWER'], canAsk: true }, [soonItem], features)[0].soon).toBeTrue();
  });

  it('drops a section whose destinations are all out of reach', () => {
    const section: RailItem = {
      id: 'data',
      label: 'X',
      icon: 'home',
      link: '/x',
      roles: [],
      hint: '',
      match: [],
      zone: 'top',
      children: [{ label: 'Only admins', icon: 'home', link: '/x/a', roles: ['PLATFORM_ADMIN'] }],
    };
    expect(railFor({ roles: ['VIEWER'], canAsk: false }, [section])).toEqual([]);
  });
});

describe('pathOf', () => {
  it('drops query, fragment and trailing slashes', () => {
    expect(pathOf('/reports?x=1')).toBe('/reports');
    expect(pathOf('/reports/#top')).toBe('/reports');
    expect(pathOf('/catalog//')).toBe('/catalog');
    expect(pathOf('/')).toBe('/');
    expect(pathOf('?q=1')).toBe('/');
  });
});

describe('activeRailId', () => {
  const items = RAIL_ITEMS;

  it('maps URLs to their rail section', () => {
    expect(activeRailId('/', items)).toBe('home');
    expect(activeRailId('/?tab=x', items)).toBe('home');
    expect(activeRailId('/dashboards/7', items)).toBe('library');
    expect(activeRailId('/reports/14/edit', items)).toBe('library');
    expect(activeRailId('/catalog/search?q=a', items)).toBe('data');
    expect(activeRailId('/scans', items)).toBe('data');
    expect(activeRailId('/admin/users', items)).toBe('admin');
    expect(activeRailId('/workspaces/3', items)).toBe('spaces');
    expect(activeRailId('/ask', items)).toBe('ask');
  });

  it('returns null for unknown pages, and for "/" when Home is not in the list', () => {
    expect(activeRailId('/nowhere', items)).toBeNull();
    expect(activeRailId('/libraryx', items)).toBeNull();
    expect(activeRailId('/', items.filter((i) => i.id !== 'home'))).toBeNull();
  });
});

describe('isLinkActive', () => {
  it('matches exactly or as a path prefix', () => {
    expect(isLinkActive('/library', { link: '/library', exact: true })).toBeTrue();
    expect(isLinkActive('/library/x', { link: '/library', exact: true })).toBeFalse();
    expect(isLinkActive('/reports/3?x', { link: '/reports' })).toBeTrue();
    expect(isLinkActive('/reportsx', { link: '/reports' })).toBeFalse();
  });
});

describe('activeChildLink', () => {
  const links = [{ link: '/catalog' }, { link: '/catalog/search' }, { link: '/scans' }];

  it('picks the most specific match', () => {
    expect(activeChildLink('/catalog/search?q=x', links)).toBe('/catalog/search');
    expect(activeChildLink('/catalog/tables/3', links)).toBe('/catalog');
    expect(activeChildLink('/other', links)).toBeNull();
  });
});

describe('showsSectionPanel', () => {
  it('is hidden on editors, viewers and builders', () => {
    expect(showsSectionPanel('/reports/14/edit')).toBeFalse();
    expect(showsSectionPanel('/dashboards/7')).toBeFalse();
    expect(showsSectionPanel('/datasets/new')).toBeFalse();
  });

  it('is shown on list and browse pages', () => {
    expect(showsSectionPanel('/reports')).toBeTrue();
    expect(showsSectionPanel('/catalog')).toBeTrue();
    expect(showsSectionPanel('/catalog/tables/3')).toBeTrue();
    expect(showsSectionPanel('/')).toBeTrue();
  });
});
