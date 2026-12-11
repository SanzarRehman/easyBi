import { ResultColumn } from '@core/api/models';
import { formatAxisNumber, formatCell, formatDateValue, formatNumber, isNumericColumn, toNumber } from './value-format';
import { NumberFormatOptions } from './visual-options';

const auto: NumberFormatOptions = { style: 'auto', decimals: null, currency: 'USD' };

function col(patch: Partial<ResultColumn>): ResultColumn {
  return { name: 'c', label: 'C', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'c', aggregation: null, timeGrain: null, ...patch };
}

describe('value format', () => {
  it('reads numbers from JSON numbers and numeric strings', () => {
    expect(toNumber(5)).toBe(5);
    expect(toNumber('50.0000000000000000')).toBe(50);
    expect(toNumber('abc')).toBeNull();
    expect(toNumber(null)).toBeNull();
    expect(toNumber(true)).toBe(1);
    expect(toNumber(Infinity)).toBeNull();
  });

  it('formats numbers by style', () => {
    expect(formatNumber(1234, auto)).toBe('1,234');
    expect(formatNumber(1234.567, auto)).toBe('1,234.6');
    expect(formatNumber(1.234, auto)).toBe('1.23');
    expect(formatNumber(1234.5, { ...auto, style: 'number', decimals: 2 })).toBe('1,234.50');
    expect(formatNumber(1_250_000, { ...auto, style: 'compact' })).toBe('1.3M');
    expect(formatNumber(0.256, { ...auto, style: 'percent' })).toBe('25.6%');
    expect(formatNumber(12.5, { ...auto, style: 'currency', currency: 'EUR' })).toBe('€12.50');
    expect(formatNumber(null, auto)).toBe('—');
  });

  it('follows the field format in auto mode', () => {
    expect(formatNumber(9.5, auto, 'CURRENCY')).toBe('$9.50');
    expect(formatNumber(0.5, auto, 'PERCENT')).toBe('50%');
  });

  it('shortens big axis numbers', () => {
    expect(formatAxisNumber(25_000, auto)).toBe('25K');
    expect(formatAxisNumber(250, auto)).toBe('250');
    expect(formatAxisNumber(0.5, auto, 'PERCENT')).toBe('50%');
  });

  it('formats dates by time grain', () => {
    expect(formatDateValue('2026-10-01', 'MONTH')).toBe('Oct 2026');
    expect(formatDateValue('2026-10-01', 'QUARTER')).toBe('Q4 2026');
    expect(formatDateValue('2026-10-01', 'YEAR')).toBe('2026');
    expect(formatDateValue('2026-10-05', 'WEEK')).toBe('Week of 5 Oct 2026');
    expect(formatDateValue('2026-10-05', 'DAY')).toBe('5 Oct 2026');
    expect(formatDateValue('2026-10-05T14:07:00', null, true)).toBe('5 Oct 2026, 14:07');
    expect(formatDateValue('2026-10-05T14:07:00', null)).toBe('5 Oct 2026');
    expect(formatDateValue('not a date', 'DAY')).toBe('not a date');
  });

  it('formats any cell', () => {
    expect(formatCell(null, col({}), auto)).toBe('—');
    expect(formatCell(1500, col({}), auto)).toBe('1,500');
    expect(formatCell('••••12', col({ masked: true }), auto)).toBe('••••12');
    expect(formatCell('2026-01-01', col({ dataType: 'DATE', timeGrain: 'MONTH' }), auto)).toBe('Jan 2026');
    expect(formatCell('2026-01-01T09:30:00', col({ dataType: 'TIMESTAMP' }), auto)).toBe('1 Jan 2026, 09:30');
    expect(formatCell(true, col({ dataType: 'BOOLEAN' }), auto)).toBe('Yes');
    expect(formatCell(false, col({ dataType: 'BOOLEAN' }), auto)).toBe('No');
    expect(formatCell('North', col({ dataType: 'TEXT' }), auto)).toBe('North');
    expect(isNumericColumn(col({}))).toBeTrue();
    expect(isNumericColumn(col({ masked: true }))).toBeFalse();
  });
});
