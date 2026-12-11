import { workspace } from '@features/library/testing/library-fixtures';
import { SPACE_COLORS } from '@shared/spaces/space-style';
import { DEFAULT_APPEARANCE, SPACE_ICON_LABELS, contentSummary, countOf, sortSpaces, spaceInk } from './space-format';
import { parseSpaceTab, sameQuery, spaceQuery, spaceTabs } from './space-tabs';

describe('space-format', () => {
  it('counts with singular and plural', () => {
    expect(countOf(0, 'member')).toBe('0 members');
    expect(countOf(1, 'member')).toBe('1 member');
    expect(countOf(4, 'report')).toBe('4 reports');
  });

  it('summarises only the content a space has', () => {
    expect(contentSummary({ dashboardCount: 1, reportCount: 3, datasetCount: 0 })).toBe('1 dashboard, 3 reports');
    expect(contentSummary({ datasetCount: 2 })).toBe('2 datasets');
    expect(contentSummary({})).toBe('No content yet');
  });

  it('sorts favorites first, then by name, without changing the input', () => {
    const input = [workspace(1, 'Zeta'), { ...workspace(2, 'Beta'), favorite: true }, workspace(3, 'Alpha'), { ...workspace(4, 'Omega'), favorite: true }];
    expect(sortSpaces(input).map((s) => s.name)).toEqual(['Beta', 'Omega', 'Alpha', 'Zeta']);
    expect(input.map((s) => s.name)).toEqual(['Zeta', 'Beta', 'Alpha', 'Omega']);
  });

  it('inks the cover tile with the first colour of the gradient, brand violet by default', () => {
    expect(spaceInk({ color: 'TEAL' })).toBe(SPACE_COLORS.TEAL[0]);
    expect(spaceInk({ color: null })).toBe('var(--eb-brand-violet)');
  });

  it('offers every colour and icon when the server list is unavailable', () => {
    expect(DEFAULT_APPEARANCE.colors.length).toBe(8);
    expect(DEFAULT_APPEARANCE.icons).toEqual(Object.keys(SPACE_ICON_LABELS) as typeof DEFAULT_APPEARANCE.icons);
  });
});

describe('space-tabs', () => {
  it('reads the tab from the URL, Overview otherwise', () => {
    expect(parseSpaceTab('reports')).toBe('reports');
    expect(parseSpaceTab('members')).toBe('members');
    expect(parseSpaceTab('nope')).toBe('overview');
    expect(parseSpaceTab(undefined)).toBe('overview');
  });

  it('labels tabs with counts; Overview has none', () => {
    const tabs = spaceTabs({ ...workspace(1, 'Sales'), dashboardCount: 2, reportCount: 5 }, 3);
    expect(tabs.map((t) => [t.id, t.label, t.count])).toEqual([
      ['overview', 'Overview', null],
      ['dashboards', 'Dashboards', 2],
      ['reports', 'Reports', 5],
      ['datasets', 'Datasets', null],
      ['members', 'Members', 3],
    ]);
  });

  it('queries one type per content tab and a short list for Overview and Members', () => {
    expect(spaceQuery('reports', 7)).toEqual({ tab: 'all', type: 'REPORT', workspaceId: 7, size: 24 });
    expect(spaceQuery('overview', 7)).toEqual({ tab: 'all', type: null, workspaceId: 7, size: 6 });
    expect(sameQuery(spaceQuery('overview', 7), spaceQuery('members', 7))).toBeTrue();
    expect(sameQuery(spaceQuery('overview', 7), spaceQuery('dashboards', 7))).toBeFalse();
    expect(sameQuery(spaceQuery('overview', 7), spaceQuery('overview', 8))).toBeFalse();
  });
});
