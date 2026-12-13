import { describeSubscriptionSchedule, exportedLine, fileName, filterLine, headerLines, recipientSummary } from './delivery-text';
import { pageSlices } from './page-layout';

describe('delivery text', () => {
  it('words filters as the filter bar does', () => {
    expect(filterLine('Region', 'IN', ['NORTH', 'SOUTH'])).toBe('Region is one of NORTH, SOUTH');
    expect(filterLine('Amount', 'BETWEEN', [1, 5], 'NUMBER')).toContain('1 and 5');
    expect(filterLine('Day', 'RELATIVE_DATE', ['LAST_7_DAYS'], 'DATE')).toBe('Day is last 7 days');
  });

  it('dates the export and lists the filters', () => {
    const now = new Date(2026, 11, 3, 9, 5);
    expect(exportedLine(now)).toBe('Exported 2026-12-03 09:05');
    expect(headerLines([], now)).toEqual(['Exported 2026-12-03 09:05', 'No filters']);
    expect(headerLines(['A', 'B'], now)[1]).toBe('Filters: A; B');
  });

  it('makes file names from item names', () => {
    expect(fileName('Sales by Region (EU)', 'pdf')).toBe('sales-by-region-eu.pdf');
    expect(fileName('***', 'png')).toBe('export.png');
  });

  it('describes monthly schedules and falls back to the routine wording', () => {
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '08:00', dayOfMonth: 1, timezone: 'UTC' })).toBe('Monthly on the 1st at 08:00 (UTC)');
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '', dayOfMonth: 31 })).toBe('Monthly on the 31st (or the last day) at 08:00');
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '07:00', dayOfMonth: 12 })).toContain('12th');
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '07:00', dayOfMonth: 22 })).toContain('22nd');
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '07:00', dayOfMonth: 3 })).toContain('3rd');
    expect(describeSubscriptionSchedule({ frequency: 'MONTHLY', time: '07:00', dayOfMonth: null })).toContain('1st');
    expect(describeSubscriptionSchedule({ frequency: 'DAILY', time: '09:00', timezone: 'UTC' })).toBe('Daily at 09:00 (UTC)');
  });

  it('sums up recipients from the caller’s side', () => {
    const r = (userId: number) => ({ userId, username: 'u' + userId, displayName: null, hasEmail: true });
    expect(recipientSummary({ recipients: [r(1)] }, 1)).toBe('Only you');
    expect(recipientSummary({ recipients: [r(1), r(2)] }, 1)).toBe('You and 1 other');
    expect(recipientSummary({ recipients: [r(1), r(2), r(3)] }, 1)).toBe('You and 2 others');
    expect(recipientSummary({ recipients: [r(2)] }, 1)).toBe('1 recipient');
    expect(recipientSummary({ recipients: [r(2), r(3)] }, null)).toBe('2 recipients');
  });
});

describe('pageSlices', () => {
  it('cuts at full pages without break candidates', () => {
    expect(pageSlices(250, 100)).toEqual([
      [0, 100],
      [100, 200],
      [200, 250],
    ]);
  });

  it('cuts below a tile when one ends on the page', () => {
    expect(pageSlices(250, 100, [80, 90, 170, 250])).toEqual([
      [0, 90],
      [90, 170],
      [170, 250],
    ]);
  });

  it('ignores a tile end too near the top of the page', () => {
    expect(pageSlices(200, 100, [10])).toEqual([
      [0, 100],
      [100, 200],
    ]);
  });

  it('returns nothing for empty snapshots', () => {
    expect(pageSlices(0, 100)).toEqual([]);
    expect(pageSlices(100, 0)).toEqual([]);
  });
});
