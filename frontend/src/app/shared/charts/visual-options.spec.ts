import { VISUAL_TYPES } from '@core/api/models';
import { WELL_SPECS, adaptWells, defaultOptions, emptyWells, missingWells, normalizeOptions } from './visual-options';

describe('visual options v1', () => {
  it('fills every default for empty, missing or foreign input', () => {
    for (const raw of [undefined, null, 42, 'x', [], {}]) {
      expect(normalizeOptions(raw)).toEqual(defaultOptions());
    }
  });

  it('keeps valid values and drops invalid ones', () => {
    const o = normalizeOptions({
      v: 1,
      wells: { category: [{ field: 'region' }, { nope: 1 }], values: [{ field: null, aggregation: 'COUNT' }], series: 'bad' },
      title: { show: false, text: 'Sales' },
      legend: { show: true, position: 'sideways' },
      dataLabels: true,
      numberFormat: { style: 'currency', decimals: 9, currency: 'eur' },
      seriesColors: { North: 2, South: 9, East: 1.5, West: '3' },
      axis: { xTitle: 'Month', gridLines: false },
      smooth: 'yes',
      extra: true,
    });
    expect(o.wells.category).toEqual([{ field: 'region', aggregation: null, timeGrain: null }]);
    expect(o.wells.values).toEqual([{ field: null, aggregation: 'COUNT', timeGrain: null }]);
    expect(o.wells.series).toEqual([]);
    expect(o.title).toEqual({ show: false, text: 'Sales' });
    expect(o.legend.position).toBe('bottom');
    expect(o.dataLabels).toBeTrue();
    expect(o.numberFormat).toEqual({ style: 'currency', decimals: null, currency: 'USD' });
    expect(o.seriesColors).toEqual({ North: 2 });
    expect(o.axis).toEqual({ xTitle: 'Month', yTitle: null, gridLines: false });
    expect(o.smooth).toBeFalse();
    expect((o as unknown as Record<string, unknown>)['extra']).toBeUndefined();
  });

  it('round-trips its own output', () => {
    const o = { ...defaultOptions(), dataLabels: true, seriesColors: { a: 3 } };
    expect(normalizeOptions(JSON.parse(JSON.stringify(o)))).toEqual(o);
  });

  it('defines wells for every visual type', () => {
    for (const type of VISUAL_TYPES) {
      expect(WELL_SPECS[type].length).toBeGreaterThan(0);
    }
  });

  describe('adaptWells', () => {
    const wells = {
      category: [{ field: 'month' }],
      series: [{ field: 'region' }],
      values: [{ field: 'amount', aggregation: 'SUM' as const }, { field: 'qty', aggregation: 'SUM' as const }],
      lineValues: [{ field: 'margin', aggregation: 'AVG' as const }],
    };

    it('folds the legend into rows and line values into values for a table', () => {
      const t = adaptWells(wells, 'TABLE');
      expect(t.category.map((i) => i.field)).toEqual(['month', 'region']);
      expect(t.values.map((i) => i.field)).toEqual(['amount', 'qty', 'margin']);
      expect(t.series).toEqual([]);
      expect(t.lineValues).toEqual([]);
    });

    it('caps wells by their maximum (pie: one category, one value)', () => {
      const p = adaptWells(wells, 'PIE');
      expect(p.category.length).toBe(1);
      expect(p.values.map((i) => i.field)).toEqual(['amount']);
    });

    it('keeps one value when a legend splits series', () => {
      expect(adaptWells(wells, 'COLUMN').values.map((i) => i.field)).toEqual(['amount']);
    });

    it('keeps line values for combo', () => {
      const c = adaptWells({ ...wells, series: [] }, 'COMBO');
      expect(c.lineValues.map((i) => i.field)).toEqual(['margin']);
      expect(c.values.length).toBe(2);
    });

    it('drops dimensions for a KPI', () => {
      const k = adaptWells(wells, 'KPI');
      expect(k.category).toEqual([]);
      expect(k.values.length).toBe(1);
    });
  });

  describe('missingWells', () => {
    it('asks for the required wells', () => {
      expect(missingWells('BAR', emptyWells())).toBe('Add a field to Values');
      expect(missingWells('PIE', { ...emptyWells(), values: [{ field: 'a' }] })).toBe('Add a field to Category');
      expect(missingWells('SCATTER', { ...emptyWells(), category: [{ field: 'd' }], values: [{ field: 'x' }] })).toBe('Add 2 fields to X and Y');
      expect(missingWells('TABLE', emptyWells())).toBe('Add fields to Rows or Values');
      expect(missingWells('COMBO', { ...emptyWells(), category: [{ field: 'm' }] })).toBe('Add a field to Column values or Line values');
    });

    it('is null when complete', () => {
      expect(missingWells('KPI', { ...emptyWells(), values: [{ field: null, aggregation: 'COUNT' }] })).toBeNull();
      expect(missingWells('TABLE', { ...emptyWells(), category: [{ field: 'a' }] })).toBeNull();
    });
  });
});
