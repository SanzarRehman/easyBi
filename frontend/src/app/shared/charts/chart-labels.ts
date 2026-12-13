// Labels shared by every chart builder: category / legend values as text, and HTML escaping for tooltips.

import { CellValue, ResultColumn } from '@core/api/models';
import { formatDateValue } from './value-format';

/** The label of a category / legend value (dates by time grain). */
export function categoryLabel(value: CellValue, column: ResultColumn | null): string {
  if (value === null || value === undefined) return '(Blank)';
  if (!column) return String(value);
  if (column.dataType === 'DATE' || column.dataType === 'TIMESTAMP') {
    return column.masked ? String(value) : formatDateValue(String(value), column.timeGrain);
  }
  if (column.dataType === 'BOOLEAN') return value === true || value === 'true' ? 'Yes' : 'No';
  // A top N "Others" row turns a date dimension into text: its dates still read as dates.
  if (column.timeGrain && !column.masked && /^\d{4}-\d{2}-\d{2}/.test(String(value))) return formatDateValue(String(value), column.timeGrain);
  return String(value);
}

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);
}
