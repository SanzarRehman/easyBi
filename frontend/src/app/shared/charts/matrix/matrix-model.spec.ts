import { QueryResult } from '@core/api/models';
import { defaultOptions } from '../visual-options';
import { MAX_COLUMN_VALUES, MatrixInput, ROW_HEADER, buildMatrix, compareValues, matrixWells } from './matrix-model';
import { PIVOT_RESULT, TREE_RESULT, pivotOptions, treeOptions } from './testing/matrix-fixtures';

function build(patch: Partial<MatrixInput> = {}) {
  return buildMatrix({ result: PIVOT_RESULT, options: pivotOptions(), collapsed: new Set(), sort: null, ...patch });
}

const texts = (cells: { text: string }[]) => cells.map((c) => c.text);

describe('buildMatrix', () => {
  it('pivots the column dimension into headers with one column per value and measure, plus Total', () => {
    const m = build();
    expect(m.headers.length).toBe(2);
    const [top, measures] = m.headers;
    expect(top.map((h) => [h.label, h.colspan, h.rowspan, h.kind])).toEqual([
      ['Region', 1, 2, 'corner'],
      ['2023', 2, 1, 'column'],
      ['2024', 2, 1, 'column'],
      ['Total', 2, 1, 'total'],
    ]);
    expect(measures.map((h) => h.label)).toEqual(['Average of Amount', 'Distinct customers', 'Average of Amount', 'Distinct customers', 'Average of Amount', 'Distinct customers']);
    // Only the Total column's measures (and the row header) sort.
    expect(measures.map((h) => h.sortBy)).toEqual([null, null, null, null, 'amount__avg', 'customer__count_distinct']);
    expect(top[0].sortBy).toBe(ROW_HEADER);
  });

  it('takes every subtotal and total from the server, never summing cells', () => {
    const m = build();
    expect(m.lines.map((l) => [l.kind, l.label])).toEqual([
      ['node', 'North'],
      ['node', 'South'],
      ['grand', 'Total'],
    ]);
    expect(texts(m.lines[0].cells)).toEqual(['10', '2', '20', '3', '15', '4']);
    expect(texts(m.lines[1].cells)).toEqual(['', '', '40', '1', '40', '1']);
    // 4 distinct customers overall, not 2 + 3 + 1; the average is the server's, not the mean of the cells.
    expect(texts(m.lines[2].cells)).toEqual(['10', '2', '26.5', '4', '25', '4']);
    expect(m.lines[0].cells.map((c) => c.total)).toEqual([false, false, false, false, true, true]);
    expect(m.lines[2].cells.every((c) => c.total)).toBeTrue();
    expect(m.lines[0].cells[0].raw).toBe(10);
    expect(m.lines[0].cells[0].numeric).toBeTrue();
    expect(m.notes).toEqual([]);
  });

  it('makes row headers and cells points for cross-filtering', () => {
    const m = build();
    const north = m.lines[0];
    expect(north.point!.values.map((v) => [v.column.name, v.value])).toEqual([['region', 'North']]);
    expect(north.cells[2].point!.values.map((v) => v.value)).toEqual(['North', '2024-01-01']);
    expect(north.cells[2].point!.label).toBe('North · 2024');
    expect(north.cells[4].point!.values.map((v) => v.value)).toEqual(['North']);
    const grand = m.lines[2];
    expect(grand.point).toBeNull();
    expect(grand.cells[0].point!.values.map((v) => v.value)).toEqual(['2023-01-01']);
    expect(grand.cells[4].point).toBeNull();
  });

  it('switches the total column and the grand total off', () => {
    const m = build({ options: pivotOptions({ matrix: { rowSubtotals: true, columnTotals: false, grandTotal: false } }) });
    expect(m.headers[0].map((h) => h.label)).toEqual(['Region', '2023', '2024']);
    expect(m.lines.map((l) => l.kind)).toEqual(['node', 'node']);
    expect(m.lines[0].cells.length).toBe(4);
  });

  it('shows no totals when the server sent none (for example an AI preview)', () => {
    const m = build({ result: { ...PIVOT_RESULT, totals: undefined } });
    expect(m.lines.map((l) => l.kind)).toEqual(['node', 'node']);
    expect(m.headers[0].some((h) => h.kind === 'total')).toBeFalse();
  });

  it('expands and collapses a row hierarchy, with subtotals on the parent line', () => {
    const expanded = buildMatrix({ result: TREE_RESULT, options: treeOptions(), collapsed: new Set(), sort: null });
    expect(expanded.levels).toBe(2);
    expect(expanded.headers).toEqual([[jasmine.objectContaining({ label: 'Region / City', rowspan: 1 }), jasmine.objectContaining({ label: 'Sum of Amount', sortBy: 'amount__sum' })]]);
    expect(expanded.lines.map((l) => [l.label, l.level, l.expandable, l.expanded, l.cells[0].text])).toEqual([
      ['North', 0, true, true, '3'],
      ['Bree', 1, false, false, '1'],
      ['Archet', 1, false, false, '2'],
      ['South', 0, true, true, '5'],
      ['Crickhollow', 1, false, false, '5'],
      ['Total', 0, false, false, '8'],
    ]);
    expect(expanded.parentKeys.length).toBe(2);

    const north = expanded.lines[0].key;
    const collapsed = buildMatrix({ result: TREE_RESULT, options: treeOptions(), collapsed: new Set([north]), sort: null });
    expect(collapsed.lines.map((l) => [l.label, l.expanded, l.cells[0].text])).toEqual([
      ['North', false, '3'],
      ['South', true, '5'],
      ['Crickhollow', false, '5'],
      ['Total', false, '8'],
    ]);

    const noSubtotals = buildMatrix({
      result: TREE_RESULT,
      options: treeOptions({ matrix: { rowSubtotals: false, columnTotals: true, grandTotal: true } }),
      collapsed: new Set([north]),
      sort: null,
    });
    expect(noSubtotals.lines.map((l) => l.cells[0].text)).toEqual(['3', '', '5', '8']);
  });

  it('sorts each level by the row header or by a measure total, empty values last', () => {
    const byValue = buildMatrix({ result: TREE_RESULT, options: treeOptions(), collapsed: new Set(), sort: { by: 'amount__sum', direction: 'DESC' } });
    expect(byValue.lines.map((l) => l.label)).toEqual(['South', 'Crickhollow', 'North', 'Archet', 'Bree', 'Total']);
    const byName = buildMatrix({ result: TREE_RESULT, options: treeOptions(), collapsed: new Set(), sort: { by: ROW_HEADER, direction: 'ASC' } });
    expect(byName.lines.map((l) => l.label)).toEqual(['North', 'Archet', 'Bree', 'South', 'Crickhollow', 'Total']);
    const unknown = buildMatrix({ result: TREE_RESULT, options: treeOptions(), collapsed: new Set(), sort: { by: 'nope', direction: 'ASC' } });
    expect(unknown.lines.map((l) => l.label)).toEqual(['North', 'Bree', 'Archet', 'South', 'Crickhollow', 'Total']);
    const pivot = build({ sort: { by: 'customer__count_distinct', direction: 'ASC' } });
    expect(pivot.lines.map((l) => l.label)).toEqual(['South', 'North', 'Total']);
  });

  it('applies conditional formatting to values, not to totals', () => {
    const options = pivotOptions({
      conditionalFormatting: {
        v: 1,
        items: [{ measure: 'amount__avg', kind: 'scale', min: { type: 'auto', value: null }, mid: null, max: { type: 'auto', value: null }, colors: ['#ffffff', '#000000'] }],
        kpi: null,
      },
    });
    const m = build({ options });
    expect(m.lines[0].cells[0].format!.background).toBe('#ffffff');
    expect(m.lines[1].cells[2].format!.background).toBe('#000000');
    expect(m.lines[1].cells[2].format!.color).toBe('#ffffff');
    expect(m.lines[0].cells[1].format).toBeNull();
    expect(m.lines[0].cells[4].format).toBeNull();
    expect(m.lines[2].cells[0].format).toBeNull();
  });

  it('caps column values and lines, and says why', () => {
    const rows = Array.from({ length: MAX_COLUMN_VALUES + 5 }, (_, i) => ['North', `${2000 + i}-01-01`, i, 1]);
    const wide: QueryResult = { ...PIVOT_RESULT, rows, truncated: true, totals: [{ groupedBy: [], rows: [[null, null, 1, 1]], truncated: true }] };
    const m = build({ result: wide });
    expect(m.headers[0].filter((h) => h.kind === 'column').length).toBe(MAX_COLUMN_VALUES);
    expect(m.notes.length).toBe(3);
    expect(m.notes[0]).toContain(`first ${MAX_COLUMN_VALUES} of ${MAX_COLUMN_VALUES + 5}`);
    expect(m.notes[1]).toContain('row limit');
    expect(m.notes[2]).toContain('incomplete');

    const tall: QueryResult = {
      ...TREE_RESULT,
      rows: Array.from({ length: 20_005 }, (_, i) => ['R', `c${i}`, i]),
      totals: [],
    };
    const t = buildMatrix({ result: tall, options: treeOptions({ matrix: { rowSubtotals: true, columnTotals: true, grandTotal: false } }), collapsed: new Set(), sort: null });
    expect(t.lines.length).toBe(20_000);
    expect(t.notes[0]).toContain('6 more are not shown');
  });

  it('falls back to the result when the options have no wells: all dimensions but the last are rows', () => {
    expect(matrixWells(PIVOT_RESULT, defaultOptions())).toEqual({ rows: [0], cols: [1], values: [2, 3] });
    expect(matrixWells({ columns: [TREE_RESULT.columns[0], TREE_RESULT.columns[2]] }, defaultOptions())).toEqual({ rows: [0], cols: [], values: [1] });
    const m = buildMatrix({ result: PIVOT_RESULT, options: defaultOptions(), collapsed: new Set(), sort: null });
    expect(texts(m.lines[0].cells)).toEqual(['10', '2', '20', '3', '15', '4']);
  });

  it('labels empty values (Blank) and keeps them apart from text', () => {
    const result: QueryResult = { ...TREE_RESULT, rows: [[null, 'x', 1], ['\u0000', 'y', 2]], totals: [] };
    const m = buildMatrix({ result, options: treeOptions(), collapsed: new Set(), sort: null });
    expect(m.lines.filter((l) => l.kind === 'node' && l.level === 0).map((l) => l.label)).toEqual(['(Blank)', '\u0000']);
  });
});

describe('compareValues', () => {
  it('orders numbers, text with numbers and empty values last', () => {
    expect([3, 1, null, 2].sort(compareValues)).toEqual([1, 2, 3, null]);
    expect(['b10', 'b9', 'a'].sort(compareValues)).toEqual(['a', 'b9', 'b10']);
    expect(compareValues(null, undefined)).toBe(0);
    expect(compareValues('x', null)).toBeLessThan(0);
  });
});
