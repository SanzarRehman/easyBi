import { objectTypeIcon, objectTypeLabel } from './object-type';

describe('object type labels', () => {
  it('names and draws custom SQL tables, views and tables', () => {
    expect(objectTypeLabel('VIRTUAL')).toBe('Custom SQL');
    expect(objectTypeIcon('VIRTUAL')).toBe('code');
    expect(objectTypeLabel('FOREIGN_TABLE')).toBe('Foreign table');
    expect(objectTypeLabel('MATERIALIZED_VIEW')).toBe('Materialized view');
    expect(objectTypeIcon('VIEW')).toBe('view');
    expect(objectTypeIcon('TABLE')).toBe('table');
  });
});
