import { buildChartOption, seriesNames } from '../chart-options';
import { chartPoints, highlightOption } from '../chart-points';
import { heatmapGrid, heatmapOption } from './heatmap';
import { AnyOption, chartInput, col, measure, result, wellsOf } from './testing/type-fixtures';

const day = col('day', { label: 'Day' });
const hour = col('hour', { label: 'Hour' });
const visits = measure('visits__sum', { label: 'Visits' });
const GRID = result(
  [day, hour, visits],
  [
    ['Mon', '09', 4],
    ['Mon', '10', 6],
    ['Tue', '09', 1],
    ['Tue', '09', 2],
    ['Tue', '10', null],
  ],
);

describe('heatmap visual', () => {
  it('lays the X and Y values out as a grid, summing repeated cells and skipping empty ones', () => {
    const i = chartInput('HEATMAP', GRID);
    const g = heatmapGrid(i.result, wellsOf(i));
    expect(g.xs).toEqual(['Mon', 'Tue']);
    expect(g.ys).toEqual(['09', '10']);
    expect(g.cells).toEqual([
      { x: 0, y: 0, value: 4 },
      { x: 0, y: 1, value: 6 },
      { x: 1, y: 0, value: 3 },
    ]);
    expect([g.min, g.max]).toEqual([3, 6]);
  });

  it('colours cells on a continuous scale with labels and tooltips', () => {
    const i = chartInput('HEATMAP', GRID, { dataLabels: true });
    const o = heatmapOption(i, wellsOf(i)) as AnyOption;
    expect(o['visualMap']).toEqual(jasmine.objectContaining({ type: 'continuous', min: 3, max: 6, calculable: true }));
    expect(o['xAxis'].data).toEqual(['Mon', 'Tue']);
    expect(o['yAxis'].data).toEqual(['09', '10']);
    const s = o['series'][0];
    expect(s.type).toBe('heatmap');
    expect(s.data).toEqual([
      [0, 0, 4],
      [0, 1, 6],
      [1, 0, 3],
    ]);
    expect(s.label.show).toBeTrue();
    expect(s.label.formatter({ value: [0, 0, 1234] })).toBe('1,234');
    expect(o['tooltip'].formatter({ value: [1, 0, 3] })).toBe('<strong>Tue · 09</strong>: 3');
    expect(o['visualMap'].formatter(12000)).toBe('12K');
  });

  it('keeps a usable scale for one value and draws nothing for a masked measure', () => {
    const one = chartInput('HEATMAP', result([day, hour, visits], [['Mon', '09', 5]]));
    expect((heatmapOption(one, wellsOf(one)) as AnyOption)['visualMap'].max).toBe(6);
    const masked = chartInput('HEATMAP', result([day, hour, { ...visits, masked: true }], [['Mon', '09', '***']]));
    expect(heatmapGrid(masked.result, wellsOf(masked)).cells).toEqual([]);
  });

  it('cross-filters by the cell (X and Y values) and fades the others', () => {
    const i = chartInput('HEATMAP', GRID);
    const points = chartPoints(i);
    expect(points[0][2]!.label).toBe('Tue · 09');
    const option = buildChartOption(i)!;
    const faded = highlightOption(option, points, [{ day: 'Tue', hour: '09' }]) as AnyOption;
    expect(faded['series'][0].data[0]).toEqual({ value: [0, 0, 4], itemStyle: { opacity: 0.25 } });
    expect(faded['series'][0].data[2]).toEqual([1, 0, 3]);
    expect(seriesNames('HEATMAP', i.options, GRID)).toEqual([]);
  });
});
