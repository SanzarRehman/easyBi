import { SubscriptionRun, SubscriptionView } from '@core/api/delivery-models';

export function subscription(patch: Partial<SubscriptionView> = {}): SubscriptionView {
  return {
    id: 1,
    name: 'Daily balances',
    itemType: 'REPORT',
    itemId: 7,
    itemName: 'Balances',
    workspaceId: 2,
    schedule: { frequency: 'DAILY', time: '08:00', dayOfWeek: null, dayOfMonth: null, timezone: 'UTC' },
    recipients: [{ userId: 1, username: 'admin', displayName: 'Admin', hasEmail: true }],
    attachExcel: false,
    enabled: true,
    owned: true,
    ownerName: 'Admin',
    nextRunAt: '2026-12-14T08:00:00Z',
    lastRunAt: null,
    lastStatus: null,
    consecutiveFailures: 0,
    createdAt: '2026-12-13T08:00:00Z',
    updatedAt: '2026-12-13T08:00:00Z',
    ...patch,
  };
}

export function subscriptionRun(patch: Partial<SubscriptionRun> = {}): SubscriptionRun {
  return {
    id: 10,
    subscriptionId: 1,
    trigger: 'MANUAL',
    startedAt: '2026-12-13T09:00:00Z',
    status: 'SUCCESS',
    recipients: 2,
    sent: 2,
    millis: 120,
    error: null,
    deliveries: [],
    ...patch,
  };
}
