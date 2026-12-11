import {
  DEFAULT_PERIODS,
  cleanModifier,
  defaultModifier,
  isPercentResult,
  isPeriodComparison,
  modifierLabel,
  modifierShortLabel,
  modifierSuffix,
  modifierUnavailable,
  normalizeModifier,
  sameModifierColumn,
} from './modifiers';

describe('measure modifiers', () => {
  it('labels modifiers with their options', () => {
    const label = (n: string) => ({ proc: 'Process', created__month: 'Created (Month)' })[n] ?? n;
    expect(modifierLabel({ type: 'PERCENT_OF_TOTAL' })).toBe('% of total');
    expect(modifierLabel({ type: 'PERCENT_OF_TOTAL', partitionBy: ['proc'] }, label)).toBe('% of total within Process');
    expect(modifierLabel({ type: 'MOVING_AVERAGE', periods: 6 })).toBe('6-period moving average');
    expect(modifierLabel({ type: 'MOVING_AVERAGE' })).toBe(`${DEFAULT_PERIODS}-period moving average`);
    expect(modifierLabel({ type: 'RANK', direction: 'ASC' })).toBe('Rank (lowest first)');
    expect(modifierLabel({ type: 'RUNNING_TOTAL', along: 'created__month' }, label)).toBe('Running total along Created (Month)');
    expect(modifierShortLabel('LAST_YEAR_PERCENT_CHANGE')).toBe('% change vs last year');
  });

  it('gives defaults and the server column suffix', () => {
    expect(defaultModifier('MOVING_AVERAGE')).toEqual({ type: 'MOVING_AVERAGE', periods: DEFAULT_PERIODS });
    expect(defaultModifier('RANK')).toEqual({ type: 'RANK' });
    expect(modifierSuffix('RUNNING_TOTAL')).toBe('__running_total');
    expect(isPercentResult('PERCENT_OF_TOTAL')).toBeTrue();
    expect(isPercentResult('PREVIOUS_PERIOD_PERCENT_CHANGE')).toBeTrue();
    expect(isPercentResult('RANK')).toBeFalse();
    expect(isPeriodComparison('LAST_YEAR_VALUE')).toBeTrue();
    expect(isPeriodComparison('RUNNING_TOTAL')).toBeFalse();
  });

  it('keeps only the options a type takes', () => {
    expect(cleanModifier({ type: 'PERCENT_OF_TOTAL', partitionBy: ['a', ''], along: 'x', periods: 3, direction: 'ASC' })).toEqual({ type: 'PERCENT_OF_TOTAL', partitionBy: ['a'] });
    expect(cleanModifier({ type: 'PERCENT_OF_TOTAL', partitionBy: [] })).toEqual({ type: 'PERCENT_OF_TOTAL' });
    expect(cleanModifier({ type: 'RUNNING_TOTAL', partitionBy: ['a'], along: 'x', direction: 'ASC' })).toEqual({ type: 'RUNNING_TOTAL', along: 'x' });
    expect(cleanModifier({ type: 'RANK', direction: 'ASC' })).toEqual({ type: 'RANK', direction: 'ASC' });
    expect(cleanModifier({ type: 'DENSE_RANK', direction: 'DESC' })).toEqual({ type: 'DENSE_RANK' });
    expect(cleanModifier({ type: 'MOVING_AVERAGE', periods: 1 })).toEqual({ type: 'MOVING_AVERAGE', periods: 2 });
    expect(cleanModifier({ type: 'MOVING_AVERAGE', periods: 999 })).toEqual({ type: 'MOVING_AVERAGE', periods: 366 });
    expect(cleanModifier({ type: 'MOVING_AVERAGE', periods: Number.NaN })).toEqual({ type: 'MOVING_AVERAGE', periods: DEFAULT_PERIODS });
  });

  it('reads stored modifiers defensively', () => {
    expect(normalizeModifier(null)).toBeNull();
    expect(normalizeModifier([])).toBeNull();
    expect(normalizeModifier({ type: 'NOPE' })).toBeNull();
    expect(normalizeModifier({ type: 'RANK', direction: 'ASC', partitionBy: ['a', 3], along: 'x' })).toEqual({ type: 'RANK', direction: 'ASC', partitionBy: ['a'] });
    expect(normalizeModifier({ type: 'MOVING_AVERAGE', periods: 4, direction: 'UP' })).toEqual({ type: 'MOVING_AVERAGE', periods: 4 });
    expect(normalizeModifier({ type: 'RUNNING_TOTAL', along: 'd' })).toEqual({ type: 'RUNNING_TOTAL', along: 'd' });
  });

  it('compares modifiers by the column they produce', () => {
    expect(sameModifierColumn(null, undefined)).toBeTrue();
    expect(sameModifierColumn({ type: 'RANK' }, { type: 'RANK', direction: 'ASC' })).toBeTrue();
    expect(sameModifierColumn({ type: 'RANK' }, null)).toBeFalse();
  });

  it('explains when a type cannot be used', () => {
    const ctx = { numeric: true, dimensions: 1, dateDimensions: 1 };
    expect(modifierUnavailable('RUNNING_TOTAL', ctx)).toBeNull();
    expect(modifierUnavailable('PERCENT_OF_TOTAL', { ...ctx, numeric: false })).toBe('Needs a numeric value');
    expect(modifierUnavailable('RANK', { ...ctx, numeric: false })).toBeNull();
    expect(modifierUnavailable('LAST_YEAR_VALUE', { ...ctx, dateDimensions: 0 })).toBe('Needs a date on the axis');
    expect(modifierUnavailable('MOVING_AVERAGE', { ...ctx, dimensions: 0 })).toBe('Needs a field on the axis');
  });
});
