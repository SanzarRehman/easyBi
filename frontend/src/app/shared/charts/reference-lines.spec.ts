import { QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { resolveWells } from '../query/query-builder';
import { ReferenceLine, newReferenceLine, normalizeReferenceLines } from './analytics-options';
import { ChartInput, buildChartOption } from './chart-options';
import { niceDown, niceUp } from './nice-number';
import { REFERENCE_GREY, applyReferenceLines, percentile, resolveReferenceLines, statistic } from './reference-lines';
import { VisualOptions, defaultOptions } from './visual-options';

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name.toUpperCase(), role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}
const region = col('region');
const amount = col('amount__sum', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER', label: 'Sum of Amount' });
const count = col('row_count', { role: 'MEASURE', field: null, aggregation: 'COUNT', dataType: 'NUMBER', format: 'NUMBER', label: 'Row count' });
const RESULT: Pick<QueryResult, 'columns' | 'rows'> = {
  columns: [region, amount, count],
  rows: [
    ['N', 10, 1],
    ['S', 20, 2],
    ['E', 30, 3],
    ['W', 40, 10],
  ],
};

function line(patch: Partial<ReferenceLine>): ReferenceLine {
  return { ...newReferenceLine(patch.kind ?? 'constant'), ...patch };
}

function input(type: VisualType, lines: ReferenceLine[], result = RESULT, patch: Partial<VisualOptions> = {}): ChartInput {
  return { type, options: { ...defaultOptions(), ...patch, referenceLines: { v: 1, lines } }, result, palette: [] };
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOption = Record<string, any>;

describe('reference lines', () => {
  it('computes percentiles and statistics like a spreadsheet', () => {
    expect(percentile([1, 2, 3, 4], 50)).toBe(2.5);
    expect(percentile([4, 1, 3, 2], 90)).toBeCloseTo(3.7, 9);
    expect(percentile([7], 25)).toBe(7);
    expect(percentile([], 50)).toBeNull();
    const values = [10, 20, 30, 40];
    expect(statistic({ kind: 'average', percentile: null }, values)).toBe(25);
    expect(statistic({ kind: 'median', percentile: null }, values)).toBe(25);
    expect(statistic({ kind: 'min', percentile: null }, values)).toBe(10);
    expect(statistic({ kind: 'max', percentile: null }, values)).toBe(40);
    expect(statistic({ kind: 'percentile', percentile: 75 }, values)).toBe(32.5);
    expect(statistic({ kind: 'percentile', percentile: null }, values)).toBe(37);
    expect(statistic({ kind: 'constant', percentile: null }, values)).toBeNull();
    expect(statistic({ kind: 'average', percentile: null }, [])).toBeNull();
  });

  it('resolves constants, statistics of the chosen measure and bands, with default labels', () => {
    const i = input('COMBO', [
      line({ kind: 'constant', value: 35 }),
      line({ kind: 'average' }),
      line({ kind: 'max', measure: 'row_count', label: 'Peak' }),
      line({ kind: 'band', from: 50, to: 30 }),
      line({ kind: 'band', from: null, to: 3 }),
      line({ kind: 'median', measure: 'gone' }),
    ], RESULT, { wells: { category: [{ field: 'region' }], series: [], values: [{ field: 'amount', aggregation: 'SUM' }], lineValues: [{ field: null, aggregation: 'COUNT' }] } });
    const wells = resolveWells('COMBO', i.options.wells, i.result);
    const r = resolveReferenceLines(i, wells);
    expect(r.map((x) => [x.value, x.to, x.text, x.seriesIndex])).toEqual([
      [35, null, '35', 0],
      [25, null, 'Average: 25', 0],
      [10, null, 'Peak', 1],
      [30, 50, '30 – 50', 0],
      [25, null, 'Median: 25', 0], // an unknown measure falls back to the first
    ]);
  });

  it('skips masked measures, other visuals and charts without measures', () => {
    const masked = { ...RESULT, columns: [region, { ...amount, masked: true }, count] };
    const i = input('COLUMN', [line({ kind: 'average' }), line({ kind: 'constant', value: 1 })], masked);
    expect(resolveReferenceLines(i, resolveWells('COLUMN', null, masked)).map((x) => x.text)).toEqual(['1']);
    const pie = input('PIE', [line({ kind: 'constant', value: 1 })]);
    expect(resolveReferenceLines(pie, resolveWells('PIE', null, RESULT))).toEqual([]);
    const none = { columns: [region], rows: [['N']] } as Pick<QueryResult, 'columns' | 'rows'>;
    expect(resolveReferenceLines(input('COLUMN', [line({ kind: 'constant', value: 1 })], none), resolveWells('COLUMN', null, none))).toEqual([]);
  });

  it('draws lines as markLine and bands as markArea on the value axis', () => {
    const option = buildChartOption(
      input('COLUMN', [line({ kind: 'average', color: '#ff0000', style: 'solid' }), line({ kind: 'band', from: 5, to: 15, label: 'Target' })]),
    ) as AnyOption;
    const s = option['series'][0];
    expect(s.markLine.data).toEqual([jasmine.objectContaining({ yAxis: 25, name: 'Average: 25', lineStyle: { color: '#ff0000', type: 'solid', width: 1.5 } })]);
    expect(s.markLine.silent).toBeTrue();
    expect(s.markArea.data[0][0]).toEqual(jasmine.objectContaining({ yAxis: 5, name: 'Target', itemStyle: { color: REFERENCE_GREY, opacity: 0.14 } }));
    expect(s.markArea.data[0][1]).toEqual({ yAxis: 15 });
    expect(option['series'][1].markLine).toBeUndefined();
  });

  it('draws against the x axis on horizontal bars and for scatter lines on X', () => {
    const bar = buildChartOption(input('BAR', [line({ kind: 'constant', value: 12 })])) as AnyOption;
    expect(bar['series'][0].markLine.data[0].xAxis).toBe(12);
    const scatterResult = { columns: [region, amount, count], rows: RESULT.rows };
    const scatter = input('SCATTER', [line({ kind: 'constant', value: 3, axis: 'x' }), line({ kind: 'average' }), line({ kind: 'average', measure: 'amount__sum' })], scatterResult);
    const wells = resolveWells('SCATTER', null, scatterResult);
    const resolved = resolveReferenceLines(scatter, wells);
    expect(resolved.map((r) => [r.vertical, r.value])).toEqual([
      [true, 3],
      [false, 4], // the Y measure (row count) by default
      [true, 25], // the X measure: a vertical line
    ]);
    const option = applyReferenceLines(buildChartOption({ ...scatter, options: { ...scatter.options, referenceLines: undefined } })!, scatter, wells) as AnyOption;
    expect(option['series'][0].markLine.data.map((d: AnyOption) => ('xAxis' in d ? 'x' : 'y'))).toEqual(['x', 'y', 'x']);
  });

  it('stretches the value axis only when a line lies outside the data', () => {
    const inside = buildChartOption(input('COLUMN', [line({ kind: 'constant', value: 30 })])) as AnyOption;
    expect(inside['yAxis'].max).toBeUndefined();
    const above = buildChartOption(input('COLUMN', [line({ kind: 'constant', value: 130 })])) as AnyOption;
    expect(above['yAxis'].max({ max: 40 })).toBe(200);
    const below = buildChartOption(input('LINE', [line({ kind: 'band', from: -12, to: 0 })])) as AnyOption;
    expect(below['yAxis'].min({ min: 0 })).toBe(-20);
    const stacked = buildChartOption(input('STACKED_BAR', [line({ kind: 'constant', value: 55 })])) as AnyOption;
    expect(stacked['xAxis'].max).toBeDefined();
  });

  it('leaves options without lines unchanged and rounds bounds nicely', () => {
    const plain = input('COLUMN', []);
    const option = buildChartOption(plain)!;
    expect(applyReferenceLines(option, plain, resolveWells('COLUMN', null, RESULT))).toBe(option);
    expect(niceUp(130)).toBe(200);
    expect(niceUp(0.42)).toBeCloseTo(0.5, 12);
    expect(niceUp(-130)).toBe(-100);
    expect(niceDown(-12)).toBe(-20);
    expect(niceDown(7)).toBe(5);
    expect(niceUp(0)).toBe(0);
  });

  it('normalises stored lines (unknown kinds dropped, values clamped)', () => {
    const n = normalizeReferenceLines({ lines: [{ kind: 'percentile', percentile: 140, style: 'dotted', color: '#ABC', label: '  ' }, { kind: 'bogus' }, 'x'] });
    expect(n!.lines.length).toBe(1);
    expect(n!.lines[0]).toEqual(jasmine.objectContaining({ kind: 'percentile', percentile: 99, style: 'dotted', color: '#aabbcc', label: null, axis: 'value' }));
    expect(normalizeReferenceLines({ lines: [] })).toBeNull();
    expect(normalizeReferenceLines(null)).toBeNull();
  });
});
