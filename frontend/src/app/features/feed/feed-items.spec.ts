import { briefingLines, dayLabel, describeChange, formatChange, formatMetricValue, groupByDay, refreshMessage } from './feed-items';
import { feedItem } from './testing/feed-fixtures';

describe('feed items', () => {
  const now = new Date(2026, 11, 11, 15, 0);

  it('labels days as Today, Yesterday or a date', () => {
    expect(dayLabel(new Date(2026, 11, 11, 1, 0), now)).toBe('Today');
    expect(dayLabel(new Date(2026, 11, 10, 23, 0), now)).toBe('Yesterday');
    expect(dayLabel(new Date(2026, 11, 7, 9, 0), now)).toBe('Monday 7 December');
    expect(dayLabel(new Date(2025, 0, 2, 9, 0), now)).toContain('2025');
    // Yesterday across a month boundary
    expect(dayLabel(new Date(2026, 10, 30, 12), new Date(2026, 11, 1, 8))).toBe('Yesterday');
  });

  it('groups by day, newest first, with the daily briefing leading its day', () => {
    const items = [
      feedItem({ id: 1, createdAt: new Date(2026, 11, 10, 9).toISOString() }),
      feedItem({ id: 2, type: 'DAILY_BRIEFING', createdAt: new Date(2026, 11, 11, 6).toISOString() }),
      feedItem({ id: 3, createdAt: new Date(2026, 11, 11, 10).toISOString() }),
      feedItem({ id: 4, createdAt: new Date(2026, 11, 11, 10).toISOString() }),
    ];
    const days = groupByDay(items, now);
    expect(days.map((d) => d.label)).toEqual(['Today', 'Yesterday']);
    expect(days[0].items.map((i) => i.id)).toEqual([2, 4, 3]);
    expect(days[1].items.map((i) => i.id)).toEqual([1]);
    expect(groupByDay([], now)).toEqual([]);
    expect(items.map((i) => i.id)).toEqual([1, 2, 3, 4]); // input untouched
  });

  it('reads the bullet lines of a briefing', () => {
    expect(briefingLines('• Open tasks check: Row Count is 45\n\n• Sales up 3%\n- plain dash')).toEqual([
      'Open tasks check: Row Count is 45',
      'Sales up 3%',
      'plain dash',
    ]);
    expect(briefingLines(null)).toEqual([]);
  });

  it('formats metric values and changes', () => {
    expect(formatMetricValue(45)).toBe('45');
    expect(formatMetricValue(1234.567)).toBe('1,234.57');
    expect(formatMetricValue(2_500_000)).toBe('2.5M');
    expect(formatMetricValue(null)).toBe('—');
    expect(formatChange(12.54)).toBe('▲ 12.5%');
    expect(formatChange(-3)).toBe('▼ 3%');
    expect(formatChange(0.01)).toBe('0%');
    expect(formatChange(null)).toBeNull();
    expect(describeChange(12.54)).toBe('up 12.5%');
    expect(describeChange(-3)).toBe('down 3%');
    expect(describeChange(0)).toBe('unchanged');
    expect(describeChange(undefined)).toBeNull();
  });

  it('words the refresh result', () => {
    expect(refreshMessage(2, 3)).toBe('Checked 2 reports, 3 new updates.');
    expect(refreshMessage(1, 1)).toBe('Checked 1 report, 1 new update.');
    expect(refreshMessage(0, 0)).toBe('Checked 0 reports, no new updates.');
  });
});
