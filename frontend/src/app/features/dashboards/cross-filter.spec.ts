import { ResultColumn } from '@core/api/models';
import { ChartPoint, pointLabel } from '@shared/charts/chart-points';
import {
  TileSelection,
  clearSelection,
  filtersFromOtherTiles,
  isPointSelected,
  selectPoint,
  selectedKeys,
  selectionFields,
  selectionFilters,
  selectionLabel,
  toCrossFilters,
  unfilteredBy,
} from './cross-filter';

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name, role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}
const state = col('state', { label: 'State' });
const category = col('category', { label: 'Category' });
const month = col('order_date__month', { field: 'order_date', label: 'Order date (Month)', dataType: 'DATE', timeGrain: 'MONTH' });

function pt(...values: [ResultColumn, string | null][]): ChartPoint {
  const v = values.map(([column, value]) => ({ column, value }));
  return { values: v, label: pointLabel(v) };
}
const tx = pt([state, 'TX']);
const ca = pt([state, 'CA']);

describe('cross-filter selections', () => {
  it('selects, replaces and clears with plain clicks', () => {
    let list = selectPoint([], 't1', tx, false);
    expect(list).toEqual([{ tileId: 't1', points: [tx] }]);
    list = selectPoint(list, 't1', ca, false);
    expect(list).toEqual([{ tileId: 't1', points: [ca] }]);
    expect(selectPoint(list, 't1', ca, false)).toEqual([]);
  });

  it('adds and removes points with Ctrl/Cmd clicks', () => {
    let list = selectPoint([], 't1', tx, true);
    list = selectPoint(list, 't1', ca, true);
    expect(list[0].points).toEqual([tx, ca]);
    expect(isPointSelected(list, 't1', ca)).toBeTrue();
    expect(isPointSelected(list, 't2', ca)).toBeFalse();
    expect(selectedKeys(list, 't1')).toEqual([{ state: 'TX' }, { state: 'CA' }]);
    expect(selectedKeys(list, 't9')).toEqual([]);
    list = selectPoint(list, 't1', tx, true);
    expect(list[0].points).toEqual([ca]);
    expect(selectPoint(list, 't1', ca, true)).toEqual([]);
    const two = selectPoint(selectPoint([], 't1', tx, true), 't1', ca, true);
    expect(selectPoint(two, 't1', tx, false)).toEqual([{ tileId: 't1', points: [tx] }]);
  });

  it('keeps one selection per tile and AND-s tiles', () => {
    let list = selectPoint([], 't1', tx, false);
    list = selectPoint(list, 't2', pt([category, 'Toys']), false);
    expect(list.map((s) => s.tileId)).toEqual(['t1', 't2']);
    expect(toCrossFilters(list)).toEqual([
      { sourceTileId: 't1', filters: [{ field: 'state', operator: 'IN', values: ['TX'] }] },
      { sourceTileId: 't2', filters: [{ field: 'category', operator: 'IN', values: ['Toys'] }] },
    ]);
    expect(filtersFromOtherTiles(list, 't1')).toEqual([{ field: 'category', operator: 'IN', values: ['Toys'] }]);
    expect(clearSelection(list, 't1').map((s) => s.tileId)).toEqual(['t2']);
    expect(toCrossFilters([{ tileId: 'x', points: [pt([col('f', { field: null }), 'a'])] }])).toEqual([]);
  });

  it('turns a month into a date range and several values into IN', () => {
    const sel: TileSelection = { tileId: 't1', points: [pt([month, '2026-03-01'], [state, 'TX']), pt([month, '2026-05-01'], [state, 'CA'])] };
    expect(selectionFilters(sel)).toEqual([
      { field: 'order_date', operator: 'GTE', values: ['2026-03-01'] },
      { field: 'order_date', operator: 'LT', values: ['2026-06-01'] },
      { field: 'state', operator: 'IN', values: ['TX', 'CA'] },
    ]);
    expect(selectionFields(sel)).toEqual(['order_date', 'state']);
  });

  it('labels chips by field, dates by grain, several periods as a range', () => {
    expect(selectionLabel({ tileId: 't', points: [tx, ca, tx] })).toBe('State: TX, CA');
    expect(selectionLabel({ tileId: 't', points: [pt([month, '2026-03-01'])] })).toBe('Order date: Mar 2026');
    expect(selectionLabel({ tileId: 't', points: [pt([month, '2026-05-01']), pt([month, '2026-03-01'])] })).toBe('Order date: Mar 2026 – May 2026');
    expect(selectionLabel({ tileId: 't', points: [pt([state, 'TX'], [category, 'Toys'])] })).toBe('State: TX · Category: Toys');
    expect(selectionLabel({ tileId: 't', points: [pt([state, null])] })).toBe('State: (Blank)');
  });

  it('tells which tiles a selection cannot reach', () => {
    const list = selectPoint(selectPoint([], 't1', tx, false), 't2', pt([category, 'Toys']), false);
    expect(unfilteredBy(list, 't3', new Set(['state']))).toEqual(['Category: Toys']);
    expect(unfilteredBy(list, 't2', new Set(['category']))).toEqual(['State: TX']);
    expect(unfilteredBy(list, 't1', new Set(['state', 'category']))).toEqual([]);
    expect(unfilteredBy(list, 't3', null)).toEqual([]);
  });
});
