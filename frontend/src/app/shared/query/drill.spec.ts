import { QueryDefinition } from '@core/api/models';
import {
  NEXT_GRAIN,
  addPeriod,
  canDrillDown,
  canDrillUp,
  currentColumn,
  drillDown,
  drillRequest,
  drillTrail,
  drillUp,
  drilledVisual,
  expandLevel,
  initialDrill,
  isDrilled,
  isoDate,
  periodFilters,
  periodOf,
} from './drill';

function query(patch: Partial<QueryDefinition> = {}): QueryDefinition {
  return {
    datasetId: 1,
    dimensions: [{ field: 'order_date', timeGrain: 'YEAR' }, { field: 'region' }],
    measures: [{ field: 'amount', aggregation: 'SUM' }],
    filters: [],
    sort: [],
    ...patch,
  };
}

describe('drill', () => {
  it('follows the natural date hierarchy (weeks go straight to days)', () => {
    expect(NEXT_GRAIN).toEqual({ YEAR: 'QUARTER', QUARTER: 'MONTH', MONTH: 'DAY', WEEK: 'DAY', DAY: null });
  });

  it('reads ISO dates from result values', () => {
    expect(isoDate('2026-03-01')).toBe('2026-03-01');
    expect(isoDate('2026-03-01T00:00:00Z')).toBe('2026-03-01');
    expect(isoDate('March')).toBeNull();
    expect(isoDate(42)).toBeNull();
    expect(isoDate(null)).toBeNull();
  });

  it('adds one period per grain, across month and year ends', () => {
    expect(addPeriod('2026-12-31', 'DAY')).toBe('2027-01-01');
    expect(addPeriod('2026-03-30', 'WEEK')).toBe('2026-04-06');
    expect(addPeriod('2026-12-01', 'MONTH')).toBe('2027-01-01');
    expect(addPeriod('2026-10-01', 'QUARTER')).toBe('2027-01-01');
    expect(addPeriod('2024-01-01', 'YEAR')).toBe('2025-01-01');
  });

  it('turns a clicked period into a half-open date range', () => {
    expect(periodOf('2026-03-01', 'MONTH')).toEqual({ start: '2026-03-01', end: '2026-04-01', grain: 'MONTH', label: 'Mar 2026' });
    expect(periodOf('2026-04-01', 'QUARTER')!.label).toBe('Q2 2026');
    expect(periodOf('2026-02-28', 'DAY')!.end).toBe('2026-03-01');
    expect(periodOf('x', 'DAY')).toBeNull();
    expect(periodFilters('d', [])).toEqual([]);
    const jan = periodOf('2026-01-01', 'MONTH')!;
    const mar = periodOf('2026-03-01', 'MONTH')!;
    expect(periodFilters('d', [mar, jan])).toEqual([
      { field: 'd', operator: 'GTE', values: ['2026-01-01'] },
      { field: 'd', operator: 'LT', values: ['2026-04-01'] },
    ]);
  });

  it('starts at the report grain of the first refinable date dimension', () => {
    expect(initialDrill('COLUMN', query())).toEqual({ field: 'order_date', baseColumn: 'order_date__year', levels: [{ grain: 'YEAR', period: null }] });
    expect(initialDrill('KPI', query())).toBeNull();
    expect(initialDrill('SCATTER', query())).toBeNull();
    expect(initialDrill('TABLE', null)).toBeNull();
    expect(initialDrill('LINE', query({ dimensions: [{ field: 'order_date', timeGrain: 'DAY' }] }))).toBeNull();
    expect(initialDrill('LINE', query({ dimensions: [{ field: 'region' }] }))).toBeNull();
    const formula = query({ calculatedFields: [{ name: 'order_date', expression: '[x]' }] });
    expect(initialDrill('LINE', formula)).toBeNull();
  });

  it('drills down into a period, expands, and drills back up', () => {
    const base = initialDrill('COLUMN', query())!;
    expect(isDrilled(base)).toBeFalse();
    expect(canDrillUp(base)).toBeFalse();
    expect(canDrillDown(base)).toBeTrue();
    expect(drillRequest(base)).toBeNull();
    expect(drillTrail(base)).toBe('');
    expect(drillUp(base)).toBe(base);

    const y2026 = drillDown(base, '2026-01-01')!;
    expect(currentColumn(y2026)).toBe('order_date__quarter');
    expect(drillRequest(y2026)).toEqual({
      field: 'order_date',
      timeGrain: 'QUARTER',
      filters: [
        { field: 'order_date', operator: 'GTE', values: ['2026-01-01'] },
        { field: 'order_date', operator: 'LT', values: ['2027-01-01'] },
      ],
    });
    const q2 = drillDown(y2026, '2026-04-01')!;
    expect(drillTrail(q2)).toBe('2026 › Q2 2026 › by month');
    expect(drillRequest(q2)!.filters[1].values).toEqual(['2026-07-01']);

    const days = expandLevel(q2)!;
    expect(drillRequest(days)!.timeGrain).toBe('DAY');
    expect(drillRequest(days)!.filters[0].values).toEqual(['2026-04-01']);
    expect(drillTrail(days)).toBe('2026 › Q2 2026 › by day');
    expect(canDrillDown(days)).toBeFalse();
    expect(expandLevel(days)).toBeNull();
    expect(drillDown(days, '2026-04-02')).toBeNull();

    expect(drillUp(days)).toEqual(q2);
    expect(drillUp(drillUp(q2))).toEqual(base);
    expect(drillDown(base, null)).toBeNull();
  });

  it('expands from the top without limiting the period', () => {
    const quarters = expandLevel(initialDrill('COLUMN', query())!)!;
    expect(drillRequest(quarters)).toEqual({ field: 'order_date', timeGrain: 'QUARTER', filters: [] });
    expect(drillTrail(quarters)).toBe('by quarter');
    expect(canDrillDown(null)).toBeFalse();
    expect(canDrillUp(null)).toBeFalse();
  });

  it('points the visual wells at the drilled column', () => {
    const visual = {
      type: 'COLUMN' as const,
      options: { v: 1, wells: { category: [{ field: 'order_date', timeGrain: 'YEAR' }], series: [{ field: 'region' }], values: [{ field: 'amount' }] } },
    };
    const base = initialDrill('COLUMN', query())!;
    expect(drilledVisual(visual, base)).toBe(visual);
    expect(drilledVisual(visual, null)).toBe(visual);
    const drilled = drilledVisual(visual, drillDown(base, '2026-01-01'));
    const wells = drilled.options['wells'] as Record<string, unknown[]>;
    expect(wells['category']).toEqual([{ field: 'order_date', timeGrain: 'QUARTER' }]);
    expect(wells['series']).toEqual([{ field: 'region' }]);
    expect(wells['values']).toEqual([{ field: 'amount' }]);
    const noWells = { type: 'TABLE' as const, options: {} };
    expect(drilledVisual(noWells, drillDown(base, '2026-01-01'))).toBe(noWells);
  });
});
