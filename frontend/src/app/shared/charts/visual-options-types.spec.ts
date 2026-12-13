import { VISUAL_TYPES } from '@core/api/models';
import { resolveWells, wellsFromQuery } from '../query/query-builder';
import { VISUAL_LABELS, WELL_SPECS, adaptWells, emptyWells, missingWells, normalizeOptions } from './visual-options';
import { funnelSettings, gaugeSettings, mapSettings, normalizeTypeSettings, waterfallSettings } from './visual-settings';

describe('visual options of the newer visuals', () => {
  it('gives every visual type wells and a label', () => {
    for (const type of VISUAL_TYPES) {
      expect(WELL_SPECS[type].length).toBeGreaterThan(0);
      expect(VISUAL_LABELS[type]).toBeTruthy();
    }
    expect(VISUAL_LABELS.HEATMAP).toBe('Heat map');
  });

  it('says what each newer visual is missing', () => {
    const dim = { field: 'region' };
    const sum = { field: 'amount', aggregation: 'SUM' as const };
    expect(missingWells('GAUGE', emptyWells())).toBe('Add a field to Value, target, maximum');
    expect(missingWells('GAUGE', { ...emptyWells(), values: [sum] })).toBeNull();
    expect(missingWells('HEATMAP', { ...emptyWells(), category: [dim], values: [sum] })).toBe('Add a field to Y axis');
    expect(missingWells('MAP', { ...emptyWells(), values: [sum] })).toBe('Add a field to Location');
    expect(missingWells('FUNNEL', { ...emptyWells(), category: [dim], values: [sum] })).toBeNull();
  });

  it('moves wells into the newer visuals within their limits', () => {
    const wells = { ...emptyWells(), category: [{ field: 'a' }, { field: 'b' }, { field: 'c' }], series: [{ field: 'd' }], values: [{ field: 'x' }, { field: 'y' }] };
    expect(adaptWells(wells, 'TREEMAP').category.map((i) => i.field)).toEqual(['a', 'b']);
    const heat = adaptWells(wells, 'HEATMAP');
    expect([heat.category.length, heat.series.length, heat.values.length]).toEqual([1, 1, 1]);
    expect(adaptWells(wells, 'MAP').category.map((i) => i.field)).toEqual(['a', 'b', 'c']);
    expect(adaptWells(wells, 'GAUGE').values.map((i) => i.field)).toEqual(['x', 'y']);
    expect(adaptWells(wells, 'GAUGE').category).toEqual([]);
  });

  it('derives wells from a query: heat maps take the second dimension as the Y axis', () => {
    const query = { datasetId: 1, dimensions: [{ field: 'day' }, { field: 'hour' }], measures: [{ field: 'n', aggregation: 'SUM' as const }], filters: [], sort: [], limit: null };
    const heat = wellsFromQuery('HEATMAP', query);
    expect([heat.category[0].field, heat.series[0].field]).toEqual(['day', 'hour']);
    expect(wellsFromQuery('TREEMAP', query).category.length).toBe(2);
    const cols = [
      { name: 'day', role: 'DIMENSION' },
      { name: 'hour', role: 'DIMENSION' },
      { name: 'n__sum', role: 'MEASURE' },
    ] as never;
    expect(resolveWells('HEATMAP', null, { columns: cols })).toEqual({ category: [0], series: [1], values: [2], lineValues: [] });
    expect(resolveWells('MAP', null, { columns: cols }).category).toEqual([0, 1]);
  });

  it('normalises the type settings and reads them with defaults', () => {
    const s = normalizeTypeSettings({
      gauge: { min: 'x', max: 100, target: 80, secondMeasure: 'max', bands: [{ to: 90, color: '#00FF00' }, { to: 'x', color: '#000' }, { to: 30, color: 'red' }] },
      funnel: { sort: 'none' },
      waterfall: { total: false, increase: '#123', decrease: 'nope' },
      map: { kind: 'globe' },
    });
    expect(s.gauge).toEqual({ min: null, max: 100, target: 80, secondMeasure: 'max', bands: [{ to: 90, color: '#00ff00' }] });
    expect(s.funnel).toEqual({ sort: 'none' });
    expect(s.waterfall).toEqual({ total: false, increase: '#112233', decrease: null, totalColor: null });
    expect(s.map).toEqual({ kind: 'auto' });
    expect(normalizeTypeSettings({ map: { kind: 'points' }, waterfall: 1 })).toEqual({ map: { kind: 'points' }, waterfall: { total: true, increase: null, decrease: null, totalColor: null } });
    expect(gaugeSettings({}).secondMeasure).toBe('target');
    expect(funnelSettings({}).sort).toBe('descending');
    expect(waterfallSettings({}).total).toBeTrue();
    expect(mapSettings({}).kind).toBe('auto');
    expect(normalizeOptions({ gauge: { target: 5 } }).gauge!.target).toBe(5);
    expect('gauge' in normalizeOptions({})).toBeFalse();
  });
});
