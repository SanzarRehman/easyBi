// Conditional formatting of TABLE and MATRIX values (and a KPI card's colour), stored in
// `visual.options.conditionalFormatting`. Pure functions: normalising stored shapes, and evaluating one cell.
//
// v1:
// {
//   v: 1,
//   items: CfItem[],          // TABLE and MATRIX: applied in order, per measure column; for each property (background,
//                             // font colour, bar, icon) the first item that sets it wins
//   kpi: KpiRule | null,      // KPI: the value's colour by a target
// }
// CfItem: { measure: string /* result column name, e.g. amount__sum */, kind, ... }
//   kind 'scale': { min: Bound, mid: Bound | null, max: Bound, colors: [min, max] or [min, mid, max] }
//                 Bound = { type: 'auto' | 'number', value: number | null }; auto = the lowest / middle / highest
//                 visible value of the column (totals excluded)
//   kind 'rules': { rules: [{ op: 'gt'|'gte'|'lt'|'lte'|'eq'|'between'|'blank', value, value2, background, font }] }
//                 first matching rule wins; `between` is inclusive; `blank` matches empty values
//   kind 'bars':  { positive, negative, showValue }   bars grow from zero, negatives to the left
//   kind 'icons': { set: 'arrows' | 'dots', lower: number | null, upper: number | null, reverse: boolean }
//                 value >= upper: up / green, value <= lower: down / red, else flat / amber; null thresholds = the
//                 visible range split in thirds; `reverse` when lower is better (colours swap)
// KpiRule: { target: number, above: colour, below: colour }  value >= target is "above"
// Colours are '#rrggbb'. A background gets a readable font colour automatically (WCAG contrast).

import { ResultColumn } from '@core/api/models';

export const CF_VERSION = 1;
export const MAX_CF_ITEMS = 30;
export const MAX_CF_RULES = 10;

export type CfKind = 'scale' | 'rules' | 'bars' | 'icons';
export type RuleOp = 'gt' | 'gte' | 'lt' | 'lte' | 'eq' | 'between' | 'blank';
export type IconSet = 'arrows' | 'dots';

export interface CfBound {
  type: 'auto' | 'number';
  value: number | null;
}

interface CfBase {
  measure: string;
}

export interface ScaleItem extends CfBase {
  kind: 'scale';
  min: CfBound;
  mid: CfBound | null;
  max: CfBound;
  colors: string[];
}

export interface CfRule {
  op: RuleOp;
  value: number | null;
  value2: number | null;
  background: string | null;
  font: string | null;
}

export interface RulesItem extends CfBase {
  kind: 'rules';
  rules: CfRule[];
}

export interface BarsItem extends CfBase {
  kind: 'bars';
  positive: string;
  negative: string;
  showValue: boolean;
}

export interface IconsItem extends CfBase {
  kind: 'icons';
  set: IconSet;
  lower: number | null;
  upper: number | null;
  reverse: boolean;
}

export type CfItem = ScaleItem | RulesItem | BarsItem | IconsItem;

export interface KpiRule {
  target: number;
  above: string;
  below: string;
}

export interface ConditionalFormatting {
  v: 1;
  items: CfItem[];
  kpi: KpiRule | null;
}

export type IconGlyph = 'up' | 'down' | 'flat' | 'dot';

/** How one cell looks; every part optional. */
export interface CellFormat {
  background?: string;
  color?: string;
  /** Percent of the cell width: where the bar starts and how wide it is. */
  bar?: { left: number; width: number; color: string };
  icon?: { glyph: IconGlyph; color: string; label: string };
  /** Data bars with "bar only". */
  hideValue?: boolean;
}

export interface MeasureStats {
  min: number;
  max: number;
}

export const CF_GREEN = '#1f7a3a';
export const CF_AMBER = '#b7791f';
export const CF_RED = '#c4222f';
const DARK_TEXT = '#111111';
const LIGHT_TEXT = '#ffffff';

export const RULE_OPS: readonly { value: RuleOp; label: string; values: 0 | 1 | 2 }[] = [
  { value: 'gt', label: 'greater than', values: 1 },
  { value: 'gte', label: 'at least', values: 1 },
  { value: 'lt', label: 'less than', values: 1 },
  { value: 'lte', label: 'at most', values: 1 },
  { value: 'eq', label: 'equal to', values: 1 },
  { value: 'between', label: 'between', values: 2 },
  { value: 'blank', label: 'blank', values: 0 },
];

export const CF_KIND_LABELS: Record<CfKind, string> = {
  scale: 'Background colour scale',
  rules: 'Rules',
  bars: 'Data bars',
  icons: 'Icons',
};

// ---- normalising ------------------------------------------------------------------------------------------------

type Loose = Record<string, unknown>;

function obj(value: unknown): Loose {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Loose) : {};
}

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** A `#rgb` or `#rrggbb` colour as `#rrggbb` (lower case), else null. */
export function hexColor(value: unknown): string | null {
  if (typeof value !== 'string') return null;
  const v = value.trim().toLowerCase();
  if (/^#[0-9a-f]{6}$/.test(v)) return v;
  if (/^#[0-9a-f]{3}$/.test(v)) return `#${v[1]}${v[1]}${v[2]}${v[2]}${v[3]}${v[3]}`;
  const rgb = /^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})/.exec(v);
  if (rgb) {
    const parts = rgb.slice(1, 4).map((p) => Math.min(255, Number(p)));
    return `#${parts.map((p) => p.toString(16).padStart(2, '0')).join('')}`;
  }
  return null;
}

function bound(value: unknown, fallback: CfBound): CfBound {
  const b = obj(value);
  if (b['type'] === 'number' && num(b['value']) !== null) return { type: 'number', value: num(b['value']) };
  if (b['type'] === 'auto') return { type: 'auto', value: null };
  return fallback;
}

const AUTO: CfBound = { type: 'auto', value: null };

function item(raw: unknown): CfItem | null {
  const i = obj(raw);
  const measure = typeof i['measure'] === 'string' && i['measure'] ? (i['measure'] as string) : null;
  if (!measure) return null;
  switch (i['kind']) {
    case 'scale': {
      const colors = Array.isArray(i['colors']) ? i['colors'].map(hexColor) : [];
      const mid = i['mid'] === null || i['mid'] === undefined ? null : bound(i['mid'], AUTO);
      const want = mid ? 3 : 2;
      if (colors.length < want || colors.slice(0, want).some((c) => !c)) return null;
      return { measure, kind: 'scale', min: bound(i['min'], AUTO), mid, max: bound(i['max'], AUTO), colors: colors.slice(0, want) as string[] };
    }
    case 'rules': {
      const rules = (Array.isArray(i['rules']) ? i['rules'] : [])
        .map(obj)
        .filter((r) => RULE_OPS.some((o) => o.value === r['op']))
        .slice(0, MAX_CF_RULES)
        .map((r) => ({
          op: r['op'] as RuleOp,
          value: num(r['value']),
          value2: num(r['value2']),
          background: hexColor(r['background']),
          font: hexColor(r['font']),
        }));
      return { measure, kind: 'rules', rules };
    }
    case 'bars':
      return {
        measure,
        kind: 'bars',
        positive: hexColor(i['positive']) ?? '#6d4aff',
        negative: hexColor(i['negative']) ?? CF_RED,
        showValue: i['showValue'] !== false,
      };
    case 'icons':
      return {
        measure,
        kind: 'icons',
        set: i['set'] === 'dots' ? 'dots' : 'arrows',
        lower: num(i['lower']),
        upper: num(i['upper']),
        reverse: i['reverse'] === true,
      };
    default:
      return null;
  }
}

/** Any stored value as current conditional formatting, or null when there is nothing usable. */
export function normalizeConditionalFormatting(raw: unknown): ConditionalFormatting | null {
  const source = obj(raw);
  const items = (Array.isArray(source['items']) ? source['items'] : [])
    .map(item)
    .filter((x): x is CfItem => !!x)
    .slice(0, MAX_CF_ITEMS);
  const k = obj(source['kpi']);
  const target = num(k['target']);
  const kpi = target === null ? null : { target, above: hexColor(k['above']) ?? CF_GREEN, below: hexColor(k['below']) ?? CF_RED };
  if (!items.length && !kpi) return null;
  return { v: CF_VERSION, items, kpi };
}

// ---- colours ----------------------------------------------------------------------------------------------------

function rgb(hex: string): [number, number, number] {
  const h = hexColor(hex) ?? '#000000';
  return [parseInt(h.slice(1, 3), 16), parseInt(h.slice(3, 5), 16), parseInt(h.slice(5, 7), 16)];
}

/** The colour a fraction `t` (0–1) of the way from `a` to `b`. */
export function mixColors(a: string, b: string, t: number): string {
  const x = rgb(a);
  const y = rgb(b);
  const f = Math.max(0, Math.min(1, t));
  return `#${x.map((c, i) => Math.round(c + (y[i] - c) * f).toString(16).padStart(2, '0')).join('')}`;
}

/** WCAG relative luminance of a colour (0 black … 1 white). */
export function luminance(hex: string): number {
  const [r, g, b] = rgb(hex).map((c) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function contrastRatio(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/** The font colour (near black or white) with the better contrast on `background`. */
export function contrastText(background: string): string {
  return contrastRatio(background, LIGHT_TEXT) > contrastRatio(background, DARK_TEXT) ? LIGHT_TEXT : DARK_TEXT;
}

// ---- evaluation -------------------------------------------------------------------------------------------------

/** The lowest and highest of the values (empty values ignored); null when there are none. */
export function statsOf(values: readonly (number | null | undefined)[]): MeasureStats | null {
  let min = Infinity;
  let max = -Infinity;
  for (const v of values) {
    if (typeof v !== 'number' || !Number.isFinite(v)) continue;
    min = Math.min(min, v);
    max = Math.max(max, v);
  }
  return min === Infinity ? null : { min, max };
}

function resolve(b: CfBound, auto: number | null): number | null {
  return b.type === 'number' ? b.value : auto;
}

/** The background colour of a value on a colour scale; null for empty values or without a range. */
export function scaleColor(item: ScaleItem, value: number | null, stats: MeasureStats | null): string | null {
  if (value === null) return null;
  const min = resolve(item.min, stats?.min ?? null);
  const max = resolve(item.max, stats?.max ?? null);
  if (min === null || max === null) return null;
  if (max <= min) return item.colors[item.colors.length - 1];
  if (item.mid && item.colors.length === 3) {
    const mid = resolve(item.mid, (min + max) / 2) ?? (min + max) / 2;
    if (value <= mid) return mixColors(item.colors[0], item.colors[1], mid === min ? 1 : (value - min) / (mid - min));
    return mixColors(item.colors[1], item.colors[2], max === mid ? 1 : (value - mid) / (max - mid));
  }
  return mixColors(item.colors[0], item.colors[1], (value - min) / (max - min));
}

export function matchRule(rule: CfRule, value: number | null): boolean {
  if (rule.op === 'blank') return value === null;
  if (value === null || rule.value === null) return false;
  switch (rule.op) {
    case 'gt':
      return value > rule.value;
    case 'gte':
      return value >= rule.value;
    case 'lt':
      return value < rule.value;
    case 'lte':
      return value <= rule.value;
    case 'eq':
      return value === rule.value;
    case 'between': {
      if (rule.value2 === null) return false;
      const lo = Math.min(rule.value, rule.value2);
      const hi = Math.max(rule.value, rule.value2);
      return value >= lo && value <= hi;
    }
  }
}

/** The bar of a value: from the zero line, as percentages of the cell width; null without a range. */
export function barOf(item: BarsItem, value: number | null, stats: MeasureStats | null): CellFormat['bar'] | null {
  if (value === null || !stats) return null;
  const lo = Math.min(0, stats.min);
  const hi = Math.max(0, stats.max);
  const span = hi - lo;
  if (span <= 0) return null;
  const axis = ((0 - lo) / span) * 100;
  const width = (Math.abs(value) / span) * 100;
  return value >= 0 ? { left: axis, width, color: item.positive } : { left: axis - width, width, color: item.negative };
}

/** The icon of a value by its thresholds (automatic: the visible range in thirds); null when it cannot tell. */
export function iconOf(item: IconsItem, value: number | null, stats: MeasureStats | null): CellFormat['icon'] | null {
  if (value === null) return null;
  const third = stats ? (stats.max - stats.min) / 3 : null;
  const lower = item.lower ?? (stats && third !== null ? stats.min + third : null);
  const upper = item.upper ?? (stats && third !== null ? stats.max - third : null);
  if (lower === null || upper === null) return null;
  const good = item.reverse ? CF_RED : CF_GREEN;
  const bad = item.reverse ? CF_GREEN : CF_RED;
  const dots = item.set === 'dots';
  if (value >= upper && value > lower) return { glyph: dots ? 'dot' : 'up', color: good, label: 'High' };
  if (value <= lower) return { glyph: dots ? 'dot' : 'down', color: bad, label: 'Low' };
  return { glyph: dots ? 'dot' : 'flat', color: CF_AMBER, label: 'Middle' };
}

/** The items for one measure column. */
export function itemsFor(cf: ConditionalFormatting | null | undefined, measure: string): CfItem[] {
  return cf ? cf.items.filter((i) => i.measure === measure) : [];
}

/**
 * The items for a result column: those naming it, else (a plain measure saved without its aggregation in the name)
 * those naming its field.
 */
export function itemsForColumn(cf: ConditionalFormatting | null | undefined, column: Pick<ResultColumn, 'name' | 'field' | 'role' | 'modifier'>): CfItem[] {
  if (!cf || column.role !== 'MEASURE') return [];
  const exact = itemsFor(cf, column.name);
  if (exact.length || column.modifier || !column.field) return exact;
  return itemsFor(cf, column.field);
}

/**
 * How a value looks under the given items (those of its measure): for each property the first item that sets it
 * wins. A background without a font colour gets a readable one. Null when nothing applies.
 */
export function evaluateCell(items: readonly CfItem[], value: number | null, stats: MeasureStats | null): CellFormat | null {
  const out: CellFormat = {};
  for (const i of items) {
    switch (i.kind) {
      case 'scale': {
        const bg = out.background === undefined ? scaleColor(i, value, stats) : null;
        if (bg) out.background = bg;
        break;
      }
      case 'rules': {
        const rule = i.rules.find((r) => (r.background || r.font) && matchRule(r, value));
        if (rule?.background && out.background === undefined) out.background = rule.background;
        if (rule?.font && out.color === undefined) out.color = rule.font;
        break;
      }
      case 'bars': {
        const bar = out.bar === undefined ? barOf(i, value, stats) : null;
        if (bar) {
          out.bar = bar;
          if (!i.showValue) out.hideValue = true;
        }
        break;
      }
      case 'icons': {
        const icon = out.icon === undefined ? iconOf(i, value, stats) : null;
        if (icon) out.icon = icon;
        break;
      }
    }
  }
  if (out.background && out.color === undefined) out.color = contrastText(out.background);
  return Object.keys(out).length ? out : null;
}

/** A KPI value's colour by its target rule; null without a rule or a value. */
export function kpiColor(rule: KpiRule | null | undefined, value: number | null): string | null {
  if (!rule || value === null) return null;
  return value >= rule.target ? rule.above : rule.below;
}

/** A new item of a kind for a measure, with sensible defaults. */
export function newItem(kind: CfKind, measure: string, accent = '#6d4aff'): CfItem {
  switch (kind) {
    case 'scale':
      return { measure, kind, min: { ...AUTO }, mid: null, max: { ...AUTO }, colors: ['#ffffff', hexColor(accent) ?? '#6d4aff'] };
    case 'rules':
      return { measure, kind, rules: [{ op: 'gt', value: 0, value2: null, background: null, font: CF_GREEN }] };
    case 'bars':
      return { measure, kind, positive: hexColor(accent) ?? '#6d4aff', negative: CF_RED, showValue: true };
    case 'icons':
      return { measure, kind, set: 'arrows', lower: null, upper: null, reverse: false };
  }
}
