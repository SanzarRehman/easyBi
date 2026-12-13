import { Dataset, QueryDefinition, VisualSpec } from '@core/api/models';
import {
  canDrillDown,
  canDrillUp,
  currentColumn,
  drillDown,
  drillPointValue,
  drillRequest,
  drillTrail,
  drillUp,
  drilledVisual,
  expandLevel,
  initialDrill,
  isHierarchyDrill,
  reportDrill,
} from './drill';
import { DrillHierarchy, HierarchyDrillState, datasetHierarchies, usableHierarchies } from './hierarchy-drill';

const GEO: DrillHierarchy = { name: 'Geo', levels: ['region', 'city', 'store'], labels: ['Region', 'City', 'Store'] };

function query(dims: { field: string; timeGrain?: 'YEAR' | 'DAY' | null }[]): QueryDefinition {
  return { datasetId: 1, dimensions: dims.map((d) => ({ field: d.field, timeGrain: d.timeGrain ?? null })), measures: [{ field: 'amount', aggregation: 'SUM' }], filters: [], sort: [] };
}

function point(column: string, value: string | null, masked = false) {
  return { values: [{ column: { name: column, masked }, value }] };
}

describe('hierarchy drill', () => {
  it('starts on a dimension that is a level of a hierarchy, not on its last level or without hierarchies', () => {
    const state = initialDrill('BAR', query([{ field: 'region' }]), [GEO]);
    expect(isHierarchyDrill(state)).toBeTrue();
    expect(currentColumn(state!)).toBe('region');
    expect(canDrillDown(state)).toBeTrue();
    expect(canDrillUp(state)).toBeFalse();
    expect(initialDrill('BAR', query([{ field: 'store' }]), [GEO])).toBeNull();
    expect(initialDrill('BAR', query([{ field: 'region' }]))).toBeNull();
    expect(initialDrill('KPI', query([{ field: 'region' }]), [GEO])).toBeNull();
  });

  it('prefers the first drillable dimension in query order (a date before a hierarchy level)', () => {
    const date = initialDrill('TABLE', query([{ field: 'created', timeGrain: 'YEAR' }, { field: 'region' }]), [GEO]);
    expect(isHierarchyDrill(date)).toBeFalse();
    const geo = initialDrill('TABLE', query([{ field: 'created', timeGrain: 'DAY' }, { field: 'region' }]), [GEO]);
    expect(isHierarchyDrill(geo)).toBeTrue();
  });

  it('drills down to a value, expands, sends hierarchy and level with EQ filters, and goes back up', () => {
    const base = initialDrill('BAR', query([{ field: 'region' }]), [GEO])!;
    const north = drillDown(base, 'North')!;
    expect(currentColumn(north)).toBe('city');
    expect(drillRequest(north)).toEqual({ field: 'region', hierarchy: 'Geo', level: 'city', filters: [{ field: 'region', operator: 'EQ', values: ['North'] }] });
    expect(drillTrail(north)).toBe('All › North');
    const expanded = expandLevel(north)!;
    expect(currentColumn(expanded)).toBe('store');
    expect(drillTrail(expanded)).toBe('All › North › by Store');
    expect(canDrillDown(expanded)).toBeFalse();
    expect(drillDown(expanded, 'x')).toBeNull();
    expect(expandLevel(expanded)).toBeNull();
    expect(currentColumn(drillUp(expanded))).toBe('city');
    expect(drillRequest(base)).toBeNull();
    expect(drillTrail(base)).toBe('');
    expect(drillDown(base, null)).toBeNull();
  });

  it('does not drill to a level the query already groups by', () => {
    const state = initialDrill('TABLE', query([{ field: 'region' }, { field: 'city' }]), [GEO]) as HierarchyDrillState;
    expect(state.blocked).toEqual(['city']);
    expect(canDrillDown(state)).toBeFalse();
  });

  it('points the visual wells at the level shown', () => {
    const visual: VisualSpec = { type: 'BAR', options: { wells: { category: [{ field: 'region' }], series: [], values: [{ field: 'amount' }] } } };
    const base = initialDrill('BAR', query([{ field: 'region' }]), [GEO])!;
    expect(drilledVisual(visual, base)).toBe(visual);
    const wells = drilledVisual(visual, drillDown(base, 'North')).options['wells'] as { category: { field: string }[] };
    expect(wells.category[0].field).toBe('city');
    const noWells: VisualSpec = { type: 'BAR', options: {} };
    expect(drilledVisual(noWells, drillDown(base, 'North'))).toBe(noWells);
  });

  it('reads the drillable value of a point: none when missing, empty, masked or at the last level', () => {
    const base = initialDrill('BAR', query([{ field: 'region' }]), [GEO])!;
    expect(drillPointValue(base, point('region', 'North'))).toBe('North');
    expect(drillPointValue(base, point('region', null))).toBeNull();
    expect(drillPointValue(base, point('region', 'xxx', true))).toBeNull();
    expect(drillPointValue(base, point('other', 'North'))).toBeNull();
    expect(drillPointValue(null, point('region', 'North'))).toBeNull();
  });

  it('turns a drill request into the run API drill', () => {
    expect(reportDrill(null)).toBeNull();
    expect(reportDrill({ field: 'region', hierarchy: 'Geo', level: 'city', filters: [] })).toEqual({ field: 'region', hierarchy: 'Geo', level: 'city' });
    expect(reportDrill({ field: 'created', timeGrain: 'MONTH', filters: [] })).toEqual({ field: 'created', timeGrain: 'MONTH' });
  });

  it('cuts dataset hierarchies before a hidden level and labels the levels', () => {
    const dataset = {
      fields: [
        { name: 'region', label: 'Region', access: 'FULL' },
        { name: 'city', label: 'City', access: 'FULL' },
        { name: 'store', label: 'Store', access: 'HIDDEN' },
      ],
      calculatedFields: [{ name: 'band', label: 'Band', access: 'FULL', error: null }],
      hierarchies: [
        { name: 'Geo', levels: ['region', 'city', 'store'] },
        { name: 'Hidden first', levels: ['store', 'region'] },
        { name: 'With formula', levels: ['band', 'region'] },
      ],
    } as unknown as Dataset;
    expect(datasetHierarchies(dataset)).toEqual([
      { name: 'Geo', levels: ['region', 'city'], labels: ['Region', 'City'] },
      { name: 'With formula', levels: ['band', 'region'], labels: ['Band', 'Region'] },
    ]);
    expect(datasetHierarchies(null)).toEqual([]);
    expect(usableHierarchies([{ name: 'A', levels: ['a', 'b'] }], new Map([['a', 'A']]))).toEqual([]);
  });
});
