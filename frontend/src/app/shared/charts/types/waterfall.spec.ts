import { buildChartOption, seriesNames } from '../chart-options';
import { chartPoints } from '../chart-points';
import { TOTAL_LABEL, waterfallColors, waterfallModel, waterfallOption } from './waterfall';
import { AnyOption, PALETTE, chartInput, col, measure, result, wellsOf } from './testing/type-fixtures';

const step = col('step', { label: 'Step' });
const month = col('created__month', { field: 'created', dataType: 'DATE', timeGrain: 'MONTH', label: 'Month' });
const change = measure('change__sum', { label: 'Change' });
const STEPS = result(
  [step, change],
  [
    ['Start', 10],
    ['Costs', -15],
    ['Sales', 8],
    ['Costs', -1],
  ],
);

describe('waterfall visual', () => {
  it('computes running totals (repeats summed) and floats each step', () => {
    const i = chartInput('WATERFALL', STEPS);
    const m = waterfallModel(i.result, wellsOf(i));
    expect(m.steps.map((s) => [s.name, s.value, s.start, s.end])).toEqual([
      ['Start', 10, 0, 10],
      ['Costs', -16, 10, -6],
      ['Sales', 8, -6, 2],
    ]);
    expect(m.total).toBe(2);
    const o = waterfallOption(i, wellsOf(i)) as AnyOption;
    const [base, up, down, total] = o['series'];
    expect(o['series'].every((s: AnyOption) => s['stack'] === 'waterfall' && s['stackStrategy'] === 'all')).toBeTrue();
    expect(base.data).toEqual([0, -6, -6, 0]); // the lower end of each bar, crossing zero included
    expect(up.data).toEqual([10, null, 8, null]);
    expect(down.data).toEqual([null, 16, null, null]);
    expect(total.data).toEqual([null, null, null, 2]);
    expect(o['xAxis'].data).toEqual(['Start', 'Costs', 'Sales', TOTAL_LABEL]);
    expect(base.itemStyle.color).toBe('transparent');
    expect([up.itemStyle.color, down.itemStyle.color, total.itemStyle.color]).toEqual([PALETTE[5], PALETTE[7], PALETTE[0]]);
    expect(o['legend'].data).toEqual(['Increase', 'Decrease', 'Total']);
  });

  it('explains each step in the tooltip and labels changes with a sign', () => {
    const i = chartInput('WATERFALL', STEPS, { dataLabels: true });
    const o = waterfallOption(i, wellsOf(i)) as AnyOption;
    const tip: string = o['tooltip'].formatter([{ dataIndex: 1 }]);
    expect(tip).toContain('Change: <strong>-16</strong>');
    expect(tip).toContain('Running total: -6');
    expect(o['tooltip'].formatter({ dataIndex: 3 })).toBe('<strong>Total</strong>: 2');
    expect(o['tooltip'].formatter([{ dataIndex: 7 }])).toBe('');
    expect(o['series'][1].label.show).toBeTrue();
    expect(o['series'][1].label.formatter({ dataIndex: 0 })).toBe('+10');
    expect(o['series'][1].label.formatter({ dataIndex: 3 })).toBe('');
    expect(o['series'][3].label.formatter({ dataIndex: 3 })).toBe('2');
  });

  it('can leave out the total, takes custom colours and orders periods by date', () => {
    const i = chartInput('WATERFALL', STEPS, { waterfall: { total: false, increase: '#00aa00', decrease: null, totalColor: null } });
    const o = waterfallOption(i, wellsOf(i)) as AnyOption;
    expect(o['series'].length).toBe(3);
    expect(o['xAxis'].data).toEqual(['Start', 'Costs', 'Sales']);
    expect(o['tooltip'].formatter([{ dataIndex: 3 }])).toBe('');
    expect(waterfallColors(i).increase).toBe('#00aa00');
    expect(waterfallColors({ options: i.options, palette: [] }).decrease).toBe('#e5484d');
    const byMonth = result(
      [month, change],
      [
        ['2026-03-01', 3],
        ['2026-01-01', 1],
      ],
    );
    const m = waterfallModel(byMonth, wellsOf(chartInput('WATERFALL', byMonth)));
    expect(m.steps.map((s) => s.name)).toEqual(['Jan 2026', 'Mar 2026']);
  });

  it('cross-filters by step (not the base or total bars) and offers no series colours', () => {
    const i = chartInput('WATERFALL', STEPS);
    const points = chartPoints(i);
    expect(points.length).toBe(4);
    expect(points[0].every((p) => p === null)).toBeTrue();
    expect(points[1][1]!.values).toEqual([{ column: step, value: 'Costs' }]);
    expect(points[2][3]).toBeNull();
    expect(points[3].every((p) => p === null)).toBeTrue();
    const noTotal = chartPoints(chartInput('WATERFALL', STEPS, { waterfall: { total: false, increase: null, decrease: null, totalColor: null } }));
    expect(noTotal.length).toBe(3);
    expect(seriesNames('WATERFALL', i.options, STEPS)).toEqual([]);
    expect((buildChartOption(i) as AnyOption)['series'].length).toBe(4);
    const noMeasure = chartInput('WATERFALL', result([step], [['a']]));
    expect(waterfallModel(noMeasure.result, wellsOf(noMeasure)).steps).toEqual([]);
  });
});
