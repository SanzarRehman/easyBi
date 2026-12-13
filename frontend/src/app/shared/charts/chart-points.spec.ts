import type { EChartsOption } from 'echarts';
import { QueryDefinition, QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { buildChartOption } from './chart-options';
import {
  ChartPoint,
  DIMMED_OPACITY,
  cellPoint,
  chartPoints,
  filterablePoint,
  highlightOption,
  isSelected,
  pointFilters,
  pointKey,
  pointLabel,
  rowPoint,
  sameKey,
} from './chart-points';
import { defaultOptions } from './visual-options';

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name.toUpperCase(), role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}
const month = col('created__month', { field: 'created', timeGrain: 'MONTH', dataType: 'DATE', label: 'Created (Month)' });
const region = col('region', { label: 'Region' });
const amount = col('amount__sum', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER' });
const amount2 = col('amount__avg', { role: 'MEASURE', field: 'amount', aggregation: 'AVG', dataType: 'NUMBER', format: 'NUMBER' });

function result(columns: ResultColumn[], rows: QueryResult['rows']): Pick<QueryResult, 'columns' | 'rows'> {
  return { columns, rows };
}

function input(type: VisualType, r: Pick<QueryResult, 'columns' | 'rows'>) {
  return { type, options: defaultOptions(), result: r, palette: [] };
}

const byMonthRegion = result(
  [month, region, amount],
  [
    ['2026-01-01', 'N', 10],
    ['2026-01-01', 'S', 5],
    ['2026-02-01', 'N', 7],
  ],
);

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOption = Record<string, any>;

describe('chart points', () => {
  it('maps bars of a legend chart to category and legend value', () => {
    const points = chartPoints(input('STACKED_BAR', byMonthRegion));
    expect(points.length).toBe(2); // series N, S
    expect(points[0][1]!.values.map((v) => v.value)).toEqual(['2026-02-01', 'N']);
    expect(points[1][0]!.label).toBe('Jan 2026 · S');
    expect(pointKey(points[1][0]!)).toEqual({ created__month: '2026-01-01', region: 'S' });
  });

  it('maps measure series to the category only', () => {
    const r = result([region, amount, amount2], [['N', 1, 2], ['S', 3, 4]]);
    const points = chartPoints(input('COLUMN', r));
    expect(points.length).toBe(2);
    expect(pointKey(points[1][1]!)).toEqual({ region: 'S' });
    expect(chartPoints(input('LINE', result([amount], [[5]])))[0][0]).toBeNull();
  });

  it('gives no point for folded "Other" series and slices', () => {
    const rows = Array.from({ length: 10 }, (_, i) => ['2026-01-01', `R${i}`, 10 - i]);
    const series = chartPoints(input('COLUMN', result([month, region, amount], rows)));
    expect(series.length).toBe(8);
    expect(series[7][0]).toBeNull();
    expect(series[0][0]!.values[1].value).toBe('R0');
    const pie = chartPoints(input('PIE', result([region, amount], rows.map((r) => [r[1], r[2]]))));
    expect(pie[0].length).toBe(8);
    expect(pie[0][0]!.label).toBe('R0');
    expect(pie[0][7]).toBeNull();
  });

  it('maps pie slices and scatter points back to their values', () => {
    const pie = chartPoints(input('DONUT', result([region, amount], [['N', 1], ['S', 2], ['N', 3]])));
    expect(pie[0].map((p) => p!.label)).toEqual(['N', 'S']);
    expect(chartPoints(input('PIE', result([amount], [[1]])))[0][0]).toBeNull();
    const detail = col('product', { label: 'Product' });
    const scatter = chartPoints(input('SCATTER', result([detail, region, amount, amount2], [['p1', 'N', 1, 2], ['p2', 'S', 3, 4], ['p3', 'N', 5, 6]])));
    expect(scatter.length).toBe(2);
    expect(pointKey(scatter[0][1]!)).toEqual({ product: 'p3', region: 'N' });
    expect(chartPoints(input('SCATTER', result([amount, amount2], [[1, 2]])))[0][0]).toBeNull();
  });

  it('has no chart points for tables and KPIs, but rows and dimension cells', () => {
    expect(chartPoints(input('TABLE', byMonthRegion))).toEqual([]);
    expect(chartPoints(input('KPI', byMonthRegion))).toEqual([]);
    expect(pointKey(rowPoint(byMonthRegion, 1)!)).toEqual({ created__month: '2026-01-01', region: 'S' });
    expect(rowPoint(byMonthRegion, 9)).toBeNull();
    expect(pointKey(cellPoint(byMonthRegion, 2, 1)!)).toEqual({ region: 'N' });
    expect(cellPoint(byMonthRegion, 2, 2)).toBeNull();
    expect(cellPoint(byMonthRegion, 9, 0)).toBeNull();
  });

  it('compares and matches point keys', () => {
    expect(sameKey({ a: 1 }, { a: '1' })).toBeTrue();
    expect(sameKey({ a: null }, { a: null })).toBeTrue();
    expect(sameKey({ a: null }, { a: 'x' })).toBeFalse();
    expect(sameKey({ a: 1 }, { a: 1, b: 2 })).toBeFalse();
    expect(sameKey({ a: 1 }, { b: 1 })).toBeFalse();
    expect(isSelected({ a: 1 }, [])).toBeTrue();
    expect(isSelected({ a: 1, b: 2 }, [{ a: 1 }])).toBeTrue();
    expect(isSelected({ a: 1, b: 2 }, [{ a: 1, b: 3 }])).toBeFalse();
    expect(isSelected({ a: 1 }, [{ c: 1 }])).toBeFalse();
    expect(isSelected({ a: 2 }, [{ a: 1 }, { a: 2 }])).toBeTrue();
  });

  it('builds filters: ranges for time grains, IN for values, IS_NULL for blanks', () => {
    const points = chartPoints(input('STACKED_BAR', byMonthRegion));
    expect(pointFilters([...points[0][0]!.values, ...points[0][1]!.values])).toEqual([
      { field: 'created', operator: 'GTE', values: ['2026-01-01'] },
      { field: 'created', operator: 'LT', values: ['2026-03-01'] },
      { field: 'region', operator: 'IN', values: ['N'] },
    ]);
    expect(pointFilters([{ column: region, value: null }])).toEqual([{ field: 'region', operator: 'IS_NULL', values: [] }]);
    expect(pointFilters([{ column: region, value: null }, { column: region, value: 'S' }])).toEqual([{ field: 'region', operator: 'IN', values: ['S'] }]);
    expect(pointFilters([{ column: col('flag', { dataType: 'BOOLEAN' }), value: true }])).toEqual([{ field: 'flag', operator: 'IN', values: [true] }]);
    expect(pointFilters([{ column: col('x', { field: null }), value: 'a' }])).toEqual([]);
    const masked = col('created__month', { field: 'created', timeGrain: 'MONTH', masked: true });
    expect(pointFilters([{ column: masked, value: '••••' }])).toEqual([{ field: 'created', operator: 'IN', values: ['••••'] }]);
    const notDate = col('created__month', { field: 'created', timeGrain: 'MONTH' });
    expect(pointFilters([{ column: notDate, value: 'Others' }])).toEqual([{ field: 'created', operator: 'IN', values: ['Others'] }]);
  });

  it('drops values that cannot be filtered on', () => {
    const q = (patch: Partial<QueryDefinition>): QueryDefinition => ({ datasetId: 1, dimensions: [], measures: [], filters: [], sort: [], ...patch });
    const formula = col('band', { field: 'band' });
    const p: ChartPoint = { values: [{ column: region, value: 'N' }, { column: formula, value: 'High' }], label: 'N · High' };
    const kept = filterablePoint(p, q({ calculatedFields: [{ name: 'band', expression: 'IF(1, "a", "b")' }] }))!;
    expect(kept.values.length).toBe(1);
    expect(kept.label).toBe('N');
    expect(filterablePoint(p, null)).toBe(p);
    expect(filterablePoint(null, null)).toBeNull();
    const others: ChartPoint = { values: [{ column: region, value: 'Others' }], label: 'Others' };
    expect(filterablePoint(others, q({ topN: { field: 'amount', n: 3, others: true } }))).toBeNull();
    expect(filterablePoint(others, q({ topN: { field: 'amount', n: 3 } }))).toBe(others);
    expect(filterablePoint({ values: [{ column: col('x', { field: null }), value: 1 }], label: '1' }, null)).toBeNull();
    expect(pointLabel([{ column: month, value: '2026-03-01' }, { column: region, value: null }])).toBe('Mar 2026 · (Blank)');
  });

  it('fades the marks that are not selected', () => {
    const chart = input('STACKED_BAR', byMonthRegion);
    const option = buildChartOption(chart) as EChartsOption;
    const points = chartPoints(chart);
    expect(highlightOption(option, points, [])).toBe(option);
    const lit = highlightOption(option, points, [{ region: 'N' }]) as AnyOption;
    expect(lit['series'][0].data).toEqual([10, 7]);
    expect(lit['series'][1].data[0]).toEqual({ value: 5, itemStyle: { opacity: DIMMED_OPACITY } });
    expect(lit['series'][1].data[1]).toBeNull();

    const pieInput = input('PIE', result([region, amount], [['N', 1], ['S', 2]]));
    const pie = highlightOption(buildChartOption(pieInput) as EChartsOption, chartPoints(pieInput), [{ region: 'S' }]) as AnyOption;
    expect(pie['series'][0].data[0].itemStyle.opacity).toBe(DIMMED_OPACITY);
    expect(pie['series'][0].data[1].itemStyle?.opacity).toBeUndefined();

    const lineInput = input('LINE', result([month, amount], [['2026-01-01', 1], ['2026-02-01', 2]]));
    const line = highlightOption(buildChartOption(lineInput) as EChartsOption, chartPoints(lineInput), [{ created__month: '2026-02-01' }]) as AnyOption;
    expect(line['series'][0].showSymbol).toBeTrue();
    expect(line['series'][0].data[0]).toEqual({ value: ['2026-01-01', 1], itemStyle: { opacity: DIMMED_OPACITY } });
    expect(line['series'][0].data[1]).toEqual(['2026-02-01', 2]);
    expect(highlightOption({ title: {} }, [], [{ a: 1 }])).toEqual({ title: {} });
  });
});
