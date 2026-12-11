// Which filter operators each data type offers, how many values each needs, value coercion and plain-language
// descriptions. Shared by the report filter pane and the dashboard filter bar.

import { CellValue, FieldDataType, FilterOperator, FilterValue, QueryFilter, RELATIVE_PERIODS, RelativePeriod } from '@core/api/models';

export type Arity = 'none' | 'one' | 'two' | 'many';

export const OPERATOR_LABELS: Record<FilterOperator, string> = {
  EQ: 'is',
  NEQ: 'is not',
  GT: 'is greater than',
  GTE: 'is at least',
  LT: 'is less than',
  LTE: 'is at most',
  IN: 'is one of',
  NOT_IN: 'is not one of',
  BETWEEN: 'is between',
  CONTAINS: 'contains',
  STARTS_WITH: 'starts with',
  IS_NULL: 'is empty',
  IS_NOT_NULL: 'is not empty',
  RELATIVE_DATE: 'is in the',
};

const DATE_OPERATOR_LABELS: Partial<Record<FilterOperator, string>> = {
  GT: 'is after',
  GTE: 'is on or after',
  LT: 'is before',
  LTE: 'is on or before',
};

export const RELATIVE_PERIOD_LABELS: Record<RelativePeriod, string> = {
  TODAY: 'Today',
  YESTERDAY: 'Yesterday',
  LAST_7_DAYS: 'Last 7 days',
  LAST_30_DAYS: 'Last 30 days',
  LAST_90_DAYS: 'Last 90 days',
  LAST_12_MONTHS: 'Last 12 months',
  THIS_WEEK: 'This week',
  THIS_MONTH: 'This month',
  THIS_QUARTER: 'This quarter',
  THIS_YEAR: 'This year',
  PREVIOUS_WEEK: 'Previous week',
  PREVIOUS_MONTH: 'Previous month',
  PREVIOUS_QUARTER: 'Previous quarter',
  PREVIOUS_YEAR: 'Previous year',
};

const BY_TYPE: Record<FieldDataType, readonly FilterOperator[]> = {
  TEXT: ['IN', 'NOT_IN', 'EQ', 'NEQ', 'CONTAINS', 'STARTS_WITH', 'IS_NULL', 'IS_NOT_NULL'],
  NUMBER: ['EQ', 'NEQ', 'GT', 'GTE', 'LT', 'LTE', 'BETWEEN', 'IN', 'NOT_IN', 'IS_NULL', 'IS_NOT_NULL'],
  DATE: ['RELATIVE_DATE', 'BETWEEN', 'EQ', 'GT', 'GTE', 'LT', 'LTE', 'IS_NULL', 'IS_NOT_NULL'],
  TIMESTAMP: ['RELATIVE_DATE', 'BETWEEN', 'GT', 'GTE', 'LT', 'LTE', 'IS_NULL', 'IS_NOT_NULL'],
  BOOLEAN: ['EQ', 'IS_NULL', 'IS_NOT_NULL'],
};

/** Operators for a field; masked fields can only be tested for empty values. */
export function operatorsFor(dataType: FieldDataType, masked = false): readonly FilterOperator[] {
  return masked ? ['IS_NULL', 'IS_NOT_NULL'] : BY_TYPE[dataType] ?? BY_TYPE.TEXT;
}

export function defaultOperator(dataType: FieldDataType, masked = false): FilterOperator {
  return operatorsFor(dataType, masked)[0];
}

export function operatorLabel(operator: FilterOperator, dataType?: FieldDataType): string {
  if (dataType === 'DATE' || dataType === 'TIMESTAMP') {
    return DATE_OPERATOR_LABELS[operator] ?? OPERATOR_LABELS[operator];
  }
  return OPERATOR_LABELS[operator];
}

export function arity(operator: FilterOperator): Arity {
  switch (operator) {
    case 'IS_NULL':
    case 'IS_NOT_NULL':
      return 'none';
    case 'BETWEEN':
      return 'two';
    case 'IN':
    case 'NOT_IN':
      return 'many';
    default:
      return 'one';
  }
}

/** Values kept when the operator changes (as many as the new operator takes). */
export function valuesForOperator(operator: FilterOperator, values: readonly FilterValue[]): FilterValue[] {
  switch (arity(operator)) {
    case 'none':
      return [];
    case 'one':
      return operator === 'RELATIVE_DATE' ? (RELATIVE_PERIODS.includes(values[0] as RelativePeriod) ? [values[0]] : []) : values.slice(0, 1);
    case 'two':
      return values.slice(0, 2);
    default:
      return [...values];
  }
}

/** A typed value from what the user typed or picked; null when it is not valid for the type. */
export function coerceValue(raw: CellValue | undefined, dataType: FieldDataType): FilterValue | null {
  if (raw === null || raw === undefined) return null;
  const text = String(raw).trim();
  if (text === '') return null;
  switch (dataType) {
    case 'NUMBER': {
      const n = typeof raw === 'number' ? raw : Number(text.replace(/,/g, ''));
      return Number.isFinite(n) ? n : null;
    }
    case 'BOOLEAN':
      if (typeof raw === 'boolean') return raw;
      return /^(true|yes|1)$/i.test(text) ? true : /^(false|no|0)$/i.test(text) ? false : null;
    case 'DATE':
      return /^\d{4}-\d{2}-\d{2}/.test(text) && !Number.isNaN(Date.parse(text.slice(0, 10))) ? text.slice(0, 10) : null;
    case 'TIMESTAMP':
      return !Number.isNaN(Date.parse(text)) && /^\d{4}-\d{2}-\d{2}/.test(text) ? text : null;
    default:
      return text;
  }
}

/** Why the filter cannot run, or null when it has the values its operator needs. */
export function filterProblem(filter: Pick<QueryFilter, 'operator' | 'values'>, dataType: FieldDataType): string | null {
  const values = filter.values;
  switch (arity(filter.operator)) {
    case 'none':
      return null;
    case 'one':
      if (values.length !== 1) return 'Enter a value';
      if (filter.operator === 'RELATIVE_DATE') {
        return RELATIVE_PERIODS.includes(values[0] as RelativePeriod) ? null : 'Choose a period';
      }
      return coerceValue(values[0], dataType) === null ? `Not a valid ${typeName(dataType)}` : null;
    case 'two':
      if (values.length !== 2) return 'Enter both values';
      if (values.some((v) => coerceValue(v, dataType) === null)) return `Not a valid ${typeName(dataType)}`;
      return compare(values[0], values[1], dataType) > 0 ? 'The first value must not be after the second' : null;
    default:
      if (!values.length) return 'Choose at least one value';
      return values.length > 1000 ? 'At most 1,000 values' : null;
  }
}

export function isFilterComplete(filter: Pick<QueryFilter, 'operator' | 'values'>, dataType: FieldDataType): boolean {
  return filterProblem(filter, dataType) === null;
}

function typeName(dataType: FieldDataType): string {
  return dataType === 'NUMBER' ? 'number' : dataType === 'BOOLEAN' ? 'true / false value' : dataType === 'TEXT' ? 'value' : 'date';
}

function compare(a: FilterValue, b: FilterValue, dataType: FieldDataType): number {
  if (dataType === 'NUMBER') return Number(a) - Number(b);
  return String(a).localeCompare(String(b));
}

/** "Region is one of NORTH, SOUTH", "Created is in the last 30 days". */
export function describeFilter(filter: Pick<QueryFilter, 'operator' | 'values'>, label: string, dataType: FieldDataType): string {
  const op = operatorLabel(filter.operator, dataType);
  const values = filter.values;
  switch (arity(filter.operator)) {
    case 'none':
      return `${label} ${op}`;
    case 'two':
      return `${label} ${op} ${values[0] ?? '…'} and ${values[1] ?? '…'}`;
    case 'many': {
      const shown = values.slice(0, 3).map(String).join(', ');
      const more = values.length > 3 ? ` and ${values.length - 3} more` : '';
      return `${label} ${op} ${shown || '…'}${more}`;
    }
    default:
      if (filter.operator === 'RELATIVE_DATE') {
        const period = RELATIVE_PERIOD_LABELS[values[0] as RelativePeriod];
        return period ? `${label} is ${period.toLowerCase()}` : `${label} is in …`;
      }
      return `${label} ${op} ${values[0] ?? '…'}`;
  }
}

/** Input type for a value editor. */
export function inputType(dataType: FieldDataType): 'number' | 'date' | 'datetime-local' | 'text' {
  return dataType === 'NUMBER' ? 'number' : dataType === 'DATE' ? 'date' : dataType === 'TIMESTAMP' ? 'datetime-local' : 'text';
}
