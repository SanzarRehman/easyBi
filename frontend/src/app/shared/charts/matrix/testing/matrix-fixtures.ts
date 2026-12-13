// Matrix test data: average amount and distinct customers by region (rows) and year (columns), with the totals the
// server sends (each level computed by the database, so they are not sums of the cells).

import { QueryResult, ResultColumn } from '@core/api/models';
import { VisualOptions, defaultOptions, emptyWells } from '../../visual-options';

export const REGION: ResultColumn = { name: 'region', label: 'Region', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'region', aggregation: null, timeGrain: null };
export const CITY: ResultColumn = { name: 'city', label: 'City', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'city', aggregation: null, timeGrain: null };
export const YEAR: ResultColumn = { name: 'created__year', label: 'Created (Year)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'YEAR' };
export const AVG: ResultColumn = { name: 'amount__avg', label: 'Average of Amount', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'amount', aggregation: 'AVG', timeGrain: null };
export const CUSTOMERS: ResultColumn = { name: 'customer__count_distinct', label: 'Distinct customers', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'customer', aggregation: 'COUNT_DISTINCT', timeGrain: null };
export const SUM: ResultColumn = { name: 'amount__sum', label: 'Sum of Amount', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'amount', aggregation: 'SUM', timeGrain: null };

const BASE = {
  datasetId: 1,
  truncated: false,
  warnings: [],
  appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
  sql: null,
  elapsedMillis: 1,
  executedAt: '',
};

/** Region × year, two measures. South has no 2023 row. */
export const PIVOT_RESULT: QueryResult = {
  ...BASE,
  columns: [REGION, YEAR, AVG, CUSTOMERS],
  rows: [
    ['North', '2023-01-01', 10, 2],
    ['North', '2024-01-01', 20, 3],
    ['South', '2024-01-01', 40, 1],
  ],
  rowCount: 3,
  totals: [
    { groupedBy: [], rows: [[null, null, 25, 4]], truncated: false },
    { groupedBy: ['created__year'], rows: [[null, '2023-01-01', 10, 2], [null, '2024-01-01', 26.5, 4]], truncated: false },
    { groupedBy: ['region'], rows: [['North', null, 15, 4], ['South', null, 40, 1]], truncated: false },
  ],
};

export function pivotOptions(patch: Partial<VisualOptions> = {}): VisualOptions {
  return {
    ...defaultOptions(),
    wells: {
      ...emptyWells(),
      category: [{ field: 'region', timeGrain: null }],
      series: [{ field: 'created', timeGrain: 'YEAR' }],
      values: [
        { field: 'amount', aggregation: 'AVG' },
        { field: 'customer', aggregation: 'COUNT_DISTINCT' },
      ],
    },
    ...patch,
  };
}

/** Region > city hierarchy, one measure, no columns. */
export const TREE_RESULT: QueryResult = {
  ...BASE,
  columns: [REGION, CITY, SUM],
  rows: [
    ['North', 'Bree', 1],
    ['North', 'Archet', 2],
    ['South', 'Crickhollow', 5],
  ],
  rowCount: 3,
  totals: [
    { groupedBy: [], rows: [[null, null, 8]], truncated: false },
    { groupedBy: ['region'], rows: [['North', null, 3], ['South', null, 5]], truncated: false },
  ],
};

export function treeOptions(patch: Partial<VisualOptions> = {}): VisualOptions {
  return {
    ...defaultOptions(),
    wells: {
      ...emptyWells(),
      category: [
        { field: 'region', timeGrain: null },
        { field: 'city', timeGrain: null },
      ],
      values: [{ field: 'amount', aggregation: 'SUM' }],
    },
    ...patch,
  };
}
