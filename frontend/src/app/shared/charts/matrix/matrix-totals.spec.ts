import { defaultOptions, emptyWells } from '../visual-options';
import { MAX_GROUPINGS, matrixAxes, matrixGroupings, totalsRequest } from './matrix-totals';
import { pivotOptions, treeOptions } from './testing/matrix-fixtures';

describe('matrix totals', () => {
  it('asks for the grand totals first, then row totals, then each level with and without columns', () => {
    // The same as the backend's SubtotalsTest.
    expect(matrixGroupings(['a', 'b'], ['c'], true)).toEqual([[], ['c'], ['a', 'b'], ['a'], ['a', 'c']]);
    expect(matrixGroupings(['a', 'b', 'c'], [], false)).toEqual([['a'], ['a', 'b']]);
    expect(matrixGroupings(['a'], [], true)).toEqual([[]]);
    const rows = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'];
    const many = matrixGroupings(rows, ['x'], true);
    expect(many.length).toBe(MAX_GROUPINGS);
    expect(many.slice(0, 3)).toEqual([[], ['x'], rows]);
  });

  it('reads row and column names from the wells, a field in both staying a row', () => {
    expect(matrixAxes(pivotOptions().wells)).toEqual({ rows: ['region'], cols: ['created__year'] });
    expect(
      matrixAxes({
        ...emptyWells(),
        category: [{ field: 'region' }, { field: 'region' }, { field: null }],
        series: [{ field: 'region' }, { field: 'day', timeGrain: 'MONTH' }],
      }),
    ).toEqual({ rows: ['region'], cols: ['day__month'] });
  });

  it('sends totals for matrices always and for tables with a total row', () => {
    expect(totalsRequest('MATRIX', pivotOptions())).toEqual({ groupings: [[], ['created__year'], ['region']] });
    expect(totalsRequest('MATRIX', treeOptions({ matrix: { rowSubtotals: true, columnTotals: true, grandTotal: false } }))).toEqual({ groupings: [['region']] });
    expect(totalsRequest('MATRIX', defaultOptions())).toEqual({ groupings: [] });
    expect(totalsRequest('TABLE', treeOptions())).toBeNull();
    expect(totalsRequest('TABLE', treeOptions({ table: { totals: true } }))).toEqual({ groupings: [[]] });
    expect(totalsRequest('TABLE', { ...defaultOptions(), table: { totals: true } })).toBeNull();
    expect(totalsRequest('COLUMN', treeOptions({ table: { totals: true } }))).toBeNull();
  });
});
