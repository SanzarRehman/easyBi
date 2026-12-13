import { FieldDataType, FilterOperator, FilterValue } from '@core/api/models';
import { SubscriptionSchedule, SubscriptionView } from '@core/api/delivery-models';
import { describeFilter } from '@shared/query/filter-rules';
import { DAYS, describeSchedule } from '@features/routines/routine-text';

/** "Region is NORTH, SOUTH and 4 more", as the filter bar words a filter. */
export function filterLine(label: string, operator: FilterOperator, values: readonly FilterValue[], dataType: FieldDataType = 'TEXT'): string {
  return describeFilter({ operator, values: [...values] }, label, dataType);
}

/** "Exported 2026-12-13 14:05" in the browser's time zone. */
export function exportedLine(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `Exported ${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`;
}

/** The header lines under the title: the export time, then the filters (or "No filters"). */
export function headerLines(filters: readonly string[], now: Date = new Date()): string[] {
  return [exportedLine(now), filters.length ? `Filters: ${filters.join('; ')}` : 'No filters'];
}

/** A file name from an item name: "Sales by region" → "sales-by-region.pdf". */
export function fileName(name: string, extension: string, fallback = 'export'): string {
  const slug = name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 80);
  return `${slug || fallback}.${extension}`;
}

function ordinal(n: number): string {
  const tens = n % 100;
  if (tens >= 11 && tens <= 13) return `${n}th`;
  return `${n}${['th', 'st', 'nd', 'rd'][n % 10] ?? 'th'}`;
}

/** As for routines, plus "Monthly on the 1st at 08:00 (Europe/Berlin)". */
export function describeSubscriptionSchedule(schedule: SubscriptionSchedule): string {
  if (schedule.frequency === 'MONTHLY') {
    const zone = schedule.timezone ? ` (${schedule.timezone})` : '';
    const day = schedule.dayOfMonth ?? 1;
    const last = day >= 29 ? ' (or the last day)' : '';
    return `Monthly on the ${ordinal(day)}${last} at ${schedule.time || '08:00'}${zone}`;
  }
  return describeSchedule({ ...schedule, frequency: schedule.frequency });
}

export const SUBSCRIPTION_FREQUENCIES = [
  { value: 'DAILY', label: 'Every day' },
  { value: 'WEEKLY', label: 'Every week' },
  { value: 'MONTHLY', label: 'Every month' },
  { value: 'HOURLY', label: 'Every hour' },
] as const;

export { DAYS };

/** "3 recipients", "Only you", "You and 2 others". */
export function recipientSummary(s: Pick<SubscriptionView, 'recipients'>, myId: number | null): string {
  const n = s.recipients.length;
  const me = myId !== null && s.recipients.some((r) => r.userId === myId);
  if (me && n === 1) return 'Only you';
  if (me) return `You and ${n - 1} ${n - 1 === 1 ? 'other' : 'others'}`;
  return `${n} ${n === 1 ? 'recipient' : 'recipients'}`;
}
