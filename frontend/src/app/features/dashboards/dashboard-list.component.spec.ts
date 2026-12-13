import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DashboardListItem, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DashboardBuild } from '@core/api/dashboard-ai-models';
import { DashboardBuildTracker } from './ai/build-tracker.service';
import { DashboardListComponent } from './dashboard-list.component';
import { FakeBuildTracker, fakeBuildTracker } from './testing/fake-build-tracker';
import { DashboardCreateDialogComponent } from './dialogs/dashboard-create-dialog.component';
import { fakeAuth, fakeDialogs, memoryStorage } from './testing/dashboard-fixtures';

const item = (patch: Partial<DashboardListItem>): DashboardListItem => ({
  id: 1,
  workspaceId: 5,
  workspaceName: 'Ops',
  name: 'Ops overview',
  description: 'Daily',
  tileCount: 3,
  latestVersionNo: 2,
  publishedVersionNo: 1,
  unpublishedChanges: true,
  createdBy: 'a',
  createdAt: '2026-12-01T00:00:00Z',
  updatedBy: 'bi.admin',
  updatedAt: '2026-12-01T00:00:00Z',
  publishedAt: null,
  ...patch,
});

const ws = (id: number, myRole: WorkspaceView['myRole']): WorkspaceView => ({ id, name: `WS ${id}`, description: null, createdBy: 'a', createdAt: '', myRole, memberCount: 1 });

describe('DashboardListComponent', () => {
  let api: jasmine.SpyObj<DashboardApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let tracker: FakeBuildTracker;

  function setup(workspaces: WorkspaceView[], list = of([item({}), item({ id: 2, name: 'Draft board', publishedVersionNo: null, description: null })]), ai = fakeAiStatus(), builds: DashboardBuild[] = []): void {
    tracker = fakeBuildTracker(builds);
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['list']);
    api.list.and.returnValue(list);
    const wsApi = jasmine.createSpyObj<WorkspaceApi>('WorkspaceApi', ['list']);
    wsApi.list.and.returnValue(of(workspaces));
    dialogs = fakeDialogs();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: api },
        { provide: WorkspaceApi, useValue: wsApi },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: dialogs },
        { provide: AiStatusService, useValue: ai },
        { provide: DashboardBuildTracker, useValue: tracker },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
      ],
    });
  }

  async function render() {
    const fixture = TestBed.createComponent(DashboardListComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  it('lists dashboards with status and links', async () => {
    setup([ws(5, 'VIEWER')]);
    const fixture = await render();
    const el: HTMLElement = fixture.nativeElement;
    const rows = el.querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Published v1');
    expect(rows[0].textContent).toContain('Unpublished changes');
    expect(rows[1].textContent).toContain('Draft');
    expect(rows[0].querySelector('a')!.getAttribute('href')).toBe('/dashboards/1');
    expect(el.textContent).not.toContain('New dashboard');
    expect(api.list).toHaveBeenCalledWith({ workspaceId: null, q: null });
  });

  it('shows AI builds still running above the list, and reloads the list when one finishes', async () => {
    const running: DashboardBuild = {
      id: 2, workspaceId: 5, status: 'RUNNING', name: 'CFO overview', description: null, dashboardId: null, total: 8, processed: 3,
      tokensUsed: 1, tokenBudget: 400000, maxSeconds: 900, stopReason: null, triggeredBy: 'u', startedAt: '2026-12-01T00:00:00Z',
      finishedAt: null, lastError: null, charts: [],
    };
    setup([ws(5, 'CONTRIBUTOR')], undefined, undefined, [running, { ...running, id: 1, status: 'SUCCEEDED', dashboardId: 20 }]);
    const fixture = await render();
    const el: HTMLElement = fixture.nativeElement;
    expect(tracker.refresh).toHaveBeenCalled();
    const items = el.querySelectorAll('[data-test="dash-building-item"]');
    expect(items.length).toBe(1);
    expect(items[0].textContent).toContain('CFO overview');
    expect(items[0].textContent).toContain('3 of 8 charts');
    expect(items[0].querySelector('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('38');
    expect(items[0].querySelector('a')!.getAttribute('href')).toBe('/dashboards/ai?build=2');

    expect(api.list).toHaveBeenCalledTimes(1);
    tracker.set([{ ...running, status: 'SUCCEEDED', processed: 8, dashboardId: 23 }]);
    tracker.finish();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.list).toHaveBeenCalledTimes(2);
    expect(el.querySelector('[data-test="dash-building"]')).toBeNull();
  });

  it('searches after a pause', async () => {
    setup([ws(5, 'VIEWER')]);
    const fixture = await render();
    const input = fixture.nativeElement.querySelector('#dash-search') as HTMLInputElement;
    input.value = 'ops';
    input.dispatchEvent(new Event('input'));
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    expect(api.list).toHaveBeenCalledWith({ workspaceId: null, q: 'ops' });
  });

  it('lets contributors create a dashboard and opens the editor', async () => {
    setup([ws(5, 'CONTRIBUTOR'), ws(6, 'VIEWER')]);
    const fixture = await render();
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    dialogs.answers.set(DashboardCreateDialogComponent, 42);
    const button = Array.from(fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>).find((b) => b.textContent!.includes('New dashboard'))!;
    button.click();
    expect(dialogs.open).toHaveBeenCalledWith(DashboardCreateDialogComponent, { workspaces: [ws(5, 'CONTRIBUTOR')], workspaceId: null });
    expect(router.navigate).toHaveBeenCalledWith(['/dashboards', 42, 'edit']);
  });

  it('offers "Create with AI" to contributors when Ask is on', async () => {
    setup([ws(5, 'CONTRIBUTOR')], undefined, fakeAiStatus(['ASK']));
    let fixture = await render();
    const link = fixture.nativeElement.querySelector('[data-test="dash-create-ai"]') as HTMLAnchorElement;
    expect(link.textContent).toContain('Create with AI');
    expect(link.getAttribute('href')).toBe('/dashboards/ai');

    TestBed.resetTestingModule();
    setup([ws(5, 'CONTRIBUTOR')]);
    fixture = await render();
    expect(fixture.nativeElement.querySelector('[data-test="dash-create-ai"]')).toBeNull();

    TestBed.resetTestingModule();
    setup([ws(5, 'VIEWER')], undefined, fakeAiStatus(['ASK']));
    fixture = await render();
    expect(fixture.nativeElement.querySelector('[data-test="dash-create-ai"]')).toBeNull();
  });

  it('shows an empty state and a load error', async () => {
    setup([], of([]));
    let fixture = await render();
    expect(fixture.nativeElement.textContent).toContain('No dashboards yet');
    TestBed.resetTestingModule();
    setup([], throwError(() => new ApiError(500, 'Boom')));
    fixture = await render();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('Boom');
  });
});
