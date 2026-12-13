// Test double of DashboardBuildTracker (imported by specs only).
import { computed, signal } from '@angular/core';
import { DashboardBuild } from '@core/api/dashboard-ai-models';

export type FakeBuildTracker = ReturnType<typeof fakeBuildTracker>;

/** Recent builds as given; `set()` changes them and `finish()` bumps the finished count during a test. */
export function fakeBuildTracker(builds: DashboardBuild[] = []) {
  const items = signal(builds);
  const finishedCount = signal(0);
  return {
    builds: items.asReadonly(),
    running: computed(() => items().filter((b) => b.status === 'RUNNING')),
    finishedCount: finishedCount.asReadonly(),
    refresh: jasmine.createSpy('refresh'),
    update: jasmine.createSpy('update'),
    watch: jasmine.createSpy('watch'),
    set: (next: DashboardBuild[]) => items.set(next),
    finish: () => finishedCount.update((n) => n + 1),
  };
}
