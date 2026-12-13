import { DashboardFilter } from '@core/api/models';
import {
  canAdminDashboard,
  canEditDashboard,
  fieldForFilter,
  filterFieldUnion,
  runnableFilters,
  sameValues,
  statusLabel,
  tileDatasetIds,
  tileTitle,
  toQueryFilter,
  withQueryFilter,
} from './dashboard-common';
import { dashboard, dataset, datasetField } from './testing/dashboard-fixtures';

describe('dashboard helpers', () => {
  it('decides who edits and who administers', () => {
    expect(canEditDashboard('CONTRIBUTOR', false)).toBeTrue();
    expect(canEditDashboard('ADMIN', false)).toBeTrue();
    expect(canEditDashboard('VIEWER', false)).toBeFalse();
    expect(canEditDashboard(null, true)).toBeTrue();
    expect(canAdminDashboard('CONTRIBUTOR', false)).toBeFalse();
    expect(canAdminDashboard('ADMIN', false)).toBeTrue();
    expect(canAdminDashboard(undefined, true)).toBeTrue();
  });

  it('unions visible fields across datasets, first dataset wins, sorted by label', () => {
    const a = dataset(2);
    const b = dataset(3, [datasetField('proc_name', 'Other label'), datasetField('amount', 'Amount', { dataType: 'NUMBER' }), datasetField('card', 'Card', { access: 'MASKED' })]);
    const union = filterFieldUnion([a, b]);
    expect(union.map((f) => f.name)).toEqual(['amount', 'card', 'created', 'proc_name']);
    expect(union.find((f) => f.name === 'proc_name')!.datasetId).toBe(2);
    expect(union.find((f) => f.name === 'card')!.masked).toBeTrue();
    expect(union.some((f) => f.name === 'salary')).toBeFalse();
  });

  it('labels a filter field with the filter label', () => {
    const union = filterFieldUnion([dataset()]);
    const f: DashboardFilter = { id: 'f', label: 'Process', field: 'proc_name', operator: 'IN', values: [] };
    expect(fieldForFilter(f, union)!.label).toBe('Process');
    expect(fieldForFilter({ ...f, label: null }, union)!.label).toBe('Process name');
    expect(fieldForFilter({ ...f, field: 'nope' }, union)).toBeNull();
  });

  it('converts between dashboard and query filters', () => {
    const f: DashboardFilter = { id: 'f', label: 'L', field: 'a', operator: 'IN', values: ['x'], appliesTo: [2] };
    expect(toQueryFilter(f)).toEqual({ field: 'a', operator: 'IN', values: ['x'] });
    expect(withQueryFilter(f, { field: 'b', operator: 'EQ', values: [1] })).toEqual({ id: 'f', label: 'L', field: 'b', operator: 'EQ', values: [1], appliesTo: [2] });
  });

  it('holds back half-filled filters, keeps empty and complete ones', () => {
    const union = filterFieldUnion([dataset(2, [datasetField('n', 'N', { dataType: 'NUMBER' })])]);
    const filters: DashboardFilter[] = [
      { id: 'a', label: null, field: 'n', operator: 'BETWEEN', values: [1] },
      { id: 'b', label: null, field: 'n', operator: 'BETWEEN', values: [1, 2] },
      { id: 'c', label: null, field: 'n', operator: 'IN', values: [] },
      { id: 'd', label: null, field: 'unknown', operator: 'EQ', values: ['x'] },
    ];
    expect(runnableFilters(filters, union).map((f) => f.id)).toEqual(['b', 'c', 'd']);
  });

  it('lists tile datasets, titles tiles and formats status', () => {
    const d = dashboard();
    expect(tileDatasetIds(d.reports)).toEqual([2]);
    const [t1, t2, t3] = d.version.layout.tiles!;
    expect(tileTitle(t1, d.reports[0])).toBe('Tasks');
    expect(tileTitle(t2, d.reports[1])).toBe('Secret');
    expect(tileTitle(t3, null)).toBe('Text');
    expect(tileTitle(t1, null)).toBe('Report 10');
    expect(statusLabel({ publishedVersionNo: null, latestVersionNo: 1 })).toBe('Draft');
    expect(statusLabel({ publishedVersionNo: 3, latestVersionNo: 4 })).toBe('Published v3');
    expect(sameValues([1, 'a'], [1, 'a'])).toBeTrue();
    expect(sameValues([1], [2])).toBeFalse();
  });
});
