import { ConditionOperator, DayOfWeek, RoutineCondition, RoutineFrequency, RoutineRequest, RoutineRun, RoutineSchedule, RoutineView } from '@core/api/models';
import { formatAgo } from '@shared/pipes/format';

export const MAX_ROUTINES = 20;

export const FREQUENCIES: readonly { value: RoutineFrequency; label: string }[] = [
  { value: 'HOURLY', label: 'Every hour' },
  { value: 'DAILY', label: 'Every day' },
  { value: 'WEEKLY', label: 'Every week' },
];

export const DAYS: readonly { value: DayOfWeek; label: string }[] = [
  { value: 'MONDAY', label: 'Monday' },
  { value: 'TUESDAY', label: 'Tuesday' },
  { value: 'WEDNESDAY', label: 'Wednesday' },
  { value: 'THURSDAY', label: 'Thursday' },
  { value: 'FRIDAY', label: 'Friday' },
  { value: 'SATURDAY', label: 'Saturday' },
  { value: 'SUNDAY', label: 'Sunday' },
];

export const OPERATORS: readonly { value: ConditionOperator; label: string }[] = [
  { value: 'GT', label: 'is above' },
  { value: 'GTE', label: 'is at least' },
  { value: 'LT', label: 'is below' },
  { value: 'LTE', label: 'is at most' },
  { value: 'CHANGE_PCT_GT', label: 'change % is above' },
  { value: 'CHANGE_PCT_LT', label: 'change % is below' },
];

const number = new Intl.NumberFormat('en-US', { maximumFractionDigits: 4 });

function dayLabel(day: DayOfWeek | null | undefined): string {
  return DAYS.find((d) => d.value === day)?.label ?? 'Monday';
}

/** "Daily at 09:00 (Asia/Dhaka)", "Weekly on Monday at 08:00", "Every hour at :15". */
export function describeSchedule(schedule: RoutineSchedule): string {
  const time = schedule.time || '08:00';
  const zone = schedule.timezone ? ` (${schedule.timezone})` : '';
  switch (schedule.frequency) {
    case 'HOURLY':
      return `Every hour at :${time.slice(-2)}`;
    case 'WEEKLY':
      return `Weekly on ${dayLabel(schedule.dayOfWeek)} at ${time}${zone}`;
    default:
      return `Daily at ${time}${zone}`;
  }
}

/** A result column name in words: "row_count" → "Row count", "amount__sum" → "Sum of amount". */
export function measureLabel(name: string): string {
  const [base, aggregation] = name.split('__');
  const words = (base || name).replace(/_/g, ' ').trim();
  const sentence = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);
  if (!aggregation) return sentence(words);
  const agg: Record<string, string> = { sum: 'Sum of', avg: 'Average', min: 'Lowest', max: 'Highest', count: 'Count of', count_distinct: 'Distinct' };
  return `${agg[aggregation.toLowerCase()] ?? sentence(aggregation.replace(/_/g, ' '))} ${words}`;
}

/**
 * "Row count above 40", "Row count rises by more than 10%" (changes are compared with the last successful run). `label` is the measure's label when known (from the
 * report's result), else the column name is put in words.
 */
export function describeCondition(condition: RoutineCondition | null | undefined, label?: string | null): string {
  if (!condition) return 'No condition: posts every result to your feed';
  const name = label || measureLabel(condition.measure);
  const t = number.format(condition.threshold);
  switch (condition.operator) {
    case 'GT':
      return `${name} above ${t}`;
    case 'GTE':
      return `${name} at least ${t}`;
    case 'LT':
      return `${name} below ${t}`;
    case 'LTE':
      return `${name} at most ${t}`;
    case 'CHANGE_PCT_GT':
      return condition.threshold >= 0 ? `${name} rises by more than ${t}%` : `${name} changes by more than ${t}%`;
    case 'CHANGE_PCT_LT':
      return condition.threshold <= 0
        ? `${name} falls by more than ${number.format(-condition.threshold)}%`
        : `${name} changes by less than ${t}%`;
  }
}

/** Future times as "in 3 h", past ones as "5 min ago". */
export function formatWhen(iso: string | null | undefined, now: Date = new Date()): string {
  if (!iso) return '—';
  const then = new Date(iso);
  if (Number.isNaN(then.getTime())) return '—';
  const seconds = Math.round((then.getTime() - now.getTime()) / 1000);
  if (seconds <= 0) return formatAgo(iso, now);
  if (seconds < 60) return 'in under a minute';
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) return `in ${minutes} min`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `in ${hours} h`;
  const days = Math.round(hours / 24);
  return `in ${days} day${days === 1 ? '' : 's'}`;
}

/** The full request for a routine as it is, with changes on top (PUT replaces everything). */
export function toRequest(view: RoutineView, patch: Partial<RoutineRequest> = {}): RoutineRequest {
  return {
    name: view.name,
    reportId: view.reportId,
    schedule: { ...view.schedule },
    condition: view.condition ? { ...view.condition } : null,
    enabled: view.enabled,
    email: view.email ?? false,
    recipientIds: view.email ? (view.recipients ?? []).map((r) => r.userId) : null,
    ...patch,
  };
}

/** Toast text for a manual run: what happened, in the user's words. */
export function runMessage(run: RoutineRun): { kind: 'success' | 'warning' | 'error'; text: string } {
  if (run.status === 'FAILED') {
    return { kind: 'error', text: `The run failed: ${run.error || 'no reason given'}.` };
  }
  const value = run.value === null ? null : number.format(run.value);
  if (run.conditionMet === true) {
    const emailed = run.emailNote ? ` Email: ${run.emailNote}.` : '';
    return { kind: 'warning', text: `Condition met${value === null ? '' : `: the value is ${value}`}. An alert is in your feed.${emailed}` };
  }
  if (run.conditionMet === false) {
    const emailed = run.emailsSent ? ` Email: ${run.emailNote}.` : '';
    return { kind: 'success', text: `Checked${value === null ? '' : `: the value is ${value}`}. The condition is not met.${emailed}` };
  }
  const rows = run.rowCount === null ? '' : ` (${run.rowCount} row${run.rowCount === 1 ? '' : 's'})`;
  return { kind: 'success', text: `Ran${rows}. The result is in your feed.` };
}

/** "55 ms", "1.2 s". */
export function formatMillis(ms: number | null | undefined): string {
  if (ms === null || ms === undefined) return '—';
  return ms < 1000 ? `${ms} ms` : `${(ms / 1000).toFixed(1)} s`;
}

export function formatValue(value: number | null | undefined): string {
  return value === null || value === undefined ? '—' : number.format(value);
}

/** The browser's time zone, e.g. "Europe/Berlin" (UTC when the browser does not say). */
export function browserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  } catch {
    return 'UTC';
  }
}

/** Every IANA time zone the browser knows, for the time zone field's suggestions. */
export function timeZones(): string[] {
  const intl = Intl as unknown as { supportedValuesOf?: (key: string) => string[] };
  try {
    return intl.supportedValuesOf ? intl.supportedValuesOf('timeZone') : [browserTimeZone()];
  } catch {
    return [browserTimeZone()];
  }
}
