import { appendPage, favoriteLabel, itemIcon, itemKey, itemLink, itemStatus, parseTab, parseType } from './library-items';
import { libraryItem } from './testing/library-fixtures';

describe('library items', () => {
  it('parses the tab from the URL, defaulting to Recent', () => {
    expect(parseTab('favorites')).toBe('favorites');
    expect(parseTab('shared')).toBe('shared');
    expect(parseTab('all')).toBe('all');
    expect(parseTab('nope')).toBe('recent');
    expect(parseTab(undefined)).toBe('recent');
  });

  it('parses the type filter case-insensitively, unknown means all', () => {
    expect(parseType('report')).toBe('REPORT');
    expect(parseType('SPACE')).toBe('SPACE');
    expect(parseType('widget')).toBeNull();
    expect(parseType(undefined)).toBeNull();
    expect(parseType(3)).toBeNull();
  });

  it('links each type to its screen', () => {
    expect(itemLink({ type: 'DASHBOARD', id: 1 })).toEqual(['/dashboards', 1]);
    expect(itemLink({ type: 'REPORT', id: 2 })).toEqual(['/reports', 2]);
    expect(itemLink({ type: 'DATASET', id: 3 })).toEqual(['/datasets', 3]);
    expect(itemLink({ type: 'CONVERSATION', id: 4 })).toEqual(['/ask', 4]);
    expect(itemLink({ type: 'SPACE', id: 5 })).toEqual(['/workspaces', 5]);
  });

  it('uses the visual type icon for reports', () => {
    expect(itemIcon({ type: 'REPORT', visualType: 'KPI' })).toBe('chart-kpi');
    expect(itemIcon({ type: 'REPORT', visualType: null })).toBe('chart');
    expect(itemIcon({ type: 'DATASET', visualType: null })).toBe('layers');
    expect(itemIcon({ type: 'SPACE', visualType: null })).toBe('spaces');
  });

  it('labels draft and published content, nothing for conversations and spaces', () => {
    expect(itemStatus({ type: 'REPORT', status: 'PUBLISHED' })).toEqual({ label: 'Published', published: true });
    expect(itemStatus({ type: 'DATASET', status: 'DRAFT' })).toEqual({ label: 'Draft', published: false });
    expect(itemStatus({ type: 'DASHBOARD', status: null })).toBeNull();
    expect(itemStatus({ type: 'SPACE', status: 'PUBLISHED' })).toBeNull();
    expect(itemStatus({ type: 'CONVERSATION', status: null })).toBeNull();
  });

  it('names the star button after the item and the action', () => {
    expect(favoriteLabel('Revenue', false)).toBe('Add Revenue to favorites');
    expect(favoriteLabel('Revenue', true)).toBe('Remove Revenue from favorites');
  });

  it('appends a page without repeating items', () => {
    const a = libraryItem('REPORT', 1, 'A');
    const b = libraryItem('DASHBOARD', 1, 'B');
    const c = libraryItem('REPORT', 2, 'C');
    expect(appendPage([a, b], [libraryItem('REPORT', 1, 'A again'), c]).map((i) => i.name)).toEqual(['A', 'B', 'C']);
    expect(itemKey(a)).not.toBe(itemKey(b));
  });
});
