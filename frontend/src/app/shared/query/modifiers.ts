// "Show value as": measure modifiers (backend README, "Measure modifiers"). Labels, defaults, which options each
// type takes, and the clean shape sent to the server (it rejects options a type does not use). Pure.

import { MODIFIER_TYPES, MeasureModifier, ModifierType, SortDirection } from '@core/api/models';

export const MIN_PERIODS = 2;
export const MAX_PERIODS = 366;
export const DEFAULT_PERIODS = 3;

const SHORT: Record<ModifierType, string> = {
  PERCENT_OF_TOTAL: '% of total',
  RUNNING_TOTAL: 'Running total',
  RANK: 'Rank',
  DENSE_RANK: 'Dense rank',
  MOVING_AVERAGE: 'Moving average',
  PREVIOUS_PERIOD_VALUE: 'Previous period',
  PREVIOUS_PERIOD_DIFFERENCE: 'Change vs previous period',
  PREVIOUS_PERIOD_PERCENT_CHANGE: '% change vs previous period',
  LAST_YEAR_VALUE: 'Same period last year',
  LAST_YEAR_DIFFERENCE: 'Change vs last year',
  LAST_YEAR_PERCENT_CHANGE: '% change vs last year',
};

/** Percent of total and the ranks run within groups (`partitionBy`). */
export function isPartitioned(type: ModifierType): boolean {
  return type === 'PERCENT_OF_TOTAL' || type === 'RANK' || type === 'DENSE_RANK';
}

export function isRanking(type: ModifierType): boolean {
  return type === 'RANK' || type === 'DENSE_RANK';
}

/** Previous period and last year comparisons: they need a date dimension. */
export function isPeriodComparison(type: ModifierType): boolean {
  return type.startsWith('PREVIOUS_PERIOD') || type.startsWith('LAST_YEAR');
}

/** Results that are fractions shown as percentages. */
export function isPercentResult(type: ModifierType): boolean {
  return type === 'PERCENT_OF_TOTAL' || type.endsWith('PERCENT_CHANGE');
}

/** Every type but the ranks needs a numeric measure. */
export function needsNumber(type: ModifierType): boolean {
  return !isRanking(type);
}

/** The column name suffix the server adds: `revenue__sum__running_total`. */
export function modifierSuffix(type: ModifierType): string {
  return `__${type.toLowerCase()}`;
}

export function modifierShortLabel(type: ModifierType): string {
  return SHORT[type];
}

/** Chip text for a modifier: "% of total within Process", "3-period moving average", "Rank (lowest first)". */
export function modifierLabel(m: MeasureModifier, dimensionLabel: (name: string) => string = (n) => n): string {
  const within = (m.partitionBy ?? []).filter(Boolean);
  let text = m.type === 'MOVING_AVERAGE' ? `${m.periods ?? DEFAULT_PERIODS}-period moving average` : SHORT[m.type];
  if (isRanking(m.type) && m.direction === 'ASC') text += ' (lowest first)';
  if (isPartitioned(m.type) && within.length) text += ` within ${within.map(dimensionLabel).join(', ')}`;
  if (!isPartitioned(m.type) && m.along) text += ` along ${dimensionLabel(m.along)}`;
  return text;
}

/** A new modifier of a type with sensible defaults (`along` is left to the server). */
export function defaultModifier(type: ModifierType): MeasureModifier {
  return type === 'MOVING_AVERAGE' ? { type, periods: DEFAULT_PERIODS } : { type };
}

/** Only the options the type uses, without empty ones (the server rejects the others). */
export function cleanModifier(m: MeasureModifier): MeasureModifier {
  const out: MeasureModifier = { type: m.type };
  if (isPartitioned(m.type)) {
    const within = (m.partitionBy ?? []).filter(Boolean);
    if (within.length) out.partitionBy = within;
  } else if (m.along) {
    out.along = m.along;
  }
  if (m.type === 'MOVING_AVERAGE') {
    const p = Math.round(Number(m.periods ?? DEFAULT_PERIODS));
    out.periods = Number.isFinite(p) ? Math.max(MIN_PERIODS, Math.min(MAX_PERIODS, p)) : DEFAULT_PERIODS;
  }
  if (isRanking(m.type) && m.direction === 'ASC') out.direction = 'ASC';
  return out;
}

/** A stored modifier (any shape) as a valid one, or null. */
export function normalizeModifier(raw: unknown): MeasureModifier | null {
  if (typeof raw !== 'object' || raw === null || Array.isArray(raw)) return null;
  const r = raw as Record<string, unknown>;
  if (!(MODIFIER_TYPES as readonly unknown[]).includes(r['type'])) return null;
  const m: MeasureModifier = { type: r['type'] as ModifierType };
  if (typeof r['along'] === 'string') m.along = r['along'];
  if (Array.isArray(r['partitionBy'])) m.partitionBy = r['partitionBy'].filter((x): x is string => typeof x === 'string');
  if (typeof r['periods'] === 'number') m.periods = r['periods'];
  if (r['direction'] === 'ASC' || r['direction'] === 'DESC') m.direction = r['direction'] as SortDirection;
  return cleanModifier(m);
}

/** Two modifiers that produce the same result column (the server names columns by type). */
export function sameModifierColumn(a: MeasureModifier | null | undefined, b: MeasureModifier | null | undefined): boolean {
  return (a?.type ?? null) === (b?.type ?? null);
}

export interface ModifierGroup {
  label: string;
  types: ModifierType[];
}

/** The "Show value as" menu, in order. */
export const MODIFIER_GROUPS: readonly ModifierGroup[] = [
  { label: 'Share and rank', types: ['PERCENT_OF_TOTAL', 'RANK', 'DENSE_RANK'] },
  { label: 'Over time', types: ['RUNNING_TOTAL', 'MOVING_AVERAGE'] },
  { label: 'Vs previous period', types: ['PREVIOUS_PERIOD_VALUE', 'PREVIOUS_PERIOD_DIFFERENCE', 'PREVIOUS_PERIOD_PERCENT_CHANGE'] },
  { label: 'Vs last year', types: ['LAST_YEAR_VALUE', 'LAST_YEAR_DIFFERENCE', 'LAST_YEAR_PERCENT_CHANGE'] },
];

/** Why a modifier type cannot be used on this measure / query, or null. */
export function modifierUnavailable(type: ModifierType, ctx: { numeric: boolean; dimensions: number; dateDimensions: number }): string | null {
  if (needsNumber(type) && !ctx.numeric) return 'Needs a numeric value';
  if (isPeriodComparison(type) && ctx.dateDimensions === 0) return 'Needs a date on the axis';
  if ((type === 'RUNNING_TOTAL' || type === 'MOVING_AVERAGE') && ctx.dimensions === 0) return 'Needs a field on the axis';
  return null;
}
