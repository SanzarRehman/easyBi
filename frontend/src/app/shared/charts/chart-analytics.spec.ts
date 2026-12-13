import { QueryResult, ResultColumn, VisualType } from '@core/api/models';
import { resolveWells } from '../query/query-builder';
import { ForecastSettings, defaultForecast, normalizeAnalytics, normalizeForecast } from './analytics-options';
import { FORECAST_ID, analyticsNotes, applyForecast, forecastBlocker, forecastPlan, regularSeries } from './chart-analytics';
import { ChartInput, buildChartOption } from './chart-options';
import { chartNotes } from './chart-notes';
import { chartPoints, highlightOption } from './chart-points';
import { VisualOptions, defaultOptions, normalizeOptions } from './visual-options';

function col(name: string, patch: Partial<ResultColumn> = {}): ResultColumn {
  return { name, label: name.toUpperCase(), role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: name, aggregation: null, timeGrain: null, ...patch };
}
const month = col('created__month', { field: 'created', timeGrain: 'MONTH', dataType: 'DATE', label: 'Created (Month)' });
const region = col('region');
const amount = col('amount__sum', { role: 'MEASURE', field: 'amount', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER', label: 'Sum of Amount' });

/** Months Jan 2025 – Dec 2026 with trend and a yearly season; March 2025 missing. */
function monthly(n = 24, skip = 2): Pick<QueryResult, 'columns' | 'rows'> {
  const rows: QueryResult['rows'] = [];
  for (let i = 0; i < n; i++) {
    if (i === skip) continue;
    const y = 2025 + Math.floor(i / 12);
    const m = String((i % 12) + 1).padStart(2, '0');
    rows.push([`${y}-${m}-01`, 100 + 2 * i + 10 * Math.sin((2 * Math.PI * i) / 12)]);
  }
  return { columns: [month, amount], rows };
}

function input(type: VisualType, result: Pick<QueryResult, 'columns' | 'rows'>, patch: Partial<VisualOptions> = {}): ChartInput {
  return { type, options: { ...defaultOptions(), ...patch }, result, palette: ['#c1', '#c2', '#c3'] };
}

function forecast(patch: Partial<ForecastSettings> = {}): ForecastSettings {
  return { ...defaultForecast(), ...patch };
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type AnyOption = Record<string, any>;

describe('chart analytics: trend and forecast', () => {
  it('builds a regular date series with missing periods as gaps', () => {
    const r = regularSeries(['2026-03-01', '2026-01-01', 'x', '2026-01-01'], [3, 1, 9, 2], 'MONTH')!;
    expect(r.dates).toEqual(['2026-01-01', '2026-02-01', '2026-03-01']);
    expect(r.values).toEqual([3, null, 3]);
    expect(regularSeries(['x'], [1], 'MONTH')).toBeNull();
  });

  it('forecasts a monthly line with a detected yearly season', () => {
    const plan = forecastPlan(input('LINE', monthly(), { forecast: forecast({ horizon: 3 }) }), resolveWells('LINE', null, monthly()))!;
    expect(plan.result.method).toBe('holt-winters');
    expect(plan.result.season).toBe(12);
    expect(plan.lastDate).toBe('2026-12-01');
    expect(plan.future).toEqual(['2027-01-01', '2027-02-01', '2027-03-01']);
    // Jan 2027 continues the pattern: about 100 + 2*24 + 10*sin(0).
    expect(plan.result.forecast[0]).toBeCloseTo(148, -1);
    const none = forecastPlan(input('LINE', monthly(), { forecast: forecast({ seasonality: 'none' }) }), resolveWells('LINE', null, monthly()))!;
    expect(none.result.method).toBe('holt');
    const fixed = forecastPlan(input('LINE', monthly(), { forecast: forecast({ seasonality: 'period', period: 6 }) }), resolveWells('LINE', null, monthly()))!;
    expect(fixed.result.season).toBe(6);
  });

  it('draws the forecast as a dashed line with a stacked band, legend "Forecast", never faded', () => {
    const i = input('AREA', monthly(), { forecast: forecast({ horizon: 2, confidence: 80 }) });
    const option = buildChartOption(i) as AnyOption;
    const series = option['series'];
    expect(series.length).toBe(4);
    const [, line, lower, band] = series;
    expect(line.id).toBe(FORECAST_ID);
    expect([line.name, lower.name, band.name]).toEqual(['Forecast', 'Forecast', 'Forecast']);
    expect(line.lineStyle.type).toBe('dashed');
    expect(line.data[0]).toEqual(['2026-12-01', jasmine.any(Number)]);
    expect(line.data.length).toBe(3);
    expect(lower.stack).toBe(band.stack);
    expect(band.stackStrategy).toBe('all');
    expect(band.areaStyle.opacity).toBeGreaterThan(0);
    expect(band.data[1][1]).toBeGreaterThan(0);
    expect(option['legend'].show).toBeTrue();
    const tip: string = option['tooltip'].formatter([{ seriesId: FORECAST_ID, dataIndex: 1, marker: '' }, { seriesId: 'eb-forecast-lower', dataIndex: 1 }]);
    expect(tip).toContain('Jan 2027');
    expect(tip).toContain('Forecast: <strong>');
    expect(tip).toContain('80% range');
    const actual: string = option['tooltip'].formatter([{ seriesIndex: 0, seriesName: 'Sum of Amount', value: ['2026-12-01', 5], axisValueLabel: 'Dec 2026' }, { seriesId: FORECAST_ID, dataIndex: 0 }]);
    expect(actual).not.toContain('Forecast');
    const points = chartPoints(i);
    const faded = highlightOption(option, points, [{ created__month: '2026-01-01' }]) as AnyOption;
    expect(faded['series'][1]).toBe(series[1]);
    expect(faded['series'][0].data.some((d: AnyOption) => d?.['itemStyle']?.opacity)).toBeTrue();
  });

  it('explains when a forecast cannot be drawn and when it fell back', () => {
    const noGrain = { columns: [col('created', { dataType: 'DATE' }), amount], rows: [['2026-01-01', 1]] };
    expect(forecastBlocker(input('LINE', noGrain), resolveWells('LINE', null, noGrain))).toContain('grouped by day');
    expect(forecastBlocker(input('COLUMN', monthly()), resolveWells('COLUMN', null, monthly()))).toContain('line and area');
    const notes = chartNotes(input('LINE', noGrain, { forecast: forecast() }));
    expect(notes[0]).toContain('A forecast needs a date');
    const few = monthly(3, 99);
    expect(chartNotes(input('LINE', few, { forecast: forecast() }))[0]).toContain('flat line');
    expect(analyticsNotes(input('LINE', monthly(), { forecast: forecast({ show: false }) }), resolveWells('LINE', null, monthly()))).toEqual([]);
    expect(chartNotes(input('LINE', monthly()))).toEqual([]);
    expect(chartNotes(input('TABLE', monthly()))).toEqual([]);
  });

  it('forecasts the chosen series of a legend chart, and nothing for masked values', () => {
    const rows: QueryResult['rows'] = [];
    ['N', 'S'].forEach((r, k) => [1, 2, 3, 4, 5, 6].forEach((m) => rows.push([`2026-0${m}-01`, r, k * 100 + m])));
    const r = { columns: [month, region, amount], rows };
    const plan = forecastPlan(input('LINE', r, { forecast: forecast({ series: 'S', horizon: 1 }) }), resolveWells('LINE', null, r))!;
    expect(plan.base.name).toBe('S');
    expect(plan.result.forecast[0]).toBeCloseTo(107, 6);
    const masked = { columns: [month, { ...amount, masked: true }], rows: [['2026-01-01', '***']] };
    expect(forecastPlan(input('LINE', masked, { forecast: forecast() }), resolveWells('LINE', null, masked))).toBeNull();
    const plain = input('LINE', monthly());
    const option = buildChartOption(plain)!;
    expect(applyForecast(option, plain, resolveWells('LINE', null, monthly()))).toBe(option);
  });

  it('adds a least-squares trend line per series', () => {
    const r = { columns: [region, amount], rows: [['a', 1], ['b', 3], ['c', 5]] };
    const column = buildChartOption(input('COLUMN', r, { trendLine: { show: true } })) as AnyOption;
    const trend = column['series'][1];
    expect(trend.name).toBe('Trend');
    expect(trend.data).toEqual([1, 3, 5]);
    expect(trend.lineStyle.type).toBe('dotted');
    const line = buildChartOption(input('LINE', monthly(24, 99), { trendLine: { show: true } })) as AnyOption;
    expect(line['series'][1].data[0][0]).toBe('2025-01-01');
    expect(line['series'][1].data[1][0]).toBe('2026-12-01');
    const twoSeries: QueryResult['rows'] = [
      ['2026-01-01T00:00:00', 'N', 1],
      ['2026-01-02T00:00:00', 'N', 2],
      ['2026-01-01T00:00:00', 'S', 4],
      ['2026-01-02T00:00:00', 'S', 2],
    ];
    const ts = { columns: [col('at', { dataType: 'TIMESTAMP' }), region, amount], rows: twoSeries };
    const raw = buildChartOption(input('LINE', ts, { trendLine: { show: true } })) as AnyOption;
    expect(raw['series'].slice(2).map((s: AnyOption) => s['name'])).toEqual(['N trend', 'S trend']);
    expect(raw['series'][2].data.length).toBe(2);
    const bar = buildChartOption(input('BAR', r, { trendLine: { show: true } })) as AnyOption;
    expect(bar['series'].length).toBe(1);
  });

  it('normalises stored analytics settings', () => {
    expect(normalizeForecast({ horizon: 500, confidence: 80, seasonality: 'period', period: 1, series: 'N' })).toEqual({
      v: 1,
      show: true,
      horizon: 60,
      confidence: 80,
      seasonality: 'period',
      period: 2,
      series: 'N',
    });
    expect(normalizeForecast('x')).toEqual(defaultForecast());
    expect(normalizeAnalytics({ trendLine: { show: 'yes' } })).toEqual({ trendLine: { show: false } });
    expect(normalizeAnalytics({})).toEqual({});
    const options = normalizeOptions({ forecast: { horizon: 3 }, referenceLines: { lines: [{ kind: 'max' }] }, trendLine: { show: true } });
    expect(options.forecast!.horizon).toBe(3);
    expect(options.referenceLines!.lines[0].kind).toBe('max');
    expect(options.trendLine).toEqual({ show: true });
    expect('forecast' in normalizeOptions({})).toBeFalse();
  });
});
