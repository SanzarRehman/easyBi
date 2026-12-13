import { buildChartOption, seriesNames } from '../chart-options';
import { chartNotes } from '../chart-notes';
import { chartPoints, highlightOption, markIndex } from '../chart-points';
import { treemapOption, treemapTree } from './treemap';
import { AnyOption, chartInput, col, measure, result, wellsOf } from './testing/type-fixtures';

const region = col('region', { label: 'Region' });
const product = col('product', { label: 'Product' });
const sales = measure('sales__sum', { label: 'Sales' });
const NESTED = result(
  [region, product, sales],
  [
    ['North', 'Toys', 10],
    ['North', 'Games', 30],
    ['South', 'Toys', 50],
    ['South', 'Toys', 5],
    ['East', 'Games', -4],
    ['West', 'Games', null],
  ],
);

describe('treemap visual', () => {
  it('nests the second level in the first, largest first, skipping values without an area', () => {
    const i = chartInput('TREEMAP', NESTED);
    const tree = treemapTree(i.result, wellsOf(i));
    expect(tree.nodes.map((n) => [n.name, n.value, n.pointIndex])).toEqual([
      ['South', 55, 0],
      ['North', 40, 2],
    ]);
    expect(tree.nodes[1].children!.map((c) => [c.name, c.value, c.pointIndex])).toEqual([
      ['Games', 30, 3],
      ['Toys', 10, 4],
    ]);
    expect(tree.points[3].map((v) => v.value)).toEqual(['North', 'Games']);
    expect(tree.skipped).toBe(2);
    expect(chartNotes(i)).toEqual(['2 rows with a zero, negative or empty value are not shown.']);
  });

  it('draws one level without children or upper labels, coloured per group', () => {
    const flat = result([region, sales], [['North', 3], ['South', 0]]);
    const i = chartInput('TREEMAP', flat, { dataLabels: true });
    const o = treemapOption(i, wellsOf(i)) as AnyOption;
    const s = o['series'][0];
    expect(s.type).toBe('treemap');
    expect(s.nodeClick).toBeFalse();
    expect(s.upperLabel.show).toBeFalse();
    expect(s.data).toEqual([{ name: 'North', value: 3, pointIndex: 0, itemStyle: { color: '#c1' } }]);
    expect(s.label.formatter({ name: 'North', value: 3 })).toBe('North\n3');
    expect(o['tooltip'].formatter({ value: 3, treePathInfo: [{ name: '' }, { name: 'North' }] })).toBe('<strong>North</strong>: 3');
    expect(chartNotes(i)).toEqual(['1 row with a zero, negative or empty value is not shown.']);
    expect(seriesNames('TREEMAP', i.options, flat)).toEqual([{ key: 'North', name: 'North' }]);
  });

  it('maps clicks by pointIndex and fades unselected nodes, children included', () => {
    const i = chartInput('TREEMAP', NESTED);
    const option = buildChartOption(i)!;
    const points = chartPoints(i);
    const north = (option.series as AnyOption[])[0]['data'][1];
    expect(points[0][markIndex(north.children[0], 0)]!.label).toBe('North · Games');
    const faded = highlightOption(option, points, [{ region: 'North', product: 'Games' }]) as AnyOption;
    const data = faded['series'][0].data;
    expect(data[0].itemStyle.opacity).toBe(0.25); // South
    expect(data[1].itemStyle.opacity).toBeUndefined(); // North stays
    expect(data[1].children[0].itemStyle?.opacity).toBeUndefined(); // Games
    expect(data[1].children[1].itemStyle.opacity).toBe(0.25); // Toys
    expect(markIndex([1, 2], 4)).toBe(4);
    expect(markIndex(null, 2)).toBe(2);
  });

  it('is empty without a group or a measure', () => {
    const noMeasure = chartInput('TREEMAP', result([region], [['a']]));
    expect(treemapTree(noMeasure.result, wellsOf(noMeasure)).nodes).toEqual([]);
  });
});
