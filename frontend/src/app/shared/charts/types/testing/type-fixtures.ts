import { QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { resolveWells } from '../../../query/query-builder';
import type { ChartInput } from '../../chart-options';
import { VisualOptions, defaultOptions } from '../../visual-options';

export const PALETTE = ['#c1', '#c2', '#c3', '#c4', '#c5', '#c6', '#c7', '#c8'];

export function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name.toUpperCase(), role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}

export function measure(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return col(name, { role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', aggregation: 'SUM', ...patch });
}

export function result(columns: ResultColumn[], rows: QueryResult['rows']): Pick<QueryResult, 'columns' | 'rows'> {
  return { columns, rows };
}

export function chartInput(type: VisualType, r: Pick<QueryResult, 'columns' | 'rows'>, patch: Partial<VisualOptions> = {}, extra: Partial<ChartInput> = {}): ChartInput {
  return { type, options: { ...defaultOptions(), ...patch }, result: r, palette: PALETTE, ...extra };
}

export function wellsOf(input: ChartInput) {
  return resolveWells(input.type, input.options.wells, input.result);
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export type AnyOption = Record<string, any>;
