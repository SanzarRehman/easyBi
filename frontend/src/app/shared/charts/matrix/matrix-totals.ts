// Which totals a visual asks the server for (QueryDefinition.totals). The server computes each grouping with its own
// secured query, so subtotals of averages, distinct counts, ratios and "% of total" are right; the web app never
// sums rows. Keep matrixGroupings() in step with the backend's Subtotals.matrixGroupings.

import { QueryTotals, VisualType } from '@core/api/models';
import { VisualOptions, Wells, matrixSettings, tableSettings } from '../visual-options';

/** The server's cap on groupings per query. */
export const MAX_GROUPINGS = 12;

/**
 * The groupings a matrix needs, most important first (cut at MAX_GROUPINGS): the grand totals (when on), the row
 * totals across columns, then each row level's subtotals without and with the columns. Collapsed rows show their
 * level's subtotals, so the levels are asked for even when subtotal rows are switched off.
 */
export function matrixGroupings(rows: readonly string[], cols: readonly string[], grandTotal: boolean): string[][] {
  const out: string[][] = [];
  const pivoted = cols.length > 0;
  if (grandTotal) {
    out.push([]);
    if (pivoted) out.push([...cols]);
  }
  if (pivoted) out.push([...rows]);
  for (let k = 1; k < rows.length; k++) {
    out.push(rows.slice(0, k));
    if (pivoted) out.push([...rows.slice(0, k), ...cols]);
  }
  return out.slice(0, MAX_GROUPINGS);
}

/** The result column name of a dimension well item (`field` or `field__month`). */
function dimensionName(item: { field: string | null; timeGrain?: string | null }): string | null {
  if (!item.field) return null;
  return item.timeGrain ? `${item.field}__${item.timeGrain.toLowerCase()}` : item.field;
}

/** Row and column dimension names of a matrix, without repeats (a field in both wells stays a row). */
export function matrixAxes(wells: Wells): { rows: string[]; cols: string[] } {
  const rows: string[] = [];
  for (const item of wells.category) {
    const n = dimensionName(item);
    if (n && !rows.includes(n)) rows.push(n);
  }
  const cols: string[] = [];
  for (const item of wells.series) {
    const n = dimensionName(item);
    if (n && !rows.includes(n) && !cols.includes(n)) cols.push(n);
  }
  return { rows, cols };
}

/**
 * The totals a visual asks for: a matrix always sends its groupings (an empty list when none are needed, so the
 * server does not add its defaults), a table with "Total row" on asks for the grand total. Null for the others.
 */
export function totalsRequest(type: VisualType, options: Pick<VisualOptions, 'wells' | 'matrix' | 'table'>): QueryTotals | null {
  if (type === 'MATRIX') {
    const { rows, cols } = matrixAxes(options.wells);
    return { groupings: rows.length ? matrixGroupings(rows, cols, matrixSettings(options).grandTotal) : [] };
  }
  if (type === 'TABLE' && tableSettings(options).totals && options.wells.values.length) {
    return { groupings: [[]] };
  }
  return null;
}
