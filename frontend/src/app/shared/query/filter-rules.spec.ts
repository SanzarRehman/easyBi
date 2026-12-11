import { FieldDataType, FilterOperator } from '@core/api/models';
import {
  arity,
  coerceValue,
  defaultOperator,
  describeFilter,
  filterProblem,
  inputType,
  isFilterComplete,
  operatorLabel,
  operatorsFor,
  valuesForOperator,
} from './filter-rules';

describe('filter rules', () => {
  it('offers operators by data type', () => {
    expect(operatorsFor('TEXT')).toContain('CONTAINS');
    expect(operatorsFor('TEXT')).not.toContain('GT');
    expect(operatorsFor('NUMBER')).toContain('BETWEEN');
    expect(operatorsFor('NUMBER')).not.toContain('RELATIVE_DATE');
    expect(operatorsFor('DATE')).toContain('RELATIVE_DATE');
    expect(operatorsFor('TIMESTAMP')[0]).toBe('RELATIVE_DATE');
    expect(operatorsFor('BOOLEAN')).toEqual(['EQ', 'IS_NULL', 'IS_NOT_NULL']);
    expect(operatorsFor('TEXT', true)).toEqual(['IS_NULL', 'IS_NOT_NULL']);
    expect(defaultOperator('TEXT')).toBe('IN');
    expect(defaultOperator('DATE')).toBe('RELATIVE_DATE');
  });

  it('knows how many values each operator takes', () => {
    const cases: [FilterOperator, string][] = [
      ['IS_NULL', 'none'],
      ['IS_NOT_NULL', 'none'],
      ['BETWEEN', 'two'],
      ['IN', 'many'],
      ['NOT_IN', 'many'],
      ['EQ', 'one'],
      ['CONTAINS', 'one'],
      ['RELATIVE_DATE', 'one'],
    ];
    for (const [op, expected] of cases) expect(arity(op)).toBe(expected as ReturnType<typeof arity>);
  });

  it('keeps as many values as the new operator takes', () => {
    expect(valuesForOperator('EQ', ['a', 'b'])).toEqual(['a']);
    expect(valuesForOperator('BETWEEN', [1, 2, 3])).toEqual([1, 2]);
    expect(valuesForOperator('IS_NULL', ['a'])).toEqual([]);
    expect(valuesForOperator('IN', ['a', 'b'])).toEqual(['a', 'b']);
    expect(valuesForOperator('RELATIVE_DATE', ['2024-01-01'])).toEqual([]);
    expect(valuesForOperator('RELATIVE_DATE', ['LAST_7_DAYS'])).toEqual(['LAST_7_DAYS']);
  });

  it('coerces typed values', () => {
    expect(coerceValue('1,250.5', 'NUMBER')).toBe(1250.5);
    expect(coerceValue('abc', 'NUMBER')).toBeNull();
    expect(coerceValue(3, 'NUMBER')).toBe(3);
    expect(coerceValue('yes', 'BOOLEAN')).toBeTrue();
    expect(coerceValue('0', 'BOOLEAN')).toBeFalse();
    expect(coerceValue('maybe', 'BOOLEAN')).toBeNull();
    expect(coerceValue(true, 'BOOLEAN')).toBeTrue();
    expect(coerceValue('2026-03-04T10:00', 'DATE')).toBe('2026-03-04');
    expect(coerceValue('03/04/2026', 'DATE')).toBeNull();
    expect(coerceValue('2026-03-04T10:00', 'TIMESTAMP')).toBe('2026-03-04T10:00');
    expect(coerceValue('  north ', 'TEXT')).toBe('north');
    expect(coerceValue('', 'TEXT')).toBeNull();
    expect(coerceValue(null, 'TEXT')).toBeNull();
  });

  it('explains incomplete filters', () => {
    const p = (operator: FilterOperator, values: (string | number)[], type: FieldDataType = 'TEXT') => filterProblem({ operator, values }, type);
    expect(p('IS_NULL', [])).toBeNull();
    expect(p('EQ', [])).toBe('Enter a value');
    expect(p('EQ', ['x'], 'NUMBER')).toBe('Not a valid number');
    expect(p('EQ', [5], 'NUMBER')).toBeNull();
    expect(p('BETWEEN', [1], 'NUMBER')).toBe('Enter both values');
    expect(p('BETWEEN', [9, 1], 'NUMBER')).toBe('The first value must not be after the second');
    expect(p('BETWEEN', ['2026-01-01', '2026-02-01'], 'DATE')).toBeNull();
    expect(p('IN', [])).toBe('Choose at least one value');
    expect(p('IN', ['a'])).toBeNull();
    expect(p('RELATIVE_DATE', ['SOMETIME'], 'DATE')).toBe('Choose a period');
    expect(p('RELATIVE_DATE', ['THIS_YEAR'], 'DATE')).toBeNull();
    expect(isFilterComplete({ operator: 'IN', values: Array.from({ length: 1001 }, (_, i) => i) }, 'NUMBER')).toBeFalse();
  });

  it('describes filters in plain language', () => {
    expect(describeFilter({ operator: 'IN', values: ['N', 'S', 'E', 'W'] }, 'Region', 'TEXT')).toBe('Region is one of N, S, E and 1 more');
    expect(describeFilter({ operator: 'RELATIVE_DATE', values: ['LAST_30_DAYS'] }, 'Created', 'DATE')).toBe('Created is last 30 days');
    expect(describeFilter({ operator: 'BETWEEN', values: [1, 5] }, 'Qty', 'NUMBER')).toBe('Qty is between 1 and 5');
    expect(describeFilter({ operator: 'IS_NULL', values: [] }, 'Owner', 'TEXT')).toBe('Owner is empty');
    expect(describeFilter({ operator: 'GT', values: ['2026-01-01'] }, 'Due', 'DATE')).toBe('Due is after 2026-01-01');
    expect(describeFilter({ operator: 'EQ', values: [] }, 'X', 'TEXT')).toBe('X is …');
  });

  it('labels operators and inputs per type', () => {
    expect(operatorLabel('LT', 'DATE')).toBe('is before');
    expect(operatorLabel('LT', 'NUMBER')).toBe('is less than');
    expect(inputType('NUMBER')).toBe('number');
    expect(inputType('DATE')).toBe('date');
    expect(inputType('TIMESTAMP')).toBe('datetime-local');
    expect(inputType('BOOLEAN')).toBe('text');
  });
});
