import { buildChartOption, seriesNames } from '../chart-options';
import { chartPoints } from '../chart-points';
import { funnelOption, funnelStages } from './funnel';
import { AnyOption, chartInput, col, measure, result, wellsOf } from './testing/type-fixtures';

const stage = col('stage', { label: 'Stage' });
const leads = measure('leads__sum', { label: 'Leads' });
const PIPELINE = result(
  [stage, leads],
  [
    ['Won', 50],
    ['Visited', 1000],
    ['Qualified', 200],
    ['Visited', 0],
    ['Proposal', 0],
    ['Signed', 0],
  ],
);

describe('funnel visual', () => {
  it('sorts stages largest first, sums repeats and computes conversions', () => {
    const i = chartInput('FUNNEL', PIPELINE);
    const stages = funnelStages(i.result, i.options, wellsOf(i));
    expect(stages.map((s) => [s.name, s.value])).toEqual([
      ['Visited', 1000],
      ['Qualified', 200],
      ['Won', 50],
      ['Proposal', 0],
      ['Signed', 0],
    ]);
    expect(stages[0].ofPrevious).toBeNull();
    expect(stages[1].ofPrevious).toBe(0.2);
    expect(stages[2].ofFirst).toBe(0.05);
    expect(stages[4].ofPrevious).toBeNull(); // after an empty stage
  });

  it('keeps the query order when asked, and labels the conversion', () => {
    const i = chartInput('FUNNEL', PIPELINE, { funnel: { sort: 'none' } });
    expect(funnelStages(i.result, i.options, wellsOf(i)).map((s) => s.name)).toEqual(['Won', 'Visited', 'Qualified', 'Proposal', 'Signed']);
    const o = funnelOption(chartInput('FUNNEL', PIPELINE, { dataLabels: true }), wellsOf(i)) as AnyOption;
    const s = o['series'][0];
    expect(s.type).toBe('funnel');
    expect(s.sort).toBe('none');
    expect(s.max).toBe(1000);
    expect(s.data[0]).toEqual({ name: 'Visited', value: 1000, itemStyle: { color: '#c1' } });
    expect(s.label.formatter({ dataIndex: 0 })).toBe('Visited: 1,000');
    expect(s.label.formatter({ dataIndex: 1 })).toBe('Qualified: 200 (20%)');
    expect(s.label.formatter({ dataIndex: 2 })).toBe('Won: 50 (25%)');
    expect(s.label.formatter({ dataIndex: 9 })).toBe('');
    const tip: string = o['tooltip'].formatter({ dataIndex: 2 });
    expect(tip).toContain('25% of the previous stage');
    expect(tip).toContain('5.0% of the first stage');
    expect(o['tooltip'].formatter({ dataIndex: 9 })).toBe('');
    const plain = funnelOption(chartInput('FUNNEL', PIPELINE), wellsOf(i)) as AnyOption;
    expect(plain['series'][0].label.formatter({ dataIndex: 1 })).toBe('Qualified (20%)');
  });

  it('cross-filters by stage, offers stage colours, and copes without a measure', () => {
    const i = chartInput('FUNNEL', PIPELINE);
    const points = chartPoints(i);
    expect(points[0][0]!.values).toEqual([{ column: stage, value: 'Visited' }]);
    expect(seriesNames('FUNNEL', i.options, PIPELINE).map((s) => s.key)).toEqual(['Visited', 'Qualified', 'Won', 'Proposal', 'Signed']);
    expect((buildChartOption(i) as AnyOption)['series'][0].type).toBe('funnel');
    const noMeasure = chartInput('FUNNEL', result([stage], [['a']]));
    expect(funnelStages(noMeasure.result, noMeasure.options, wellsOf(noMeasure))).toEqual([]);
    const noStage = chartInput('FUNNEL', result([leads], [[5]]));
    expect(chartPoints(noStage)).toEqual([[]]);
  });
});
