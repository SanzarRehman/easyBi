import { adaptWells, defaultOptions, matrixSettings, missingWells, normalizeOptions, tableSettings, VISUAL_LABELS, WELL_SPECS } from './visual-options';

describe('visual options: matrix, table totals and conditional formatting', () => {
  it('offers Rows, Columns and Values for a matrix', () => {
    expect(WELL_SPECS.MATRIX.map((s) => [s.id, s.label, s.max])).toEqual([
      ['category', 'Rows', 5],
      ['series', 'Columns', 3],
      ['values', 'Values', 10],
    ]);
    expect(VISUAL_LABELS.MATRIX).toBe('Matrix');
    expect(missingWells('MATRIX', { category: [], series: [], values: [{ field: 'a' }], lineValues: [] })).toBe('Add a field to Rows');
    expect(missingWells('MATRIX', { category: [{ field: 'r' }], series: [], values: [{ field: 'a' }], lineValues: [] })).toBeNull();
  });

  it('keeps every value when a legend becomes the matrix columns', () => {
    const wells = { category: [{ field: 'region' }], series: [{ field: 'year' }], values: [{ field: 'a' }, { field: 'b' }], lineValues: [{ field: 'c' }] };
    const matrix = adaptWells(wells, 'MATRIX');
    expect(matrix.category).toEqual([{ field: 'region' }]);
    expect(matrix.series).toEqual([{ field: 'year' }]);
    expect(matrix.values.map((v) => v.field)).toEqual(['a', 'b', 'c']);
    expect(adaptWells(matrix, 'COLUMN').values.length).toBe(1);
    expect(adaptWells(matrix, 'TABLE').category.map((c) => c.field)).toEqual(['region', 'year']);
  });

  it('keeps the optional groups only when stored, with defaults filled in', () => {
    const plain = normalizeOptions({ v: 1 });
    expect('matrix' in plain).toBeFalse();
    expect('table' in plain).toBeFalse();
    expect('conditionalFormatting' in plain).toBeFalse();
    expect(plain).toEqual(defaultOptions());
    const full = normalizeOptions({
      matrix: { rowSubtotals: false, grandTotal: 'yes' },
      table: { totals: true },
      conditionalFormatting: { v: 1, items: [{ measure: 'a', kind: 'bars' }] },
    });
    expect(full.matrix).toEqual({ rowSubtotals: false, columnTotals: true, grandTotal: true });
    expect(full.table).toEqual({ totals: true });
    expect(full.conditionalFormatting!.items.length).toBe(1);
    expect(normalizeOptions({ conditionalFormatting: { items: [] } }).conditionalFormatting).toBeUndefined();
    expect(normalizeOptions({ table: 'x' }).table).toEqual({ totals: false });
  });

  it('reads the settings with defaults', () => {
    expect(matrixSettings({})).toEqual({ rowSubtotals: true, columnTotals: true, grandTotal: true });
    expect(matrixSettings({ matrix: { rowSubtotals: false, columnTotals: false, grandTotal: false } }).grandTotal).toBeFalse();
    expect(tableSettings({})).toEqual({ totals: false });
  });
});
