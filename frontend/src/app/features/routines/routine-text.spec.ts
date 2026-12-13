import { routine, run } from '../feed/testing/feed-fixtures';
import {
  browserTimeZone,
  describeCondition,
  describeSchedule,
  formatMillis,
  formatValue,
  formatWhen,
  measureLabel,
  runMessage,
  timeZones,
  toRequest,
} from './routine-text';

describe('routine text', () => {
  it('describes schedules in words', () => {
    expect(describeSchedule({ frequency: 'DAILY', time: '09:00', timezone: 'Asia/Dhaka' })).toBe('Daily at 09:00 (Asia/Dhaka)');
    expect(describeSchedule({ frequency: 'WEEKLY', time: '08:00', dayOfWeek: 'MONDAY' })).toBe('Weekly on Monday at 08:00');
    expect(describeSchedule({ frequency: 'WEEKLY', time: '08:00', dayOfWeek: null, timezone: null })).toBe('Weekly on Monday at 08:00');
    expect(describeSchedule({ frequency: 'HOURLY', time: '00:15', timezone: 'UTC' })).toBe('Every hour at :15');
    expect(describeSchedule({ frequency: 'DAILY', time: '' })).toBe('Daily at 08:00');
  });

  it('puts measure names in words', () => {
    expect(measureLabel('row_count')).toBe('Row count');
    expect(measureLabel('amount__sum')).toBe('Sum of amount');
    expect(measureLabel('duration__avg')).toBe('Average duration');
    expect(measureLabel('x__median')).toBe('Median x');
  });

  it('describes conditions in words', () => {
    expect(describeCondition({ measure: 'row_count', operator: 'GT', threshold: 40 }, 'Row Count')).toBe('Row Count above 40');
    expect(describeCondition({ measure: 'row_count', operator: 'GT', threshold: 40 })).toBe('Row count above 40');
    expect(describeCondition({ measure: 'm', operator: 'GTE', threshold: 1.5 })).toBe('M at least 1.5');
    expect(describeCondition({ measure: 'm', operator: 'LT', threshold: 1000 })).toBe('M below 1,000');
    expect(describeCondition({ measure: 'm', operator: 'LTE', threshold: 0 })).toBe('M at most 0');
    expect(describeCondition({ measure: 'm', operator: 'CHANGE_PCT_GT', threshold: 10 })).toBe('M rises by more than 10%');
    expect(describeCondition({ measure: 'm', operator: 'CHANGE_PCT_GT', threshold: -5 })).toBe('M changes by more than -5%');
    expect(describeCondition({ measure: 'm', operator: 'CHANGE_PCT_LT', threshold: -10 })).toBe('M falls by more than 10%');
    expect(describeCondition({ measure: 'm', operator: 'CHANGE_PCT_LT', threshold: 5 })).toBe('M changes by less than 5%');
    expect(describeCondition(null)).toContain('No condition');
  });

  it('formats future and past times', () => {
    const now = new Date('2026-12-11T10:00:00Z');
    expect(formatWhen('2026-12-11T10:00:30Z', now)).toBe('in under a minute');
    expect(formatWhen('2026-12-11T10:20:00Z', now)).toBe('in 20 min');
    expect(formatWhen('2026-12-11T15:00:00Z', now)).toBe('in 5 h');
    expect(formatWhen('2026-12-13T10:00:00Z', now)).toBe('in 2 days');
    expect(formatWhen('2026-12-12T10:00:00Z', now)).toBe('in 1 day');
    expect(formatWhen('2026-12-11T09:55:00Z', now)).toBe('5 min ago');
    expect(formatWhen(null, now)).toBe('—');
    expect(formatWhen('nope', now)).toBe('—');
  });

  it('builds the full request with changes on top, without touching the routine', () => {
    const r = routine();
    const request = toRequest(r, { enabled: false });
    expect(request).toEqual({
      name: 'Open tasks check',
      reportId: 16,
      schedule: { frequency: 'DAILY', time: '09:00', dayOfWeek: null, timezone: 'Asia/Dhaka' },
      condition: { measure: 'row_count', operator: 'GT', threshold: 40 },
      enabled: false,
      email: false,
      recipientIds: null,
    });
    expect(request.schedule).not.toBe(r.schedule);
    expect(r.enabled).toBeTrue();
    expect(toRequest(routine({ condition: null })).condition).toBeNull();
  });

  it('keeps alert email recipients when a routine is changed', () => {
    const r = routine({ email: true, recipients: [{ userId: 3, username: 'ana', displayName: null, hasEmail: true }] });
    expect(toRequest(r, { enabled: false })).toEqual(jasmine.objectContaining({ email: true, recipientIds: [3], enabled: false }));
    expect(toRequest(routine({ email: true })).recipientIds).toEqual([]);
  });

  it('mentions alert emails in run messages', () => {
    expect(runMessage(run({ conditionMet: true, value: 5, emailsSent: 2, emailNote: '2 emailed' })).text).toContain('Email: 2 emailed.');
    expect(runMessage(run({ conditionMet: false, value: 5, emailsSent: 1, emailNote: '1 emailed, 1 not alerted' })).text).toContain('Email: 1 emailed, 1 not alerted.');
    expect(runMessage(run({ conditionMet: false, value: 5, emailsSent: 0, emailNote: '0 emailed' })).text).not.toContain('Email');
  });

  it('words manual run results', () => {
    expect(runMessage(run())).toEqual({ kind: 'warning', text: 'Condition met: the value is 45. An alert is in your feed.' });
    expect(runMessage(run({ conditionMet: false, value: 12 }))).toEqual({ kind: 'success', text: 'Checked: the value is 12. The condition is not met.' });
    expect(runMessage(run({ conditionMet: null, value: null, rowCount: 3 }))).toEqual({ kind: 'success', text: 'Ran (3 rows). The result is in your feed.' });
    expect(runMessage(run({ conditionMet: null, value: null, rowCount: 1 })).text).toContain('(1 row)');
    expect(runMessage(run({ conditionMet: null, rowCount: null })).text).toBe('Ran. The result is in your feed.');
    expect(runMessage(run({ conditionMet: true, value: null })).text).toBe('Condition met. An alert is in your feed.');
    expect(runMessage(run({ status: 'FAILED', error: 'Timeout' }))).toEqual({ kind: 'error', text: 'The run failed: Timeout.' });
    expect(runMessage(run({ status: 'FAILED', error: null })).text).toContain('no reason given');
  });

  it('formats durations, values and time zones', () => {
    expect(formatMillis(55)).toBe('55 ms');
    expect(formatMillis(1234)).toBe('1.2 s');
    expect(formatMillis(null)).toBe('—');
    expect(formatValue(1234.5)).toBe('1,234.5');
    expect(formatValue(null)).toBe('—');
    expect(browserTimeZone()).toBeTruthy();
    expect(timeZones().length).toBeGreaterThan(0);
  });
});
