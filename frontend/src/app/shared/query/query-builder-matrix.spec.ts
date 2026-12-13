import { QueryDefinition } from '@core/api/models';
import { emptyWells } from '../charts/visual-options';
import { buildQuery, wellsFromQuery } from './query-builder';

describe('query builder: matrix and totals', () => {
  it('sends totals only when given', () => {
    const wells = { ...emptyWells(), category: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'AVG' as const }] };
    const base = { datasetId: 1, type: 'MATRIX' as const, wells, filters: [], sort: [], limit: null };
    expect('totals' in buildQuery(base)).toBeFalse();
    const groupings = [[], ['region']];
    const q = buildQuery({ ...base, totals: { groupings } });
    expect(q.totals).toEqual({ groupings: [[], ['region']] });
    expect(q.totals!.groupings).not.toBe(groupings);
  });

  it('reads a saved matrix query: every dimension but the last are rows, the last the columns', () => {
    const query: QueryDefinition = {
      datasetId: 1,
      dimensions: [{ field: 'region', timeGrain: null }, { field: 'city', timeGrain: null }, { field: 'day', timeGrain: 'YEAR' }],
      measures: [{ field: 'amount', aggregation: 'SUM' }],
      filters: [],
      sort: [],
    };
    const wells = wellsFromQuery('MATRIX', query);
    expect(wells.category.map((c) => c.field)).toEqual(['region', 'city']);
    expect(wells.series.map((c) => c.field)).toEqual(['day']);
    expect(wells.values.length).toBe(1);
    expect(wellsFromQuery('MATRIX', { ...query, dimensions: query.dimensions.slice(0, 1) }).series).toEqual([]);
  });
});
