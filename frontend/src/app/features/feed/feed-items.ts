import { FeedItem, FeedItemType, FeedSeverity } from '@core/api/models';
import { IconName } from '@shared/components/icon/icons';

/** Feed items of one calendar day (local time), the daily briefing first. */
export interface FeedDay {
  key: string;
  label: string;
  items: FeedItem[];
}

export type SeverityTone = 'success' | 'warning' | 'danger' | 'info';

export const SEVERITY_TONES: Readonly<Record<FeedSeverity, SeverityTone>> = {
  GOOD: 'success',
  WARNING: 'warning',
  CRITICAL: 'danger',
  INFO: 'info',
};

export const SEVERITY_LABELS: Readonly<Record<FeedSeverity, string>> = {
  GOOD: 'Good news',
  WARNING: 'Needs a look',
  CRITICAL: 'Critical',
  INFO: 'For your information',
};

export const TYPE_ICONS: Readonly<Record<FeedItemType, IconName>> = {
  METRIC_CHANGE: 'activity',
  METRIC_RECORD: 'star',
  ROUTINE_ALERT: 'bell',
  ROUTINE_DIGEST: 'repeat',
  DAILY_BRIEFING: 'sun',
  DATA_REFRESH_FAILED: 'database',
  KNOWLEDGE_CHANGE: 'layers',
  DELIVERY_FAILED: 'mail',
};

export const TYPE_LABELS: Readonly<Record<FeedItemType, string>> = {
  METRIC_CHANGE: 'Change',
  METRIC_RECORD: 'New record',
  ROUTINE_ALERT: 'Routine alert',
  ROUTINE_DIGEST: 'Routine result',
  DAILY_BRIEFING: 'Daily briefing',
  DATA_REFRESH_FAILED: 'Data refresh failed',
  KNOWLEDGE_CHANGE: 'Data changed',
  DELIVERY_FAILED: 'Email not delivered',
};

/**
 * The connection named in a DATA_REFRESH_FAILED item ("<connection>: <error>"); the item has no connection id, so
 * the link searches the connections list by name. Null for other items.
 */
export function refreshConnection(item: Pick<FeedItem, 'type' | 'body'>): string | null {
  if (item.type !== 'DATA_REFRESH_FAILED') return null;
  const body = item.body ?? '';
  const at = body.indexOf(': ');
  return at > 0 ? body.slice(0, at).trim() : '';
}

function dayKey(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** "Today", "Yesterday", else "Wednesday, 9 December" (with the year when it is not this year). */
export function dayLabel(date: Date, now: Date = new Date()): string {
  const key = dayKey(date);
  if (key === dayKey(now)) return 'Today';
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  if (key === dayKey(yesterday)) return 'Yesterday';
  return date.toLocaleDateString('en-GB', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    ...(date.getFullYear() === now.getFullYear() ? {} : { year: 'numeric' }),
  });
}

/** Groups items (any order) by local day, newest day first; inside a day the briefing leads, then newest first. */
export function groupByDay(items: readonly FeedItem[], now: Date = new Date()): FeedDay[] {
  const sorted = [...items].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt) || b.id - a.id);
  const days: FeedDay[] = [];
  for (const item of sorted) {
    const date = new Date(item.createdAt);
    const key = dayKey(date);
    const last = days[days.length - 1];
    if (last && last.key === key) {
      last.items.push(item);
    } else {
      days.push({ key, label: dayLabel(date, now), items: [item] });
    }
  }
  return days.map((day) => ({
    ...day,
    items: [...day.items.filter((i) => i.type === 'DAILY_BRIEFING'), ...day.items.filter((i) => i.type !== 'DAILY_BRIEFING')],
  }));
}

/** The "• …" lines of a daily briefing without their bullets; blank lines dropped. */
export function briefingLines(body: string | null): string[] {
  return (body ?? '')
    .split(/\r?\n/)
    .map((line) => line.replace(/^\s*[•\-*]\s*/, '').trim())
    .filter((line) => line.length > 0);
}

const valueFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 2 });
const compactFormat = new Intl.NumberFormat('en-US', { notation: 'compact', maximumFractionDigits: 1 });

/** Metric values: full up to a million, compact above ("1.2M"). */
export function formatMetricValue(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—';
  return Math.abs(value) >= 1_000_000 ? compactFormat.format(value) : valueFormat.format(value);
}

/** "▲ 12.5%", "▼ 3%", "0%"; null when there is no change to show. */
export function formatChange(changePct: number | null | undefined): string | null {
  if (changePct === null || changePct === undefined || Number.isNaN(changePct)) return null;
  const rounded = Math.round(changePct * 10) / 10;
  const size = `${valueFormat.format(Math.abs(rounded))}%`;
  if (rounded > 0) return `▲ ${size}`;
  if (rounded < 0) return `▼ ${size}`;
  return size;
}

/** Words for screen readers: "up 12.5%", "down 3%". */
export function describeChange(changePct: number | null | undefined): string | null {
  if (changePct === null || changePct === undefined || Number.isNaN(changePct)) return null;
  const rounded = Math.round(changePct * 10) / 10;
  const size = `${valueFormat.format(Math.abs(rounded))}%`;
  return rounded > 0 ? `up ${size}` : rounded < 0 ? `down ${size}` : 'unchanged';
}

/** Toast text after "Refresh my feed". */
export function refreshMessage(checked: number, created: number): string {
  const reports = `${checked} report${checked === 1 ? '' : 's'}`;
  const updates = created === 0 ? 'no new updates' : `${created} new update${created === 1 ? '' : 's'}`;
  return `Checked ${reports}, ${updates}.`;
}
