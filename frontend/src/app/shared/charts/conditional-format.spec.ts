import { ResultColumn } from '@core/api/models';
import {
  BarsItem,
  CF_AMBER,
  CF_GREEN,
  CF_RED,
  CfItem,
  CfRule,
  IconsItem,
  ScaleItem,
  barOf,
  contrastRatio,
  contrastText,
  evaluateCell,
  hexColor,
  iconOf,
  itemsFor,
  itemsForColumn,
  kpiColor,
  luminance,
  matchRule,
  mixColors,
  newItem,
  normalizeConditionalFormatting,
  scaleColor,
  statsOf,
} from './conditional-format';

const AUTO = { type: 'auto' as const, value: null };
const STATS = { min: 0, max: 100 };

function scale(patch: Partial<ScaleItem> = {}): ScaleItem {
  return { measure: 'm', kind: 'scale', min: AUTO, mid: null, max: AUTO, colors: ['#000000', '#ffffff'], ...patch };
}

function rule(patch: Partial<CfRule>): CfRule {
  return { op: 'gt', value: 0, value2: null, background: null, font: null, ...patch };
}

const BARS: BarsItem = { measure: 'm', kind: 'bars', positive: '#0000ff', negative: '#ff0000', showValue: true };
const ICONS: IconsItem = { measure: 'm', kind: 'icons', set: 'arrows', lower: null, upper: null, reverse: false };

describe('conditional formatting: colours', () => {
  it('reads hex and rgb colours', () => {
    expect(hexColor('#ABCDEF')).toBe('#abcdef');
    expect(hexColor('#abc')).toBe('#aabbcc');
    expect(hexColor(' rgb(255, 0, 16) ')).toBe('#ff0010');
    expect(hexColor('rgba(300, 1, 2, 0.5)')).toBe('#ff0102');
    expect(hexColor('red')).toBeNull();
    expect(hexColor(12)).toBeNull();
  });

  it('mixes colours and clamps the fraction', () => {
    expect(mixColors('#000000', '#ffffff', 0.5)).toBe('#808080');
    expect(mixColors('#000000', '#ffffff', -1)).toBe('#000000');
    expect(mixColors('#000000', '#ffffff', 2)).toBe('#ffffff');
  });

  it('picks a readable font colour for any background (WCAG contrast)', () => {
    expect(luminance('#ffffff')).toBeCloseTo(1, 5);
    expect(luminance('#000000')).toBe(0);
    expect(contrastRatio('#000000', '#ffffff')).toBeCloseTo(21, 0);
    expect(contrastText('#1f7a3a')).toBe('#ffffff');
    expect(contrastText('#6d4aff')).toBe('#ffffff');
    expect(contrastText('#ffffff')).toBe('#111111');
    expect(contrastText('#f2b552')).toBe('#111111');
    for (const bg of ['#000000', '#ffffff', '#808080', '#c4222f', '#ebe6ff', '#2a2556']) {
      expect(contrastRatio(bg, contrastText(bg))).toBeGreaterThanOrEqual(4.5);
    }
  });
});

describe('conditional formatting: evaluation', () => {
  it('finds the visible range, ignoring empty values', () => {
    expect(statsOf([3, null, -2, undefined, 7, Number.NaN])).toEqual({ min: -2, max: 7 });
    expect(statsOf([null])).toBeNull();
  });

  it('colours a two-colour scale from the automatic or fixed range', () => {
    expect(scaleColor(scale(), 0, STATS)).toBe('#000000');
    expect(scaleColor(scale(), 100, STATS)).toBe('#ffffff');
    expect(scaleColor(scale(), 50, STATS)).toBe('#808080');
    expect(scaleColor(scale(), 200, STATS)).toBe('#ffffff');
    expect(scaleColor(scale({ min: { type: 'number', value: 50 } }), 50, STATS)).toBe('#000000');
    expect(scaleColor(scale(), null, STATS)).toBeNull();
    expect(scaleColor(scale(), 5, null)).toBeNull();
    expect(scaleColor(scale(), 5, { min: 5, max: 5 })).toBe('#ffffff');
  });

  it('colours a three-colour scale through the middle', () => {
    const three = scale({ mid: AUTO, colors: ['#000000', '#ff0000', '#ffffff'] });
    expect(scaleColor(three, 50, STATS)).toBe('#ff0000');
    expect(scaleColor(three, 25, STATS)).toBe('#800000');
    expect(scaleColor(three, 75, STATS)).toBe('#ff8080');
    const fixedMid = scale({ mid: { type: 'number', value: 0 }, colors: ['#000000', '#ff0000', '#ffffff'] });
    expect(scaleColor(fixedMid, 0, STATS)).toBe('#ff0000');
    expect(scaleColor(fixedMid, 100, STATS)).toBe('#ffffff');
  });

  it('matches every rule operator', () => {
    expect(matchRule(rule({ op: 'gt', value: 5 }), 6)).toBeTrue();
    expect(matchRule(rule({ op: 'gt', value: 5 }), 5)).toBeFalse();
    expect(matchRule(rule({ op: 'gte', value: 5 }), 5)).toBeTrue();
    expect(matchRule(rule({ op: 'lt', value: 5 }), 4)).toBeTrue();
    expect(matchRule(rule({ op: 'lte', value: 5 }), 5)).toBeTrue();
    expect(matchRule(rule({ op: 'lte', value: 5 }), 6)).toBeFalse();
    expect(matchRule(rule({ op: 'eq', value: 5 }), 5)).toBeTrue();
    expect(matchRule(rule({ op: 'between', value: 10, value2: 1 }), 10)).toBeTrue();
    expect(matchRule(rule({ op: 'between', value: 1, value2: 10 }), 11)).toBeFalse();
    expect(matchRule(rule({ op: 'between', value: 1, value2: null }), 5)).toBeFalse();
    expect(matchRule(rule({ op: 'blank' }), null)).toBeTrue();
    expect(matchRule(rule({ op: 'blank' }), 0)).toBeFalse();
    expect(matchRule(rule({ op: 'gt', value: null }), 1)).toBeFalse();
    expect(matchRule(rule({ op: 'gt', value: 0 }), null)).toBeFalse();
  });

  it('draws data bars from zero, negatives to the left', () => {
    expect(barOf(BARS, 50, STATS)).toEqual({ left: 0, width: 50, color: '#0000ff' });
    expect(barOf(BARS, -25, { min: -50, max: 50 })).toEqual({ left: 25, width: 25, color: '#ff0000' });
    expect(barOf(BARS, 50, { min: -50, max: 50 })).toEqual({ left: 50, width: 50, color: '#0000ff' });
    expect(barOf(BARS, 5, { min: 0, max: 0 })).toBeNull();
    expect(barOf(BARS, null, STATS)).toBeNull();
    expect(barOf(BARS, 5, null)).toBeNull();
  });

  it('picks icons by thresholds, automatic thirds, dots and lower-is-better', () => {
    expect(iconOf(ICONS, 90, STATS)).toEqual({ glyph: 'up', color: CF_GREEN, label: 'High' });
    expect(iconOf(ICONS, 50, STATS)).toEqual({ glyph: 'flat', color: CF_AMBER, label: 'Middle' });
    expect(iconOf(ICONS, 10, STATS)).toEqual({ glyph: 'down', color: CF_RED, label: 'Low' });
    expect(iconOf({ ...ICONS, lower: 0, upper: 10 }, 10, STATS)!.glyph).toBe('up');
    expect(iconOf({ ...ICONS, set: 'dots', reverse: true }, 90, STATS)).toEqual({ glyph: 'dot', color: CF_RED, label: 'High' });
    expect(iconOf({ ...ICONS, set: 'dots', reverse: true }, 0, STATS)).toEqual({ glyph: 'dot', color: CF_GREEN, label: 'Low' });
    expect(iconOf(ICONS, null, STATS)).toBeNull();
    expect(iconOf(ICONS, 3, null)).toBeNull();
  });

  it('combines items: for each part the first item that sets it wins, and dark backgrounds get light text', () => {
    const items: CfItem[] = [
      { measure: 'm', kind: 'rules', rules: [rule({ op: 'gt', value: 80, background: '#c4222f' }), rule({ op: 'gt', value: 0, font: '#00ff00' })] },
      scale(),
      BARS,
      { ...BARS, positive: '#999999' },
      ICONS,
    ];
    expect(evaluateCell(items, 90, STATS)).toEqual({
      background: '#c4222f',
      color: '#ffffff',
      bar: { left: 0, width: 90, color: '#0000ff' },
      icon: { glyph: 'up', color: CF_GREEN, label: 'High' },
    });
    const low = evaluateCell(items, 20, STATS)!;
    expect(low.color).toBe('#00ff00');
    expect(low.background).toBe(mixColors('#000000', '#ffffff', 0.2));
    expect(evaluateCell([{ ...BARS, showValue: false }], 10, STATS)!.hideValue).toBeTrue();
    expect(evaluateCell([{ measure: 'm', kind: 'rules', rules: [rule({ op: 'gt', value: 0 })] }], 5, STATS)).toBeNull();
    expect(evaluateCell([], 5, STATS)).toBeNull();
  });

  it('colours a KPI by its target', () => {
    const k = { target: 100, above: '#00aa00', below: '#aa0000' };
    expect(kpiColor(k, 100)).toBe('#00aa00');
    expect(kpiColor(k, 99.9)).toBe('#aa0000');
    expect(kpiColor(k, null)).toBeNull();
    expect(kpiColor(null, 5)).toBeNull();
  });
});

describe('conditional formatting: stored shape', () => {
  it('normalises stored formatting and drops what it cannot use', () => {
    const cf = normalizeConditionalFormatting({
      v: 1,
      items: [
        { measure: 'a', kind: 'scale', min: { type: 'number', value: 1 }, max: { type: 'bogus' }, colors: ['#fff', '#000'] },
        { measure: 'a', kind: 'scale', mid: { type: 'auto' }, colors: ['#fff', '#000'] },
        { measure: 'b', kind: 'rules', rules: [{ op: 'gt', value: 3, background: 'nope', font: '#123456' }, { op: 'xx' }] },
        { measure: 'c', kind: 'bars', positive: 'x', showValue: false },
        { measure: 'd', kind: 'icons', set: 'dots', lower: 1, upper: '2', reverse: true },
        { measure: '', kind: 'bars' },
        { measure: 'e', kind: 'unknown' },
        'junk',
      ],
      kpi: { target: 5, above: 'bad' },
    })!;
    expect(cf.v).toBe(1);
    expect(cf.items).toEqual([
      { measure: 'a', kind: 'scale', min: { type: 'number', value: 1 }, mid: null, max: AUTO, colors: ['#ffffff', '#000000'] },
      { measure: 'b', kind: 'rules', rules: [{ op: 'gt', value: 3, value2: null, background: null, font: '#123456' }] },
      { measure: 'c', kind: 'bars', positive: '#6d4aff', negative: CF_RED, showValue: false },
      { measure: 'd', kind: 'icons', set: 'dots', lower: 1, upper: null, reverse: true },
    ]);
    expect(cf.kpi).toEqual({ target: 5, above: CF_GREEN, below: CF_RED });
    expect(normalizeConditionalFormatting(null)).toBeNull();
    expect(normalizeConditionalFormatting({ items: [], kpi: { target: 'x' } })).toBeNull();
    expect(normalizeConditionalFormatting({ kpi: { target: 0 } })!.items).toEqual([]);
  });

  it('finds the items of a column by name, or by field for a plain measure', () => {
    const cf = normalizeConditionalFormatting({ items: [newItem('bars', 'amount__sum'), newItem('icons', 'amount')] });
    const col = (patch: Partial<ResultColumn>): ResultColumn => ({
      name: 'amount__sum',
      label: 'Amount',
      role: 'MEASURE',
      dataType: 'NUMBER',
      format: 'NUMBER',
      masked: false,
      field: 'amount',
      aggregation: 'SUM',
      timeGrain: null,
      ...patch,
    });
    expect(itemsForColumn(cf, col({})).map((i) => i.kind)).toEqual(['bars']);
    expect(itemsForColumn(cf, col({ name: 'amount__avg' })).map((i) => i.kind)).toEqual(['icons']);
    expect(itemsForColumn(cf, col({ name: 'amount__avg', modifier: 'RANK' }))).toEqual([]);
    expect(itemsForColumn(cf, col({ role: 'DIMENSION' }))).toEqual([]);
    expect(itemsForColumn(null, col({}))).toEqual([]);
    expect(itemsFor(undefined, 'x')).toEqual([]);
  });

  it('creates new items with defaults for each kind', () => {
    expect(newItem('scale', 'm', '#123456')).toEqual(jasmine.objectContaining({ kind: 'scale', colors: ['#ffffff', '#123456'], mid: null }));
    expect((newItem('rules', 'm') as { rules: CfRule[] }).rules.length).toBe(1);
    expect(newItem('bars', 'm', 'not a colour')).toEqual(jasmine.objectContaining({ positive: '#6d4aff' }));
    expect(newItem('icons', 'm')).toEqual(jasmine.objectContaining({ set: 'arrows', reverse: false }));
  });
});
