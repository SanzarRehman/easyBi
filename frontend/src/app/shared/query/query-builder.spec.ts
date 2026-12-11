import { DatasetField, ResultColumn } from '@core/api/models';
import { emptyWells } from '../charts/visual-options';
import {
  allowedAggregations,
  allowedTimeGrains,
  autoWellFor,
  buildQuery,
  columnIndex,
  defaultAggregation,
  queryParts,
  resolveWells,
  resultColumnName,
  wellItemFor,
  wellItemLabel,
  wellsFromQuery,
} from './query-builder';

function field(name: string, patch: Partial<DatasetField> = {}): DatasetField {
  return {
    name,
    tableAlias: 't',
    column: name,
    label: name.toUpperCase(),
    description: null,
    role: 'DIMENSION',
    aggregation: 'NONE',
    format: 'TEXT',
    dataType: 'TEXT',
    sourceType: 'text',
    columnExists: true,
    access: 'VISIBLE',
    ...patch,
  };
}

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name, role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}

const amount = field('amount', { role: 'MEASURE', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER' });
const created = field('created', { dataType: 'TIMESTAMP', format: 'DATE' });
const region = field('region');

describe('query builder', () => {
  it('limits aggregations by data type and masking', () => {
    expect(allowedAggregations(amount)).toContain('SUM');
    expect(allowedAggregations(region)).toEqual(['COUNT', 'COUNT_DISTINCT']);
    expect(allowedAggregations(created)).toEqual(['MIN', 'MAX', 'COUNT', 'COUNT_DISTINCT']);
    expect(allowedAggregations({ ...amount, access: 'MASKED' })).toEqual(['COUNT', 'COUNT_DISTINCT']);
    expect(allowedAggregations(null)).toEqual(['COUNT']);
  });

  it('offers time grains only on unmasked dates', () => {
    expect(allowedTimeGrains(created).length).toBe(5);
    expect(allowedTimeGrains({ ...created, access: 'MASKED' })).toEqual([]);
    expect(allowedTimeGrains(region)).toEqual([]);
  });

  it('picks a sensible default aggregation', () => {
    expect(defaultAggregation(amount)).toBe('SUM');
    expect(defaultAggregation({ ...amount, aggregation: 'AVG' })).toBe('AVG');
    expect(defaultAggregation({ ...amount, aggregation: 'NONE' })).toBe('SUM');
    expect(defaultAggregation(region)).toBe('COUNT_DISTINCT');
    expect(defaultAggregation({ ...amount, access: 'MASKED' })).toBe('COUNT');
  });

  it('creates well items for dropped fields', () => {
    expect(wellItemFor(amount, 'measure', 'BAR')).toEqual({ field: 'amount', aggregation: 'SUM', timeGrain: null });
    expect(wellItemFor(created, 'dimension', 'LINE')).toEqual({ field: 'created', aggregation: null, timeGrain: 'MONTH' });
    expect(wellItemFor(created, 'dimension', 'TABLE').timeGrain).toBeNull();
    expect(wellItemFor(null, 'measure', 'KPI')).toEqual({ field: null, aggregation: 'COUNT', timeGrain: null });
  });

  it('routes a clicked field to the first open well of its kind, then any open well', () => {
    const wells = emptyWells();
    expect(autoWellFor(region, 'BAR', wells)).toBe('category');
    expect(autoWellFor(amount, 'BAR', wells)).toBe('values');
    expect(autoWellFor(region, 'BAR', { ...wells, category: [{ field: 'x' }] })).toBe('series');
    expect(autoWellFor(region, 'KPI', wells)).toBe('values');
    expect(autoWellFor(amount, 'KPI', { ...wells, values: [{ field: 'a' }] })).toBeNull();
    expect(autoWellFor(null, 'COMBO', wells)).toBe('values');
  });

  it('builds dimensions and measures without duplicates, ignoring wells the visual lacks', () => {
    const wells = {
      category: [{ field: 'created', timeGrain: 'MONTH' as const }],
      series: [{ field: 'created', timeGrain: 'MONTH' as const }, { field: 'region' }],
      values: [{ field: 'amount', aggregation: 'SUM' as const }, { field: 'amount', aggregation: 'SUM' as const }, { field: null }],
      lineValues: [{ field: 'amount', aggregation: 'AVG' as const }],
    };
    const parts = queryParts('BAR', wells);
    expect(parts.dimensions).toEqual([
      { field: 'created', timeGrain: 'MONTH' },
      { field: 'region', timeGrain: null },
    ]);
    expect(parts.measures).toEqual([
      { field: 'amount', aggregation: 'SUM' },
      { field: null, aggregation: 'COUNT' },
    ]);
    expect(queryParts('COMBO', wells).measures.length).toBe(3);
  });

  it('builds the query definition with complete filters, sort and a clamped limit', () => {
    const q = buildQuery(
      {
        datasetId: 7,
        type: 'COLUMN',
        wells: { ...emptyWells(), category: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'SUM' }] },
        filters: [
          { field: 'region', operator: 'IN', values: ['N'] },
          { field: 'region', operator: 'IN', values: [] },
        ],
        sort: [{ field: 'amount__sum', direction: 'DESC' }, { field: '' }],
        limit: 99_999,
      },
      (f) => f.values.length > 0,
    );
    expect(q).toEqual({
      datasetId: 7,
      dimensions: [{ field: 'region', timeGrain: null }],
      measures: [{ field: 'amount', aggregation: 'SUM' }],
      filters: [{ field: 'region', operator: 'IN', values: ['N'] }],
      sort: [{ field: 'amount__sum', direction: 'DESC' }],
      limit: 10_000,
    });
    expect(buildQuery({ datasetId: 1, type: 'TABLE', wells: emptyWells(), filters: [], sort: [], limit: null }).limit).toBe(500);
    expect(buildQuery({ datasetId: 1, type: 'KPI', wells: emptyWells(), filters: [], sort: [], limit: 50 }).limit).toBe(1);
  });

  it('derives wells from a saved query', () => {
    const w = wellsFromQuery('LINE', {
      datasetId: 1,
      dimensions: [{ field: 'created', timeGrain: 'DAY' }, { field: 'region' }],
      measures: [{ aggregation: 'COUNT' }],
      filters: [],
      sort: [],
    });
    expect(w.category).toEqual([{ field: 'created', aggregation: null, timeGrain: 'DAY' }]);
    expect(w.series).toEqual([{ field: 'region', aggregation: null, timeGrain: null }]);
    expect(w.values).toEqual([{ field: null, aggregation: 'COUNT', timeGrain: null }]);
    expect(wellsFromQuery('TABLE', { datasetId: 1, dimensions: [{ field: 'a' }, { field: 'b' }], measures: [], filters: [], sort: [] }).category.length).toBe(2);
  });

  describe('result columns', () => {
    const columns = [
      col('created__month', { field: 'created', timeGrain: 'MONTH', dataType: 'DATE' }),
      col('region'),
      col('row_count', { role: 'MEASURE', field: null, aggregation: 'COUNT', dataType: 'NUMBER' }),
      col('amount__sum', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER' }),
    ];

    it('finds the column of a well item', () => {
      expect(columnIndex(columns, { field: 'created', timeGrain: 'MONTH' }, 'dimension')).toBe(0);
      expect(columnIndex(columns, { field: 'created' }, 'dimension')).toBe(-1);
      expect(columnIndex(columns, { field: null, aggregation: 'COUNT' }, 'measure')).toBe(2);
      expect(columnIndex(columns, { field: 'amount' }, 'measure')).toBe(3);
      expect(columnIndex(columns, { field: 'amount', aggregation: 'AVG' }, 'measure')).toBe(-1);
    });

    it('resolves wells, falling back to the result shape', () => {
      const wells = { ...emptyWells(), category: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'SUM' as const }] };
      expect(resolveWells('BAR', wells, { columns })).toEqual({ category: [1], series: [], values: [3], lineValues: [] });
      expect(resolveWells('BAR', null, { columns })).toEqual({ category: [0], series: [1], values: [2, 3], lineValues: [] });
      expect(resolveWells('TABLE', emptyWells(), { columns })).toEqual({ category: [0, 1], series: [], values: [2, 3], lineValues: [] });
    });

    it('names result columns like the backend', () => {
      expect(resultColumnName({ field: 'created', timeGrain: 'QUARTER' }, 'dimension')).toBe('created__quarter');
      expect(resultColumnName({ field: 'region' }, 'dimension')).toBe('region');
      expect(resultColumnName({ field: null, aggregation: 'COUNT' }, 'measure')).toBe('row_count');
      expect(resultColumnName({ field: 'amount', aggregation: 'COUNT_DISTINCT' }, 'measure')).toBe('amount__count_distinct');
    });

    it('labels chips', () => {
      const label = (n: string) => n.toUpperCase();
      expect(wellItemLabel({ field: 'amount', aggregation: 'SUM' }, 'measure', label)).toBe('Sum of AMOUNT');
      expect(wellItemLabel({ field: 'created', timeGrain: 'YEAR' }, 'dimension', label)).toBe('CREATED (Year)');
      expect(wellItemLabel({ field: null, aggregation: 'COUNT' }, 'measure', label)).toBe('Row count');
      expect(wellItemLabel({ field: 'region' }, 'dimension', label)).toBe('REGION');
    });
  });
});
