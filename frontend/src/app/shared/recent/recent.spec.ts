import { mergeRecent, recentLink } from './recent';

const item = (id: number, updatedAt: string, name = `Item ${id}`) => ({ id, name, workspaceName: 'Sales', updatedAt });

describe('mergeRecent', () => {
  it('merges dashboards and reports, newest first, with their kind and space', () => {
    const result = mergeRecent([item(1, '2026-01-01T00:00:00Z'), item(2, '2026-03-01T00:00:00Z')], [item(7, '2026-02-01T00:00:00Z')]);
    expect(result.map((r) => `${r.kind}:${r.id}`)).toEqual(['dashboard:2', 'report:7', 'dashboard:1']);
    expect(result[0]).toEqual({ kind: 'dashboard', id: 2, name: 'Item 2', space: 'Sales', updatedAt: '2026-03-01T00:00:00Z' });
  });

  it('keeps at most `count` entries (6 by default)', () => {
    const many = Array.from({ length: 5 }, (_, i) => item(i, `2026-01-0${i + 1}`));
    expect(mergeRecent(many, many).length).toBe(6);
    expect(mergeRecent(many, many, 3).length).toBe(3);
    expect(mergeRecent([], [])).toEqual([]);
  });
});

describe('recentLink', () => {
  it('links to the dashboard or report', () => {
    expect(recentLink({ kind: 'dashboard', id: 4 })).toEqual(['/dashboards', 4]);
    expect(recentLink({ kind: 'report', id: 9 })).toEqual(['/reports', 9]);
  });
});
