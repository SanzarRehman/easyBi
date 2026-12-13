// The MATRIX visual as a pure view model: a row hierarchy (expand / collapse per node), column headers pivoted from
// the column dimensions, one data column per column value and measure, and totals. Every subtotal and total comes
// from the server (result.totals: the same query at coarser groupings, see matrix-totals.ts); nothing is summed
// here, so averages, distinct counts and ratios are right. A total the server did not send shows empty.

import { CellValue, QueryResult, ResultColumn } from '@core/api/models';
import { columnIndex } from '../../query/query-builder';
import { categoryLabel } from '../chart-options';
import { ChartPoint, PointValue, pointLabel } from '../chart-points';
import { CellFormat, MeasureStats, evaluateCell, itemsForColumn, statsOf } from '../conditional-format';
import { formatCell, toNumber } from '../value-format';
import { VisualOptions, matrixSettings } from '../visual-options';

/** Column values past this many are cut (with a note)… */
export const MAX_COLUMN_VALUES = 60;
/** …and lines past this many data cells. */
export const MAX_CELLS = 20_000;
/** Sort key of the row headers (else a measure column name: sorts by the row's total of that measure). */
export const ROW_HEADER = '__row';

export interface MatrixSort {
  by: string;
  direction: 'ASC' | 'DESC';
}

export interface MatrixInput {
  result: Pick<QueryResult, 'columns' | 'rows' | 'totals' | 'truncated'>;
  options: VisualOptions;
  /** Keys of collapsed row nodes. */
  collapsed: ReadonlySet<string>;
  sort: MatrixSort | null;
}

export interface MatrixHeader {
  label: string;
  colspan: number;
  rowspan: number;
  kind: 'corner' | 'column' | 'measure' | 'total';
  /** Clicking the header sorts by this (ROW_HEADER or a measure column name). */
  sortBy: string | null;
  numeric: boolean;
}

export interface MatrixCell {
  text: string;
  raw: number | null;
  numeric: boolean;
  masked: boolean;
  /** In the Total column or the grand total line. */
  total: boolean;
  format: CellFormat | null;
  point: ChartPoint | null;
}

export interface MatrixLine {
  kind: 'node' | 'grand';
  level: number;
  label: string;
  key: string;
  expandable: boolean;
  expanded: boolean;
  point: ChartPoint | null;
  cells: MatrixCell[];
}

export interface MatrixModel {
  headers: MatrixHeader[][];
  lines: MatrixLine[];
  /** Keys of every node that has children ("Collapse all"). */
  parentKeys: string[];
  levels: number;
  notes: string[];
}

type Row = readonly CellValue[];

function keyPart(v: CellValue | undefined): string {
  return v === null || v === undefined ? '\u0000' : `\u0004${String(v)}`;
}

/** Lookup key of a set of dimension values: `index=value` sorted by column index. */
function keyOf(fixed: ReadonlyMap<number, CellValue>): string {
  return [...fixed.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([i, v]) => `${i}=${keyPart(v)}`)
    .join('\u0001');
}

function groupKey(indices: Iterable<number>): string {
  return [...indices].sort((a, b) => a - b).join(',');
}

/** Rows of every grouping by group key, then by the key of their grouped values. */
function indexTotals(result: MatrixInput['result'], dims: readonly number[]): Map<string, Map<string, Row>> {
  const out = new Map<string, Map<string, Row>>();
  const add = (indices: number[], rows: readonly Row[]) => {
    const byKey = new Map<string, Row>();
    for (const row of rows) byKey.set(keyOf(new Map(indices.map((i) => [i, row[i]]))), row);
    out.set(groupKey(indices), byKey);
  };
  add([...dims], result.rows);
  for (const t of result.totals ?? []) {
    const indices = t.groupedBy.map((n) => result.columns.findIndex((c) => c.name === n));
    if (indices.every((i) => i >= 0)) add(indices, t.rows);
  }
  return out;
}

/** Natural order: numbers by value, text with numeric parts, empty values last. */
export function compareValues(a: CellValue | undefined, b: CellValue | undefined): number {
  const an = a === null || a === undefined;
  const bn = b === null || b === undefined;
  if (an || bn) return an === bn ? 0 : an ? 1 : -1;
  if (typeof a === 'number' && typeof b === 'number') return a - b;
  return String(a).localeCompare(String(b), 'en', { numeric: true });
}

interface Node {
  path: CellValue[];
  key: string;
  children: Node[];
  byKey: Map<string, Node>;
}

function node(path: CellValue[]): Node {
  return { path, key: path.map(keyPart).join('\u0002'), children: [], byKey: new Map() };
}

/** Row, column and value result columns of the matrix (fallback: all dimensions but the last are rows). */
export function matrixWells(result: Pick<QueryResult, 'columns'>, options: VisualOptions): { rows: number[]; cols: number[]; values: number[] } {
  const cols = result.columns;
  const pick = (items: VisualOptions['wells']['category'], kind: 'dimension' | 'measure') =>
    items.map((item) => columnIndex(cols, item, kind)).filter((i, at, all) => i >= 0 && all.indexOf(i) === at);
  let rows = pick(options.wells.category, 'dimension');
  let across = pick(options.wells.series, 'dimension').filter((i) => !rows.includes(i));
  let values = pick(options.wells.values, 'measure');
  if (!rows.length && !across.length && !values.length) {
    const dims = cols.map((c, i) => (c.role === 'DIMENSION' ? i : -1)).filter((i) => i >= 0);
    const r = dims.length >= 2 ? dims.length - 1 : dims.length;
    rows = dims.slice(0, r);
    across = dims.slice(r);
    values = cols.map((c, i) => (c.role === 'MEASURE' ? i : -1)).filter((i) => i >= 0);
  }
  return { rows, cols: across, values };
}

export function buildMatrix(input: MatrixInput): MatrixModel {
  const { result, options } = input;
  const columns = result.columns;
  const settings = matrixSettings(options);
  const { rows: rowIdx, cols: colIdx, values } = matrixWells(result, options);
  const notes: string[] = [];
  const hasTotals = !!result.totals;
  const index = indexTotals(result, [...rowIdx, ...colIdx]);
  const lookup = (fixed: Map<number, CellValue>): Row | undefined => index.get(groupKey(fixed.keys()))?.get(keyOf(fixed));

  // Column values (sorted), cut at the cap.
  const leafMap = new Map<string, CellValue[]>();
  for (const row of result.rows) {
    const path = colIdx.map((i) => row[i]);
    leafMap.set(path.map(keyPart).join('\u0002'), path);
  }
  let leaves = [...leafMap.values()].sort((a, b) => {
    for (let i = 0; i < a.length; i++) {
      const c = compareValues(a[i], b[i]);
      if (c) return c;
    }
    return 0;
  });
  if (leaves.length > MAX_COLUMN_VALUES) {
    notes.push(`Showing the first ${MAX_COLUMN_VALUES} of ${leaves.length} column values. Filter, or move a field to Rows.`);
    leaves = leaves.slice(0, MAX_COLUMN_VALUES);
  }
  const pivoted = colIdx.length > 0;
  const totalColumn = pivoted && settings.columnTotals && hasTotals;

  // Row tree in first-seen order (the server's order), then sorted when asked.
  const root = node([]);
  for (const row of result.rows) {
    let parent = root;
    const path: CellValue[] = [];
    for (const i of rowIdx) {
      path.push(row[i]);
      const k = path.map(keyPart).join('\u0002');
      let child = parent.byKey.get(k);
      if (!child) {
        child = node([...path]);
        parent.byKey.set(k, child);
        parent.children.push(child);
      }
      parent = child;
    }
  }
  const rowFixed = (path: readonly CellValue[]) => new Map(path.map((v, l) => [rowIdx[l], v] as [number, CellValue]));
  const sort = input.sort;
  const sortValue = (n: Node): CellValue | undefined => {
    if (!sort || sort.by === ROW_HEADER) return undefined;
    const m = columns.findIndex((c) => c.name === sort.by);
    return m < 0 ? undefined : lookup(rowFixed(n.path))?.[m];
  };
  const sortChildren = (n: Node) => {
    if (sort) {
      const dir = sort.direction === 'DESC' ? -1 : 1;
      const level = n.path.length;
      n.children.sort((a, b) => {
        const x = sort.by === ROW_HEADER ? a.path[level] : sortValue(a);
        const y = sort.by === ROW_HEADER ? b.path[level] : sortValue(b);
        const empty = (v: CellValue | undefined) => v === null || v === undefined;
        if (empty(x) || empty(y)) return compareValues(x, y); // empty values last either way
        return dir * compareValues(x, y);
      });
    }
    n.children.forEach(sortChildren);
  };
  sortChildren(root);

  // Conditional formatting: per measure, from the leaf values.
  const cf = options.conditionalFormatting ?? null;
  const formats = new Map<number, { items: ReturnType<typeof itemsForColumn>; stats: MeasureStats | null }>();
  for (const m of values) {
    const items = itemsForColumn(cf, columns[m]);
    if (items.length) formats.set(m, { items, stats: statsOf(result.rows.map((r) => toNumber(r[m]))) });
  }

  const pointOf = (fixed: Map<number, CellValue>): ChartPoint | null => {
    const pv: PointValue[] = [...fixed.entries()].sort((a, b) => a[0] - b[0]).map(([i, value]) => ({ column: columns[i], value }));
    return pv.length ? { values: pv, label: pointLabel(pv) } : null;
  };
  const cell = (row: Row | undefined, m: number, total: boolean, point: ChartPoint | null, formatted: boolean): MatrixCell => {
    const column: ResultColumn = columns[m];
    const raw = row ? toNumber(row[m]) : null;
    const f = formatted ? formats.get(m) : undefined;
    return {
      text: row ? formatCell(row[m], column, options.numberFormat) : '',
      raw,
      numeric: column.dataType === 'NUMBER' && !column.masked,
      masked: column.masked,
      total,
      format: f && row ? evaluateCell(f.items, raw, f.stats) : null,
      point,
    };
  };
  const cellsFor = (rowPath: readonly CellValue[] | null, show: boolean, leafLine: boolean): MatrixCell[] => {
    const out: MatrixCell[] = [];
    const base = rowPath ? rowFixed(rowPath) : new Map<number, CellValue>();
    const isGrand = rowPath === null;
    for (const leaf of pivoted ? leaves : [[]]) {
      const fixed = new Map(base);
      leaf.forEach((v, l) => fixed.set(colIdx[l], v));
      const row = show ? lookup(fixed) : undefined;
      const point = pointOf(fixed);
      for (const m of values) out.push(cell(row, m, isGrand, point, leafLine && !isGrand));
    }
    if (totalColumn) {
      const row = show ? lookup(base) : undefined;
      for (const m of values) out.push(cell(row, m, true, pointOf(base), false));
    }
    return out;
  };

  // Lines, depth first.
  const lines: MatrixLine[] = [];
  const parentKeys: string[] = [];
  const levels = rowIdx.length;
  const dataColumns = Math.max(1, (pivoted ? leaves.length : 1) * values.length + (totalColumn ? values.length : 0));
  const maxLines = Math.max(1, Math.floor(MAX_CELLS / dataColumns));
  let cut = 0;
  const walk = (n: Node) => {
    for (const child of n.children) {
      const level = child.path.length - 1;
      const expandable = level < levels - 1;
      if (expandable) parentKeys.push(child.key);
      const expanded = expandable && !input.collapsed.has(child.key);
      if (lines.length >= maxLines) {
        cut++;
      } else {
        const show = !expandable || !expanded || settings.rowSubtotals;
        lines.push({
          kind: 'node',
          level,
          label: categoryLabel(child.path[level], columns[rowIdx[level]]),
          key: child.key,
          expandable,
          expanded,
          point: pointOf(rowFixed(child.path)),
          cells: cellsFor(child.path, show, !expandable),
        });
      }
      if (expanded) walk(child);
    }
  };
  walk(root);
  if (cut) notes.push(`Showing the first ${lines.length} rows; ${cut} more are not shown. Collapse levels or filter to see them.`);
  if (settings.grandTotal && hasTotals) {
    lines.push({ kind: 'grand', level: 0, label: 'Total', key: '\u0003grand', expandable: false, expanded: false, point: null, cells: cellsFor(null, true, false) });
  }
  if (result.truncated) notes.push('Only the first rows of the result are shown (row limit). Totals cover every row.');
  if (result.totals?.some((t) => t.truncated)) notes.push('Some subtotals reached the row limit and are incomplete.');

  return { headers: headers(columns, rowIdx, colIdx, values, leaves, totalColumn), lines, parentKeys, levels, notes };
}

function headers(
  columns: readonly ResultColumn[],
  rowIdx: readonly number[],
  colIdx: readonly number[],
  values: readonly number[],
  leaves: readonly CellValue[][],
  totalColumn: boolean,
): MatrixHeader[][] {
  const m = values.length;
  const pivoted = colIdx.length > 0;
  const measureRow = !pivoted || m > 1;
  const depth = colIdx.length + (measureRow ? 1 : 0);
  const corner: MatrixHeader = {
    label: rowIdx.map((i) => columns[i].label).join(' / '),
    colspan: 1,
    rowspan: Math.max(1, depth),
    kind: 'corner',
    sortBy: ROW_HEADER,
    numeric: false,
  };
  const out: MatrixHeader[][] = [];
  const measureHeaders = (sortable: boolean) =>
    values.map((i) => ({ label: columns[i].label, colspan: 1, rowspan: 1, kind: 'measure' as const, sortBy: sortable ? columns[i].name : null, numeric: true }));
  if (!pivoted) return [[corner, ...measureHeaders(true)]];
  for (let level = 0; level < colIdx.length; level++) {
    const row: MatrixHeader[] = level === 0 ? [corner] : [];
    let start = 0;
    while (start < leaves.length) {
      let end = start + 1;
      const same = (a: CellValue[], b: CellValue[]) => a.slice(0, level + 1).every((v, i) => keyPart(v) === keyPart(b[i]));
      while (end < leaves.length && same(leaves[start], leaves[end])) end++;
      const value = leaves[start][level];
      const single = level === colIdx.length - 1 && !measureRow;
      row.push({
        label: categoryLabel(value, columns[colIdx[level]]),
        colspan: (end - start) * m,
        rowspan: 1,
        kind: 'column',
        sortBy: null,
        numeric: single,
      });
      start = end;
    }
    if (level === 0 && totalColumn) {
      row.push({ label: 'Total', colspan: m, rowspan: colIdx.length, kind: 'total', sortBy: m === 1 ? columns[values[0]].name : null, numeric: m === 1 });
    }
    out.push(row);
  }
  if (measureRow) {
    const row: MatrixHeader[] = [];
    for (let l = 0; l < leaves.length; l++) row.push(...measureHeaders(false));
    if (totalColumn) row.push(...measureHeaders(true));
    out.push(row);
  }
  return out;
}
