import { QueryResult, ResultColumn } from '@core/api/models';
import {
  MAX_SERIES,
  OTHER,
  axisTooltip,
  buildChartOption,
  cartesianOption,
  categoryLabel,
  escapeHtml,
  foldSeries,
  kpiModel,
  pieOption,
  pivot,
  scatterOption,
  seriesColor,
  seriesNames,
  tableModel,
} from './chart-options';
import { defaultOptions, emptyWells, VisualOptions } from './visual-options';

const PALETTE = ['#c1', '#c2', '#c3', '#c4', '#c5', '#c6', '#c7', '#c8'];

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name.toUpperCase(), role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}
const month = col('created__month', { field: 'created', timeGrain: 'MONTH', dataType: 'DATE', label: 'Created (Month)' });
const region = col('region');
const amount = col('amount__sum', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER', label: 'Sum of Amount' });
const count = col('row_count', { role: 'MEASURE', field: null, aggregation: 'COUNT', dataType: 'NUMBER', format: 'NUMBER', label: 'Row Count' });

function result(columns: ResultColumn[], rows: QueryResult['rows']): Pick<QueryResult, 'columns' | 'rows'> {
  return { columns, rows };
}

function opts(patch: Partial<VisualOptions> = {}): VisualOptions {
  return { ...defaultOptions(), ...patch };
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOption = Record<string, any>;

describe('chart option builders', () => {
  const byMonthRegion = result(
    [month, region, amount],
    [
      ['2026-01-01', 'N', 10],
      ['2026-01-01', 'S', 5],
      ['2026-02-01', 'N', 7],
      ['2026-02-01', 'N', 3],
    ],
  );

  it('labels categories (dates by grain, blanks, booleans)', () => {
    expect(categoryLabel('2026-01-01', month)).toBe('Jan 2026');
    expect(categoryLabel(null, region)).toBe('(Blank)');
    expect(categoryLabel(true, col('b', { dataType: 'BOOLEAN' }))).toBe('Yes');
    expect(categoryLabel('x', null)).toBe('x');
    // A top N "Others" row turns the date column into text; its dates still read as dates.
    const others = col('created__month', { dataType: 'TEXT', timeGrain: 'MONTH' });
    expect(categoryLabel('2026-01-01', others)).toBe('Jan 2026');
    expect(categoryLabel('Others', others)).toBe('Others');
  });

  it('formats each tooltip line by its own column (percent of total as %)', () => {
    const share = col('amount__sum__percent_of_total', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER', format: 'PERCENT', label: 'Sum of Amount (% of total)' });
    const r = result([region, amount, share], [
      ['N', 2500, 0.25],
      ['S', 7500, 0.75],
    ]);
    const o = cartesianOption({ type: 'COLUMN', options: opts(), result: r, palette: PALETTE }, { category: [0], series: [], values: [1, 2], lineValues: [] }) as AnyOption;
    const tip: string = o['tooltip'].formatter([
      { seriesIndex: 0, seriesName: 'Sum of Amount', value: 2500, axisValueLabel: 'N' },
      { seriesIndex: 1, seriesName: 'Share', value: 0.25, axisValueLabel: 'N' },
    ]);
    expect(tip).toBe('<strong>N</strong><br>Sum of Amount: <strong>2,500</strong><br>Share: <strong>25%</strong>');
    expect(axisTooltip({ seriesName: 'One', value: 1 }, () => (v) => `#${v}`)).toBe('<strong></strong><br>One: <strong>#1</strong>');
  });

  describe('pivot', () => {
    it('splits one measure by the legend field and sums repeated pairs', () => {
      const p = pivot(byMonthRegion, { category: [0], series: [1], values: [2], lineValues: [] });
      expect(p.categories).toEqual(['2026-01-01', '2026-02-01']);
      expect(p.series.map((s) => [s.name, s.values])).toEqual([
        ['N', [10, 10]],
        ['S', [5, null]],
      ]);
    });

    it('makes one series per measure without a legend', () => {
      const r = result([region, amount, count], [
        ['N', 10, 2],
        ['S', null, 1],
      ]);
      const p = pivot(r, { category: [0], series: [], values: [1], lineValues: [2] });
      expect(p.series.map((s) => [s.name, s.values, s.line])).toEqual([
        ['Sum of Amount', [10, null], false],
        ['Row Count', [2, 1], true],
      ]);
    });

    it('handles a chart without a category (one bar per measure)', () => {
      const p = pivot(result([amount], [[42]]), { category: [], series: [], values: [0], lineValues: [] });
      expect(p.categories).toEqual(['']);
      expect(p.series[0].values).toEqual([42]);
    });
  });

  it('folds series past the palette into Other', () => {
    const series = Array.from({ length: 10 }, (_, i) => ({ key: `s${i}`, name: `s${i}`, column: amount, values: [i, i], line: false }));
    const folded = foldSeries(series);
    expect(folded.length).toBe(MAX_SERIES);
    expect(folded[folded.length - 1].name).toBe(OTHER);
    expect(folded[folded.length - 1].values).toEqual([3, 3]); // s0 + s1 + s2
    expect(foldSeries(series.slice(0, 3))).toEqual(series.slice(0, 3));
  });

  it('uses chosen series colours from the palette, else palette order', () => {
    const o = opts({ seriesColors: { N: 5 } });
    expect(seriesColor('N', 0, o, PALETTE)).toBe('#c6');
    expect(seriesColor('S', 1, o, PALETTE)).toBe('#c2');
    expect(seriesColor('S', 9, o, PALETTE)).toBe('#c2');
    expect(seriesColor('S', 0, o, [])).toBeUndefined();
  });

  describe('cartesian', () => {
    const wells = { category: [0], series: [1], values: [2], lineValues: [] };

    it('draws horizontal bars with the category on an inverted y axis', () => {
      const o = cartesianOption({ type: 'BAR', options: opts(), result: byMonthRegion, palette: PALETTE }, wells) as AnyOption;
      expect(o['yAxis'].type).toBe('category');
      expect(o['yAxis'].inverse).toBeTrue();
      expect(o['yAxis'].data).toEqual(['Jan 2026', 'Feb 2026']);
      expect(o['xAxis'].type).toBe('value');
      expect(o['series'].map((s: AnyOption) => s['type'])).toEqual(['bar', 'bar']);
      expect(o['legend'].show).toBeTrue();
    });

    it('stacks stacked bars and puts columns on the x axis', () => {
      const stacked = cartesianOption({ type: 'STACKED_BAR', options: opts(), result: byMonthRegion, palette: PALETTE }, wells) as AnyOption;
      expect(stacked['series'].every((s: AnyOption) => s['stack'] === 'total')).toBeTrue();
      const column = cartesianOption({ type: 'COLUMN', options: opts(), result: byMonthRegion, palette: PALETTE }, wells) as AnyOption;
      expect(column['xAxis'].type).toBe('category');
      expect(column['series'][0].stack).toBeUndefined();
    });

    it('uses a time axis for lines over dates, with [date, value] points', () => {
      const o = cartesianOption({ type: 'LINE', options: opts({ smooth: true }), result: byMonthRegion, palette: PALETTE }, wells) as AnyOption;
      expect(o['xAxis'].type).toBe('time');
      expect(o['series'][0].data).toEqual([
        ['2026-01-01', 10],
        ['2026-02-01', 10],
      ]);
      expect(o['series'][0].smooth).toBeTrue();
      expect(o['series'][0].type).toBe('line');
    });

    it('fills areas', () => {
      const o = cartesianOption({ type: 'AREA', options: opts(), result: byMonthRegion, palette: PALETTE }, wells) as AnyOption;
      expect(o['series'][0].areaStyle).toBeDefined();
    });

    it('draws combo lines on a second axis', () => {
      const r = result([region, amount, count], [['N', 10, 2]]);
      const o = cartesianOption({ type: 'COMBO', options: opts(), result: r, palette: PALETTE }, { category: [0], series: [], values: [1], lineValues: [2] }) as AnyOption;
      expect(o['yAxis'].length).toBe(2);
      expect(o['series'][0].type).toBe('bar');
      expect(o['series'][1].type).toBe('line');
      expect(o['series'][1].yAxisIndex).toBe(1);
    });

    it('applies data labels, axis titles, grid lines and legend position', () => {
      const o = cartesianOption(
        {
          type: 'COLUMN',
          options: opts({ dataLabels: true, axis: { xTitle: 'Month', yTitle: 'Amount', gridLines: false }, legend: { show: true, position: 'right' } }),
          result: byMonthRegion,
          palette: PALETTE,
        },
        wells,
      ) as AnyOption;
      expect(o['series'][0].label.show).toBeTrue();
      expect(o['series'][0].label.formatter({ value: 1234 })).toBe('1,234');
      expect(o['xAxis'].name).toBe('Month');
      expect(o['yAxis'].name).toBe('Amount');
      expect(o['yAxis'].splitLine.show).toBeFalse();
      expect(o['legend'].orient).toBe('vertical');
      expect(o['grid'].right).toBe(120);
      expect(o['tooltip'].formatter([{ seriesIndex: 0, seriesName: 'N<1>', marker: '●', value: 2500.5, axisValueLabel: 'Jan' }])).toBe(
        '<strong>Jan</strong><br>●N&lt;1&gt;: <strong>2,500.5</strong>',
      );
      expect(o['yAxis'].axisLabel.formatter(30000)).toBe('30K');
    });

    it('hides the legend for a single series', () => {
      const r = result([region, amount], [['N', 1]]);
      const o = cartesianOption({ type: 'COLUMN', options: opts(), result: r, palette: PALETTE }, { category: [0], series: [], values: [1], lineValues: [] }) as AnyOption;
      expect(o['legend'].show).toBeFalse();
    });
  });

  it('builds pies and donuts with Other past eight slices', () => {
    const rows = Array.from({ length: 10 }, (_, i) => [`r${i}`, 10 - i]);
    const r = result([region, amount], rows);
    const w = { category: [0], series: [], values: [1], lineValues: [] };
    const pie = pieOption({ type: 'PIE', options: opts({ dataLabels: true }), result: r, palette: PALETTE }, w) as AnyOption;
    const data = pie['series'][0].data;
    expect(data.length).toBe(MAX_SERIES);
    expect(data[7]).toEqual(jasmine.objectContaining({ name: OTHER, value: 3 + 2 + 1 }));
    expect(pie['series'][0].radius).toEqual([0, '70%']);
    expect(pie['series'][0].label.formatter({ name: 'r0', value: 10, percent: 18.2 })).toBe('r0: 10 (18.2%)');
    const donut = pieOption({ type: 'DONUT', options: opts(), result: r, palette: PALETTE }, w) as AnyOption;
    expect(donut['series'][0].radius).toEqual(['45%', '70%']);
  });

  it('builds scatter points of X and Y per detail value, split by legend', () => {
    const qty = col('qty__sum', { role: 'MEASURE', field: 'qty', aggregation: 'SUM', dataType: 'NUMBER', label: 'Qty' });
    const r = result([col('product'), region, amount, qty], [
      ['p1', 'N', 10, 1],
      ['p2', 'S', 20, 2],
    ]);
    const o = scatterOption({ type: 'SCATTER', options: opts(), result: r, palette: PALETTE }, { category: [0], series: [1], values: [2, 3], lineValues: [] }) as AnyOption;
    expect(o['series'].length).toBe(2);
    expect(o['series'][0].data).toEqual([[10, 1, 'p1']]);
    expect(o['xAxis'].name).toBe('Sum of Amount');
    const tip = o['tooltip'].formatter({ value: [10, 1, '<p1>'], seriesName: 'N' });
    expect(tip).toContain('&lt;p1&gt;');
    expect(tip).toContain('Qty: 1');
  });

  it('dispatches by type and returns null for HTML visuals', () => {
    const o = opts({ wells: { ...emptyWells(), category: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'SUM' }] } });
    const r = result([region, amount], [['N', 1]]);
    expect(buildChartOption({ type: 'TABLE', options: o, result: r, palette: PALETTE })).toBeNull();
    expect(buildChartOption({ type: 'KPI', options: o, result: r, palette: PALETTE })).toBeNull();
    expect((buildChartOption({ type: 'PIE', options: o, result: r, palette: PALETTE }) as AnyOption)['series'][0].type).toBe('pie');
    expect((buildChartOption({ type: 'SCATTER', options: o, result: r, palette: PALETTE }) as AnyOption)['series'][0].type).toBe('scatter');
    expect((buildChartOption({ type: 'COLUMN', options: o, result: r, palette: PALETTE }) as AnyOption)['series'][0].type).toBe('bar');
  });

  it('builds the KPI and table view models', () => {
    const o = opts({ numberFormat: { style: 'compact', decimals: null, currency: 'USD' } });
    expect(kpiModel(result([amount], [[1_500_000]]), o)).toEqual({ label: 'Sum of Amount', value: '1.5M', raw: 1_500_000, masked: false, color: null });
    expect(kpiModel(result([amount], []), o)!.value).toBe('—');
    expect(kpiModel(result([region], [['x']]), o)).toBeNull();
    const t = tableModel(result([month, amount], [['2026-01-01', 1234]]), defaultOptions());
    expect(t.columns.map((c) => c.numeric)).toEqual([false, true]);
    expect(t.rows).toEqual([['Jan 2026', '1,234']]);
  });

  it('lists series names for the colour picker', () => {
    const o = opts({ wells: { ...emptyWells(), category: [{ field: 'created', timeGrain: 'MONTH' }], series: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'SUM' }] } });
    expect(seriesNames('COLUMN', o, byMonthRegion).map((s) => s.name)).toEqual(['N', 'S']);
    expect(seriesNames('TABLE', o, byMonthRegion)).toEqual([]);
    const pieOpts = opts({ wells: { ...emptyWells(), category: [{ field: 'region' }], values: [{ field: 'amount', aggregation: 'SUM' }] } });
    expect(seriesNames('PIE', pieOpts, byMonthRegion).map((s) => s.name)).toEqual(['N', 'S']);
    expect(seriesNames('SCATTER', o, byMonthRegion).length).toBeGreaterThan(0);
  });

  it('escapes HTML', () => {
    expect(escapeHtml(`<a href="x">'&'</a>`)).toBe('&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;');
  });
});
