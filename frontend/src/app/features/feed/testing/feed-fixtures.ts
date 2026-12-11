// Test data for the feed and routine specs (imported by specs only).
import { signal } from '@angular/core';
import { FeedItem, RoutineRun, RoutineView } from '@core/api/models';

export function feedItem(patch: Partial<FeedItem> = {}): FeedItem {
  return {
    id: 1,
    type: 'METRIC_CHANGE',
    title: 'Open tasks rose',
    body: 'Open tasks are up on last week.',
    severity: 'WARNING',
    reportId: 16,
    dashboardId: null,
    routineId: null,
    metric: { label: 'Open tasks', current: 45, previous: 40, changePct: 12.5, period: 'vs last week' },
    aiGenerated: false,
    createdAt: new Date().toISOString(),
    read: false,
    ...patch,
  };
}

export function routine(patch: Partial<RoutineView> = {}): RoutineView {
  return {
    id: 1,
    name: 'Open tasks check',
    reportId: 16,
    reportName: 'Total open tasks',
    workspaceId: 16,
    schedule: { frequency: 'DAILY', time: '09:00', dayOfWeek: null, timezone: 'Asia/Dhaka' },
    condition: { measure: 'row_count', operator: 'GT', threshold: 40 },
    enabled: true,
    nextRunAt: '2026-12-12T03:00:00Z',
    lastRunAt: '2026-12-11T04:30:29Z',
    lastStatus: 'SUCCESS',
    consecutiveFailures: 0,
    createdAt: '2026-12-11T04:30:29Z',
    updatedAt: '2026-12-11T04:30:29Z',
    ...patch,
  };
}

export function run(patch: Partial<RoutineRun> = {}): RoutineRun {
  return {
    id: 1,
    routineId: 1,
    trigger: 'MANUAL',
    startedAt: '2026-12-11T04:30:29Z',
    status: 'SUCCESS',
    rowCount: 1,
    millis: 55,
    conditionMet: true,
    value: 45,
    error: null,
    ...patch,
  };
}

/** FeedUnread stand-in: a plain count signal plus spies. */
export function fakeUnread(count = 0) {
  const value = signal(count);
  return {
    count: value,
    refresh: jasmine.createSpy('refresh'),
    set: jasmine.createSpy('set').and.callFake((n: number) => value.set(Math.max(0, n))),
    decrement: jasmine.createSpy('decrement').and.callFake(() => value.update((n) => Math.max(0, n - 1))),
  };
}
