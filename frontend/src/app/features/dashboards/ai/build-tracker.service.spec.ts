import { signal } from '@angular/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { DashboardAiApi } from '@core/api/dashboard-ai-api.service';
import { DashboardBuild } from '@core/api/dashboard-ai-models';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { BUILD_POLL_MS, DashboardBuildTracker } from './build-tracker.service';

const build = (patch: Partial<DashboardBuild> = {}): DashboardBuild => ({
  id: 2,
  workspaceId: 73,
  status: 'RUNNING',
  name: 'CFO overview',
  description: null,
  dashboardId: null,
  total: 8,
  processed: 2,
  tokensUsed: 1000,
  tokenBudget: 400000,
  maxSeconds: 900,
  stopReason: null,
  triggeredBy: 'bi.admin',
  startedAt: '2026-12-13T05:35:00Z',
  finishedAt: null,
  lastError: null,
  charts: [],
  ...patch,
});

describe('DashboardBuildTracker', () => {
  let api: jasmine.SpyObj<DashboardAiApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let ai: ReturnType<typeof fakeAiStatus>;
  let user: ReturnType<typeof signal<{ id: number } | null>>;

  function setup(first: DashboardBuild[], features: Parameters<typeof fakeAiStatus>[0] = ['ASK']): DashboardBuildTracker {
    api = jasmine.createSpyObj<DashboardAiApi>('DashboardAiApi', ['list']);
    api.list.and.returnValue(of(first));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['show']);
    ai = fakeAiStatus(features);
    user = signal<{ id: number } | null>({ id: 1 });
    TestBed.configureTestingModule({
      providers: [
        { provide: DashboardAiApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: AiStatusService, useValue: ai },
        { provide: AuthService, useValue: { user } },
      ],
    });
    const tracker = TestBed.inject(DashboardBuildTracker);
    TestBed.flushEffects();
    return tracker;
  }

  it('loads the recent builds once signed in with Ask, and polls only while one runs', fakeAsync(() => {
    const tracker = setup([build(), build({ id: 1, status: 'SUCCEEDED', dashboardId: 20 })]);
    expect(api.list).toHaveBeenCalledOnceWith(10);
    expect(tracker.running().map((b) => b.id)).toEqual([2]);

    api.list.and.returnValue(of([build({ processed: 5 })]));
    tick(BUILD_POLL_MS);
    expect(api.list).toHaveBeenCalledTimes(2);
    expect(tracker.builds()[0].processed).toBe(5);

    api.list.and.returnValue(of([build({ status: 'SUCCEEDED', processed: 8, dashboardId: 23 })]));
    tick(BUILD_POLL_MS);
    expect(tracker.finishedCount()).toBe(1);
    expect(toast.show).toHaveBeenCalledOnceWith('success', 'Dashboard "CFO overview" is ready.', 'Built with AI', 12000, { label: 'Open dashboard', url: '/dashboards/23' });

    tick(BUILD_POLL_MS * 3);
    expect(api.list).toHaveBeenCalledTimes(3);
  }));

  it('does not announce the build whose page is open, and announces the others with a link to review them', fakeAsync(() => {
    const tracker = setup([build({ id: 2 }), build({ id: 3 }), build({ id: 4 }), build({ id: 5 })]);
    tracker.watch(2);
    api.list.and.returnValue(of([
      build({ id: 2, status: 'SUCCEEDED', dashboardId: 9 }),
      build({ id: 3, status: 'PARTIAL', dashboardId: 10 }),
      build({ id: 4, status: 'FAILED' }),
      build({ id: 5, status: 'CANCELLED' }),
    ]));
    tick(BUILD_POLL_MS);
    expect(tracker.finishedCount()).toBe(4);
    const shown = toast.show.calls.allArgs();
    expect(shown.map((a) => a[0])).toEqual(['info', 'warning', 'info']);
    expect(shown[0][1]).toContain('some charts could not be built');
    expect(shown[1][1]).toBe('No chart of "CFO overview" could be built.');
    expect(shown[2][1]).toContain('was cancelled');
    expect(shown[1][4]).toEqual({ label: 'Review the build', url: '/dashboards/ai', queryParams: { build: 4 } });
  }));

  it('merges the state a build page reads, announcing an end seen there only when that page is closed', fakeAsync(() => {
    const tracker = setup([]);
    tracker.update(build());
    expect(tracker.running().length).toBe(1);
    tracker.update(build({ status: 'SUCCEEDED', dashboardId: null }));
    expect(toast.show).toHaveBeenCalledOnceWith('success', 'Dashboard "CFO overview" is ready.', 'Built with AI', 12000, { label: 'Review the build', url: '/dashboards/ai', queryParams: { build: 2 } });
    expect(tracker.running().length).toBe(0);
    tick(BUILD_POLL_MS);
    expect(api.list).toHaveBeenCalledTimes(1);
  }));

  it('keeps polling after a failed read while a build runs', fakeAsync(() => {
    const tracker = setup([build()]);
    api.list.and.returnValue(throwError(() => new Error('down')));
    tick(BUILD_POLL_MS);
    api.list.and.returnValue(of([build({ processed: 3 })]));
    tick(BUILD_POLL_MS);
    expect(tracker.builds()[0].processed).toBe(3);
    api.list.and.returnValue(of([build({ status: 'CANCELLED' })]));
    tick(BUILD_POLL_MS);
  }));

  it('asks nothing without Ask, and forgets the builds when the user signs out', fakeAsync(() => {
    const tracker = setup([build()], []);
    expect(api.list).not.toHaveBeenCalled();
    ai.set(['ASK']);
    TestBed.flushEffects();
    expect(tracker.builds().length).toBe(1);
    user.set(null);
    TestBed.flushEffects();
    expect(tracker.builds()).toEqual([]);
    tick(BUILD_POLL_MS);
    expect(api.list).toHaveBeenCalledTimes(1);
  }));
});
