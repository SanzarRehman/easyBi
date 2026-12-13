import { buildChartOption } from '../chart-options';
import { chartPoints } from '../chart-points';
import { normalizeOptions } from '../visual-options';
import { gaugeModel, gaugeOption } from './gauge';
import { AnyOption, chartInput, measure, result, wellsOf } from './testing/type-fixtures';

const sales = measure('sales__sum', { label: 'Sales' });
const goal = measure('goal__sum', { label: 'Goal' });
const cap = measure('cap__sum', { label: 'Capacity' });

describe('gauge visual', () => {
  it('reads the value and picks a round maximum above it', () => {
    const i = chartInput('GAUGE', result([sales], [[42]]));
    const m = gaugeModel(i.result, i.options, wellsOf(i))!;
    expect([m.value, m.min, m.max, m.target]).toEqual([42, 0, 50, null]);
    const o = gaugeOption(i, wellsOf(i)) as AnyOption;
    expect(o['series'].length).toBe(1);
    const s = o['series'][0];
    expect(s.type).toBe('gauge');
    expect(s.progress.show).toBeTrue();
    expect(s.pointer.show).toBeFalse();
    expect(s.data).toEqual([{ value: 42, name: 'Sales' }]);
    expect(s.detail.formatter(42)).toBe('42');
    expect(o['tooltip'].formatter()).toContain('Range: 0 – 50');
  });

  it('takes the target and maximum from the next measures, in the order the settings say', () => {
    const r = result([sales, goal, cap], [[42, 60, 80]]);
    const i = chartInput('GAUGE', r);
    expect(gaugeModel(r, i.options, wellsOf(i))).toEqual(jasmine.objectContaining({ target: 60, max: 80 }));
    const swapped = chartInput('GAUGE', r, { gauge: { min: null, max: null, target: null, secondMeasure: 'max', bands: [] } });
    expect(gaugeModel(r, swapped.options, wellsOf(swapped))).toEqual(jasmine.objectContaining({ target: 80, max: 60 }));
    const o = gaugeOption(i, wellsOf(i)) as AnyOption;
    expect(o['series'].length).toBe(2);
    expect(o['series'][1].data[0]).toEqual({ value: 60, name: 'Target' });
    expect(o['tooltip'].formatter()).toContain('Target: 60');
  });

  it('lets fixed numbers win and draws colour bands with a needle', () => {
    const r = result([sales, goal], [[30, 999]]);
    const options = normalizeOptions({ gauge: { min: 10, max: 110, target: 70, bands: [{ to: 60, color: '#ff0000' }, { to: 35, color: '#00ff00' }] } });
    const i = chartInput('GAUGE', r, options);
    const m = gaugeModel(r, i.options, wellsOf(i))!;
    expect([m.min, m.max, m.target]).toEqual([10, 110, 70]);
    expect(m.stops).toEqual([
      [0.25, '#00ff00'],
      [0.5, '#ff0000'],
      [1, 'rgba(127, 127, 127, 0.18)'],
    ]);
    const s = (gaugeOption(i, wellsOf(i)) as AnyOption)['series'][0];
    expect(s.pointer.show).toBeTrue();
    expect(s.progress.show).toBeFalse();
    expect(s.axisLine.lineStyle.color).toEqual(m.stops);
  });

  it('copes with negative, masked and missing values', () => {
    const neg = chartInput('GAUGE', result([sales], [[-42]]));
    const m = gaugeModel(neg.result, neg.options, wellsOf(neg))!;
    expect(m.min).toBe(-50);
    expect(m.max).toBe(5); // a round number above zero
    const masked = chartInput('GAUGE', result([{ ...sales, masked: true }], [['***']]));
    expect(gaugeModel(masked.result, masked.options, wellsOf(masked))!.value).toBeNull();
    const empty = chartInput('GAUGE', result([sales], []));
    expect(gaugeModel(empty.result, empty.options, wellsOf(empty))!.value).toBeNull();
    const none = chartInput('GAUGE', result([], [[]]));
    expect(gaugeModel(none.result, none.options, wellsOf(none))).toBeNull();
    expect(gaugeOption(none, wellsOf(none))).toEqual({});
    const fixed = chartInput('GAUGE', result([sales], [[5]]), normalizeOptions({ gauge: { min: 10, max: 10 } }));
    expect(gaugeModel(fixed.result, fixed.options, wellsOf(fixed))!.max).toBe(20);
  });

  it('is built by buildChartOption and has no clickable points', () => {
    const i = chartInput('GAUGE', result([sales], [[42]]));
    expect((buildChartOption(i) as AnyOption)['series'][0].type).toBe('gauge');
    expect(chartPoints(i)).toEqual([]);
  });
});
