// Display formatting of query results: numbers by the visual's number format (or the field's own format), dates
// by time grain. Pure, locale en-US / en-GB like the rest of the app.

import { CellValue, FieldFormat, ResultColumn, TimeGrain } from '@core/api/models';
import { NumberFormatOptions } from './visual-options';

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

export function toNumber(value: CellValue | undefined): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null;
  if (typeof value === 'string' && value.trim() !== '') {
    const n = Number(value);
    return Number.isFinite(n) ? n : null;
  }
  if (typeof value === 'boolean') return value ? 1 : 0;
  return null;
}

const cache = new Map<string, Intl.NumberFormat>();
function nf(key: string, options: Intl.NumberFormatOptions): Intl.NumberFormat {
  let f = cache.get(key);
  if (!f) {
    f = new Intl.NumberFormat('en-US', options);
    cache.set(key, f);
  }
  return f;
}

/** Number with the visual's format; `auto` follows the field format (CURRENCY, PERCENT as a ratio, NUMBER). */
export function formatNumber(value: number | null, format: NumberFormatOptions, fieldFormat?: FieldFormat | null): string {
  if (value === null || !Number.isFinite(value)) return '—';
  let style = format.style;
  if (style === 'auto') {
    style = fieldFormat === 'CURRENCY' ? 'currency' : fieldFormat === 'PERCENT' ? 'percent' : 'number';
  }
  const d = format.decimals;
  switch (style) {
    case 'compact':
      return nf(`c${d}`, { notation: 'compact', maximumFractionDigits: d ?? 1, minimumFractionDigits: d ?? 0 }).format(value);
    case 'percent':
      return nf(`p${d}`, { style: 'percent', maximumFractionDigits: d ?? 1, minimumFractionDigits: d ?? 0 }).format(value);
    case 'currency':
      return nf(`$${format.currency}${d}`, {
        style: 'currency',
        currency: format.currency,
        maximumFractionDigits: d ?? 2,
        minimumFractionDigits: d ?? 2,
      }).format(value);
    default: {
      const auto = d === null ? (Number.isInteger(value) ? 0 : Math.abs(value) < 10 ? 2 : 1) : d;
      return nf(`n${auto}-${d ?? 0}`, { maximumFractionDigits: auto, minimumFractionDigits: d ?? 0 }).format(value);
    }
  }
}

/** Short axis label for big numbers (1.2K, 3.4M) unless the format asks for something else. */
export function formatAxisNumber(value: number, format: NumberFormatOptions, fieldFormat?: FieldFormat | null): string {
  if (format.style === 'auto' && fieldFormat !== 'PERCENT' && fieldFormat !== 'CURRENCY' && Math.abs(value) >= 10_000) {
    return nf('axis', { notation: 'compact', maximumFractionDigits: 1 }).format(value);
  }
  return formatNumber(value, { ...format, decimals: format.decimals ?? (Number.isInteger(value) ? 0 : null) }, fieldFormat);
}

function parseDate(iso: string): Date | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2}))?)?/.exec(iso);
  if (!m) return null;
  const d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3], m[4] ? +m[4] : 0, m[5] ? +m[5] : 0, m[6] ? +m[6] : 0));
  return Number.isNaN(d.getTime()) ? null : d;
}

/** "Oct 2026", "Q4 2026", "2026", "5 Oct 2026", "Week of 5 Oct 2026"; times as "5 Oct 2026, 14:05". */
export function formatDateValue(value: string, grain: TimeGrain | null, withTime = false): string {
  const d = parseDate(value);
  if (!d) return value;
  const day = d.getUTCDate();
  const month = MONTHS[d.getUTCMonth()];
  const year = d.getUTCFullYear();
  switch (grain) {
    case 'YEAR':
      return String(year);
    case 'QUARTER':
      return `Q${Math.floor(d.getUTCMonth() / 3) + 1} ${year}`;
    case 'MONTH':
      return `${month} ${year}`;
    case 'WEEK':
      return `Week of ${day} ${month} ${year}`;
    case 'DAY':
      return `${day} ${month} ${year}`;
    default: {
      const date = `${day} ${month} ${year}`;
      if (!withTime || !/[T ]\d{2}:\d{2}/.test(value)) return date;
      const hh = String(d.getUTCHours()).padStart(2, '0');
      const mm = String(d.getUTCMinutes()).padStart(2, '0');
      return `${date}, ${hh}:${mm}`;
    }
  }
}

/** Any result cell as display text. */
export function formatCell(value: CellValue | undefined, column: ResultColumn, format: NumberFormatOptions): string {
  if (value === null || value === undefined) return '—';
  if (column.masked) return String(value);
  switch (column.dataType) {
    case 'NUMBER':
      return formatNumber(toNumber(value), format, column.format);
    case 'DATE':
      return formatDateValue(String(value), column.timeGrain);
    case 'TIMESTAMP':
      return formatDateValue(String(value), column.timeGrain, !column.timeGrain);
    case 'BOOLEAN':
      return value === true || value === 'true' ? 'Yes' : 'No';
    default:
      return String(value);
  }
}

export function isNumericColumn(column: ResultColumn): boolean {
  return column.dataType === 'NUMBER' && !column.masked;
}
