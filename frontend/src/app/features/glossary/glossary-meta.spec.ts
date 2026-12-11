import {
  actionLabel,
  allowedActions,
  canChangeParts,
  descendantIds,
  domainPath,
  domainOptions,
  domainTree,
  flattenTree,
  mappingLink,
  revisionRows,
  wordDiff,
} from './glossary-meta';
import { DOMAINS, domain, mapping, term } from './testing/glossary-fixtures';

describe('glossary-meta', () => {
  it('allows the actions of each status and revision state', () => {
    expect(allowedActions('DRAFT')).toEqual(['edit', 'submit', 'delete']);
    expect(allowedActions('IN_REVIEW')).toEqual(['approve', 'reject']);
    expect(allowedActions('APPROVED')).toEqual(['edit', 'deprecate']);
    expect(allowedActions('APPROVED', 'DRAFT')).toEqual(['edit', 'submit', 'discard', 'deprecate']);
    expect(allowedActions('APPROVED', 'IN_REVIEW')).toEqual(['approve', 'reject', 'edit', 'discard', 'deprecate']);
    expect(allowedActions('DEPRECATED')).toEqual(['restore']);
    expect(canChangeParts('APPROVED')).toBeTrue();
    expect(canChangeParts('DEPRECATED')).toBeFalse();
  });

  it('labels actions on a term and on its revision', () => {
    const labels = (['edit', 'submit', 'approve', 'reject', 'deprecate', 'restore', 'delete', 'discard'] as const).map((a) => actionLabel(a, null));
    expect(labels).toEqual(['Edit', 'Submit for review', 'Approve', 'Reject', 'Deprecate…', 'Restore', 'Delete draft', 'Discard revision']);
    expect(['edit', 'submit', 'approve', 'reject'].map((a) => actionLabel(a as never, 'DRAFT'))).toEqual(['Edit revision', 'Submit revision', 'Approve revision', 'Reject revision']);
  });

  it('links mappings to the catalog and datasets, never to missing objects', () => {
    expect(mappingLink(mapping())).toEqual({ path: ['/catalog/tables', 85], query: null });
    expect(mappingLink(mapping({ targetType: 'COLUMN', tableId: 85, label: 's.t.amount' }))).toEqual({ path: ['/catalog/tables', 85], query: { column: 'amount' } });
    expect(mappingLink(mapping({ targetType: 'COLUMN', tableId: null }))).toBeNull();
    expect(mappingLink(mapping({ targetType: 'DATASET', datasetId: 4 }))).toEqual({ path: ['/datasets', 4], query: null });
    expect(mappingLink(mapping({ targetType: 'DATASET_FIELD', datasetId: null }))).toBeNull();
    expect(mappingLink(mapping({ targetId: null }))).toBeNull();
    expect(mappingLink(mapping({ targetStatus: 'MISSING' }))).toBeNull();
  });

  it('compares the pending revision with the live text', () => {
    expect(revisionRows(term())).toEqual([]);
    const rows = revisionRows(
      term({
        owner: null,
        pendingRevision: { name: 'Net revenue', definition: 'New text', domain: null, owner: { id: 1, username: 'ann', displayName: null }, certified: true, status: 'DRAFT', updatedBy: 'sam', updatedAt: null },
      }),
    );
    expect(rows.map((r) => [r.label, r.live, r.pending, r.changed])).toEqual([
      ['Name', 'Net revenue', 'Net revenue', false],
      ['Definition', 'Revenue after returns and discounts.', 'New text', true],
      ['Domain', 'Revenue', '—', true],
      ['Owner', '—', 'ann', true],
      ['Certified', 'Yes', 'Yes', false],
    ]);
  });

  it('diffs words', () => {
    expect(wordDiff('a b c', 'a x c')).toEqual([
      { text: 'a ', kind: 'same' },
      { text: 'b', kind: 'removed' },
      { text: 'x', kind: 'added' },
      { text: ' c', kind: 'same' },
    ]);
    expect(wordDiff('', 'new')).toEqual([{ text: 'new', kind: 'added' }]);
    expect(wordDiff('old', '')).toEqual([{ text: 'old', kind: 'removed' }]);
    const long = Array.from({ length: 600 }, (_, i) => `w${i}`).join(' ');
    expect(wordDiff(long, long + ' z')).toEqual([
      { text: long, kind: 'removed' },
      { text: long + ' z', kind: 'added' },
    ]);
  });

  it('builds the domain tree with totals that include sub-domains', () => {
    const tree = domainTree(DOMAINS);
    expect(tree.map((n) => [n.domain.name, n.total, n.depth])).toEqual([
      ['Finance', 5, 0],
      ['Operations', 0, 0],
    ]);
    expect(tree[0].children.map((n) => [n.domain.name, n.total, n.depth])).toEqual([['Revenue', 3, 1]]);
    expect(flattenTree(tree).map((n) => n.domain.id)).toEqual([1, 2, 3]);
    // A parent outside the list makes a root.
    expect(domainTree([domain({ id: 9, parent: { id: 99, key: 'x', name: 'X' } })]).map((n) => n.domain.id)).toEqual([9]);
  });

  it('lists domains for a select, indented, leaving some out', () => {
    expect(domainOptions(DOMAINS)).toEqual([
      { id: 1, label: 'Finance' },
      { id: 2, label: '\u2003Revenue' },
      { id: 3, label: 'Operations' },
    ]);
    expect(domainOptions(DOMAINS, new Set([1, 2])).map((o) => o.id)).toEqual([3]);
  });

  it('finds descendants and paths', () => {
    expect([...descendantIds(DOMAINS, 1)].sort()).toEqual([1, 2]);
    expect([...descendantIds(DOMAINS, 3)]).toEqual([3]);
    expect(domainPath(DOMAINS, 2)).toBe('Finance › Revenue');
    expect(domainPath(DOMAINS, null)).toBe('');
    expect(domainPath(DOMAINS, 42)).toBe('');
  });
});
