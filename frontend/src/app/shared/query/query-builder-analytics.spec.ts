import { DatasetField, ResultColumn } from '@core/api/models';
import { emptyWells, normalizeOptions } from '../charts/visual-options';
import {
  DesignerField,
  allowedAggregations,
  autoWellFor,
  buildQuery,
  columnIndex,
  defaultAggregation,
  measureLabel,
  measureOf,
  measureSources,
  queryParts,
  resultColumnName,
  wellItemFor,
  wellsFromQuery,
} from './query-builder';

function field(name: string, patch: Partial<DesignerField> = {}): DesignerField {
  return {
    name,
    tableAlias: 't',
    column: name,
    label: name.toUpperCase(),
    description: null,
    role: 'MEASURE',
    aggregation: 'SUM',
    format: 'NUMBER',
    dataType: 'NUMBER',
    sourceType: 'numeric',
    columnExists: true,
    access: 'VISIBLE',
    ...patch,
  } as DatasetField & DesignerField;
}

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name, role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'amount', aggregation: 'SUM', timeGrain: null, ...patch };
}

const margin = field('margin', { calculated: 'AGGREGATE', aggregation: 'NONE' });

describe('query builder: formulas, modifiers, totals and top N', () => {
  it('never aggregates an aggregate formula again and keeps it out of dimension wells', () => {
    expect(allowedAggregations(margin)).toEqual([]);
    expect(defaultAggregation(margin)).toBeNull();
    expect(wellItemFor(margin, 'measure', 'COLUMN')).toEqual({ field: 'margin', aggregation: null, timeGrain: null });
    const wells = emptyWells();
    wells.values = [{ field: 'x', aggregation: 'SUM' }];
    expect(autoWellFor(margin, 'PIE', wells)).toBeNull();
    expect(autoWellFor(field('band', { role: 'DIMENSION', calculated: 'ROW', dataType: 'TEXT' }), 'PIE', emptyWells())).toBe('category');
  });

  it('sends a modifier only when a measure has one, cleaned of unused options', () => {
    expect(measureOf({ field: 'amount', aggregation: 'SUM' })).toEqual({ field: 'amount', aggregation: 'SUM' });
    expect(measureOf({ field: null })).toEqual({ field: null, aggregation: 'COUNT' });
    expect(measureOf({ field: 'amount', aggregation: 'SUM', modifier: { type: 'RUNNING_TOTAL', partitionBy: ['x'] } })).toEqual({
      field: 'amount',
      aggregation: 'SUM',
      modifier: { type: 'RUNNING_TOTAL' },
    });
  });

  it('keeps the same measure with different modifiers, and maps each query measure to its chip', () => {
    const wells = emptyWells();
    wells.category = [{ field: 'region' }];
    wells.values = [
      { field: 'amount', aggregation: 'SUM' },
      { field: 'amount', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } },
      { field: 'amount', aggregation: 'SUM' },
    ];
    wells.lineValues = [{ field: 'amount', aggregation: 'SUM', modifier: { type: 'RANK' } }];
    const parts = queryParts('COMBO', wells);
    expect(parts.measures.map((m) => m.modifier?.type ?? null)).toEqual([null, 'PERCENT_OF_TOTAL', 'RANK']);
    expect(measureSources('COMBO', wells)).toEqual([
      { well: 'values', index: 0 },
      { well: 'values', index: 1 },
      { well: 'lineValues', index: 0 },
    ]);
    expect(measureSources('PIE', wells)).toEqual([
      { well: 'values', index: 0 },
      { well: 'values', index: 1 },
    ]);
  });

  it('adds formulas, HAVING and top N only when used, so old queries keep their JSON', () => {
    const wells = emptyWells();
    wells.category = [{ field: 'region' }];
    wells.values = [{ field: 'amount', aggregation: 'SUM' }];
    const base = { datasetId: 1, type: 'COLUMN' as const, wells, filters: [], sort: [], limit: null };
    const old = buildQuery(base);
    expect(Object.keys(old)).toEqual(['datasetId', 'dimensions', 'measures', 'filters', 'sort', 'limit']);
    expect(buildQuery({ ...base, calculatedFields: [], having: [], topN: null })).toEqual(old);
    const full = buildQuery({
      ...base,
      calculatedFields: [{ name: 'big', expression: '[amount] > 1' }],
      having: [{ field: 'amount__sum', operator: 'GT', values: [5] }],
      topN: { field: 'amount__sum', n: 3, direction: 'TOP', others: true },
    });
    expect(full.calculatedFields).toEqual([{ name: 'big', expression: '[amount] > 1', label: null, format: null }]);
    expect(full.having).toEqual([{ field: 'amount__sum', operator: 'GT', values: [5] }]);
    expect(full.topN).toEqual({ field: 'amount__sum', n: 3, direction: 'TOP', others: true, partitionBy: [] });
  });

  it('names and finds modified result columns', () => {
    const item = { field: 'amount', aggregation: 'SUM' as const, modifier: { type: 'RUNNING_TOTAL' as const } };
    expect(resultColumnName(item, 'measure')).toBe('amount__sum__running_total');
    expect(resultColumnName({ field: null, modifier: { type: 'RANK' } }, 'measure')).toBe('row_count__rank');
    expect(resultColumnName({ field: 'margin', aggregation: null }, 'measure')).toBe('margin');
    const columns = [col('amount__sum'), col('amount__sum__running_total', { modifier: 'RUNNING_TOTAL' }), col('margin', { field: 'margin', aggregation: null })];
    expect(columnIndex(columns, item, 'measure')).toBe(1);
    expect(columnIndex(columns, { field: 'amount', aggregation: 'SUM' }, 'measure')).toBe(0);
    expect(columnIndex(columns, { field: 'margin', aggregation: null }, 'measure')).toBe(2);
  });

  it('reads modifiers back from saved queries and options', () => {
    const wells = wellsFromQuery('TABLE', {
      datasetId: 1,
      dimensions: [],
      measures: [{ field: 'amount', aggregation: 'SUM', modifier: { type: 'DENSE_RANK', direction: 'ASC' } }, { field: 'amount', aggregation: 'AVG' }],
      filters: [],
      sort: [],
    });
    expect(wells.values).toEqual([
      { field: 'amount', aggregation: 'SUM', timeGrain: null, modifier: { type: 'DENSE_RANK', direction: 'ASC' } },
      { field: 'amount', aggregation: 'AVG', timeGrain: null },
    ]);
    const options = normalizeOptions({ wells: { values: [{ field: 'amount', aggregation: 'SUM', modifier: { type: 'MOVING_AVERAGE', periods: 4 } }, { field: 'x', modifier: 'junk' }] } });
    expect(options.wells.values[0].modifier).toEqual({ type: 'MOVING_AVERAGE', periods: 4 });
    expect('modifier' in options.wells.values[1]).toBeFalse();
  });

  it('labels a measure with its modifier', () => {
    expect(measureLabel({ field: 'amount', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } }, (n) => n.toUpperCase())).toBe('Sum of AMOUNT (% of total)');
    expect(measureLabel({ field: 'amount', aggregation: 'SUM', modifier: { type: 'RUNNING_TOTAL' } }, (n) => n)).toBe('Sum of amount (running total)');
    expect(measureLabel({ field: null }, (n) => n)).toBe('Row count');
  });
});
