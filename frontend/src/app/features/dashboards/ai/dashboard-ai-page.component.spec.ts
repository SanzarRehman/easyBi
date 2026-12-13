import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { DashboardAiApi } from '@core/api/dashboard-ai-api.service';
import { BuildChart, DashboardBuild, DashboardPlan } from '@core/api/dashboard-ai-models';
import { WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { fakeAuth, memoryStorage } from '../testing/dashboard-fixtures';
import { FakeBuildTracker, fakeBuildTracker } from '../testing/fake-build-tracker';
import { DashboardBuildTracker } from './build-tracker.service';
import { DashboardAiPageComponent } from './dashboard-ai-page.component';

const ws = (id: number, myRole: WorkspaceView['myRole']): WorkspaceView => ({ id, name: `WS ${id}`, description: null, createdBy: 'a', createdAt: '', myRole, memberCount: 1 });

const plan = (patch: Partial<DashboardPlan> = {}): DashboardPlan => ({
  title: 'Sales overview',
  description: 'For managers',
  charts: [
    { question: 'Total revenue this year', visual: 'KPI', size: 'SMALL' },
    { question: 'Revenue by month', visual: 'LINE', size: 'MEDIUM' },
    { question: 'Top customers', visual: 'TABLE', size: 'LARGE' },
  ],
  warnings: ['Chart 2 had an unknown visual; it uses a bar chart.'],
  repairRounds: 0,
  ...patch,
});

const chart = (ordinal: number, patch: Partial<BuildChart> = {}): BuildChart => ({
  ordinal,
  question: `Question ${ordinal}`,
  visual: 'COLUMN',
  size: 'MEDIUM',
  status: 'QUEUED',
  reason: null,
  title: null,
  reportId: null,
  reportName: null,
  datasetId: null,
  datasetName: null,
  datasetOutcome: null,
  tileVisual: null,
  tokens: null,
  millis: null,
  ...patch,
});

const build = (patch: Partial<DashboardBuild> = {}): DashboardBuild => ({
  id: 11,
  workspaceId: 5,
  status: 'RUNNING',
  name: 'Sales overview',
  description: null,
  dashboardId: null,
  total: 2,
  processed: 0,
  tokensUsed: 0,
  tokenBudget: 400000,
  maxSeconds: 900,
  stopReason: null,
  triggeredBy: 'bi.admin',
  startedAt: '2026-12-13T10:00:00Z',
  finishedAt: null,
  lastError: null,
  charts: [chart(0), chart(1)],
  ...patch,
});

describe('DashboardAiPageComponent', () => {
  let api: jasmine.SpyObj<DashboardAiApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let navigate: jasmine.Spy;
  let fixture: ComponentFixture<DashboardAiPageComponent>;
  let el: HTMLElement;
  let tracker: FakeBuildTracker;

  function setup(params: Record<string, string> = {}, workspaces = [ws(4, 'VIEWER'), ws(5, 'CONTRIBUTOR'), ws(6, 'ADMIN')], recent: DashboardBuild[] = []): void {
    tracker = fakeBuildTracker(recent);
    api = jasmine.createSpyObj<DashboardAiApi>('DashboardAiApi', ['plan', 'start', 'get', 'cancel', 'retry']);
    const wsApi = jasmine.createSpyObj<WorkspaceApi>('WorkspaceApi', ['list']);
    wsApi.list.and.returnValue(of(workspaces));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info', 'warning']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(params) }, queryParamMap: of(convertToParamMap(params)) } },
        { provide: DashboardBuildTracker, useValue: tracker },
        { provide: DashboardAiApi, useValue: api },
        { provide: WorkspaceApi, useValue: wsApi },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: ToastService, useValue: toast },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  }

  function render(): void {
    fixture = TestBed.createComponent(DashboardAiPageComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  const q = <T extends HTMLElement = HTMLElement>(test: string) => el.querySelector<T>(`[data-test="${test}"]`);
  const all = (test: string) => Array.from(el.querySelectorAll<HTMLElement>(`[data-test="${test}"]`));
  const input = (selector: string, value: string, event = 'input') => {
    const field = el.querySelector<HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement>(selector)!;
    field.value = value;
    field.dispatchEvent(new Event(event));
    fixture.detectChanges();
  };
  const submit = (test: string) => {
    q(test)!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };

  function planned(): void {
    api.plan.and.returnValue(of(plan()));
    render();
    input('#dai-request', 'Sales overview for managers');
    submit('dai-request');
  }

  it('plans in an editable workspace from the request Home sent', fakeAsync(() => {
    setup({ workspaceId: '6', request: 'Sales overview for managers' });
    api.plan.and.returnValue(of(plan()));
    render();
    const options = Array.from(el.querySelectorAll<HTMLOptionElement>('#dai-workspace option')).map((o) => o.textContent!.trim());
    expect(options).toEqual(['WS 5', 'WS 6']);
    expect(el.querySelector<HTMLSelectElement>('#dai-workspace')!.value).toBe('6');
    expect(el.querySelector<HTMLTextAreaElement>('#dai-request')!.value).toBe('Sales overview for managers');
    submit('dai-request');
    expect(api.plan).toHaveBeenCalledWith({ workspaceId: 6, request: 'Sales overview for managers' });
    expect(q('dai-plan-editor')).not.toBeNull();
    expect(el.querySelector<HTMLInputElement>('#dai-name')!.value).toBe('Sales overview');
    expect(all('dai-chart').length).toBe(3);
    expect(el.textContent).toContain('unknown visual');
  }));

  it('starts in the first editable workspace, and says so when there is none', fakeAsync(() => {
    setup();
    render();
    expect(el.querySelector<HTMLSelectElement>('#dai-workspace')!.value).toBe('5');
    expect(q<HTMLButtonElement>('dai-plan')!.disabled).toBeTrue();
    TestBed.resetTestingModule();
    setup({}, [ws(4, 'VIEWER')]);
    render();
    expect(el.textContent).toContain('No workspace to build in');
  }));

  it('shows a friendly error when planning fails', fakeAsync(() => {
    setup({ request: 'Sales' });
    api.plan.and.returnValue(throwError(() => new ApiError(429, 'Too many')));
    render();
    input('#dai-workspace', '6', 'change');
    submit('dai-request');
    expect(api.plan).toHaveBeenCalledWith({ workspaceId: 6, request: 'Sales' });
    expect(q('dai-error')!.textContent).toContain('too many AI requests');
    expect(q('dai-request')).not.toBeNull();
  }));

  it('edits the plan: rename, change visual and size, reorder, remove, add, then builds it', fakeAsync(() => {
    setup();
    planned();
    input('#dai-name', '  Sales board ');
    input('#dai-q-0', 'Revenue this year');
    input('#dai-v-1', 'AREA', 'change');
    input('#dai-s-1', 'LARGE', 'change');
    (el.querySelector('[aria-label="Move chart 2 up"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    (el.querySelector('[aria-label="Remove chart 3"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    q('dai-add')!.click();
    fixture.detectChanges();
    expect(q<HTMLButtonElement>('dai-build')!.disabled).toBeTrue(); // the new chart has no question yet
    input('#dai-q-2', 'Orders by region');

    api.start.and.returnValue(of(build({ id: 11 })));
    api.get.and.returnValues(
      of(build({ processed: 1, charts: [chart(0, { status: 'DONE', reportId: 70, reportName: 'Revenue', datasetOutcome: 'CREATED', datasetName: 'Sales' }), chart(1, { status: 'RUNNING' }), chart(2, { status: 'DONE', reportId: 71, reportName: 'By region', datasetOutcome: 'EXTENDED', datasetName: 'Sales' })] })),
      of(
        build({
          status: 'PARTIAL',
          processed: 2,
          dashboardId: 90,
          tokensUsed: 1200,
          charts: [chart(0, { status: 'DONE', reportId: 70, reportName: 'Revenue' }), chart(1, { status: 'FAILED', reason: 'No answer: no dataset fits' })],
        }),
      ),
    );
    submit('dai-plan-editor');
    expect(api.start).toHaveBeenCalledWith({
      workspaceId: 5,
      name: 'Sales board',
      description: 'For managers',
      request: 'Sales overview for managers',
      charts: [
        { question: 'Revenue by month', visual: 'AREA', size: 'LARGE' },
        { question: 'Revenue this year', visual: 'KPI', size: 'SMALL' },
        { question: 'Orders by region', visual: 'COLUMN', size: 'MEDIUM' },
      ],
    });
    expect(navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { build: 11 }, replaceUrl: true }));
    tick();
    fixture.detectChanges();
    expect(q('dai-progress')!.textContent).toContain('Running');
    expect(q('dai-progress')!.textContent).toContain('new dataset Sales');
    expect(q('dai-extended')!.textContent).toContain('added to the shared dataset Sales');
    expect(q('dai-cancel')).not.toBeNull();
    expect(q('dai-retry')).toBeNull();

    tick(2000);
    fixture.detectChanges();
    expect(q('dai-progress')!.textContent).toContain('Partly built');
    expect(q('dai-progress')!.textContent).toContain('No answer: no dataset fits');
    expect(q('dai-open')!.getAttribute('href')).toBe('/dashboards/90');
    expect(q('dai-cancel')).toBeNull();
    expect(toast.info).toHaveBeenCalledWith('Dashboard "Sales overview" was created with 1 of 2 charts.');
    flush();
  }));

  it('lists the recent builds so a build left running can be followed again', fakeAsync(() => {
    const running = build({ id: 12, name: 'CFO overview', processed: 3, total: 8 });
    setup({}, undefined, [running, build({ id: 9, status: 'SUCCEEDED', dashboardId: 20, name: 'Done board' }), build({ id: 8, status: 'FAILED', name: 'Broken' })]);
    api.get.and.returnValue(of(build({ id: 12, status: 'SUCCEEDED', processed: 8, total: 8, dashboardId: 23 })));
    render();
    const items = all('dai-recent-item');
    expect(items.length).toBe(3);
    expect(items[0].textContent).toContain('3 of 8 charts');
    expect(items[1].querySelector('a')!.getAttribute('href')).toBe('/dashboards/20');
    expect(items[2].textContent).toContain('See details');

    items[0].querySelector('button')!.click();
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.get).toHaveBeenCalledWith(12);
    expect(tracker.watch).toHaveBeenCalledWith(12);
    expect(tracker.update).toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { build: 12 } }));
    expect(q('dai-progress')).not.toBeNull();
    expect(q('dai-recent')).toBeNull();
    flush();
  }));

  it('tells the tracker which build it follows, and that it no longer does when it closes', fakeAsync(() => {
    setup({ build: '11' });
    api.get.and.returnValue(of(build({ status: 'SUCCEEDED', processed: 2, dashboardId: 90 })));
    render();
    expect(tracker.watch).toHaveBeenCalledWith(11);
    fixture.destroy();
    expect(tracker.watch).toHaveBeenCalledWith(null);
    flush();
  }));

  it('retries a failed chart and announces the finished dashboard', fakeAsync(() => {
    setup({ build: '11' });
    const failed = build({ status: 'PARTIAL', processed: 2, dashboardId: 90, charts: [chart(0, { status: 'DONE' }), chart(1, { status: 'FAILED', reason: 'Needs a choice' })] });
    api.get.and.returnValues(of(failed), of(build({ status: 'SUCCEEDED', processed: 2, dashboardId: 90, charts: [chart(0, { status: 'DONE' }), chart(1, { status: 'DONE' })] })));
    render();
    expect(toast.info).not.toHaveBeenCalled(); // opened after it finished: not announced again
    expect(all('dai-build-chart').length).toBe(2);
    api.retry.and.returnValue(of(build({ dashboardId: 90, charts: [chart(0, { status: 'DONE' }), chart(1, { status: 'QUEUED' })] })));
    q('dai-retry')!.click();
    fixture.detectChanges();
    expect(api.retry).toHaveBeenCalledWith(11, 1);
    tick();
    fixture.detectChanges();
    expect(toast.success).toHaveBeenCalledWith('Dashboard "Sales overview" is ready with 2 charts.');
    expect(q('dai-retry')).toBeNull();
    flush();
  }));

  it('cancels a running build and shows why it stopped', fakeAsync(() => {
    setup({ build: '11' });
    api.get.and.returnValues(of(build()), of(build({ status: 'CANCELLED', stopReason: 'CANCELLED', charts: [chart(0, { status: 'CANCELLED' }), chart(1, { status: 'CANCELLED' })] })));
    render();
    api.cancel.and.returnValue(of(build()));
    q('dai-cancel')!.click();
    fixture.detectChanges();
    expect(api.cancel).toHaveBeenCalledWith(11);
    expect(q('dai-cancel')!.textContent).toContain('Cancelling');
    tick(2000);
    fixture.detectChanges();
    expect(q('dai-stop')!.textContent).toContain('The build was cancelled.');
    expect(toast.info).toHaveBeenCalledWith('The build was cancelled.');
    expect(all('dai-retry').length).toBe(2);

    q('dai-again')!.click();
    fixture.detectChanges();
    expect(q('dai-request')).not.toBeNull();
    expect(navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: {} }));
    discardPeriodicTasks();
  }));

  it('reports a failed build, a refused start and a refused retry', fakeAsync(() => {
    setup();
    planned();
    api.start.and.returnValue(throwError(() => new ApiError(409, 'You are already building a dashboard')));
    submit('dai-plan-editor');
    expect(q('dai-error')).not.toBeNull();
    expect(q('dai-plan-editor')).not.toBeNull();

    q('dai-back')!.click();
    fixture.detectChanges();
    expect(q('dai-request')).not.toBeNull();

    TestBed.resetTestingModule();
    setup({ build: '11' });
    api.get.and.returnValues(of(build()), of(build({ status: 'FAILED', lastError: 'No chart could be built', charts: [chart(0, { status: 'FAILED', reason: 'x' }), chart(1, { status: 'SKIPPED' })] })));
    render();
    tick(2000);
    fixture.detectChanges();
    expect(toast.warning).toHaveBeenCalledWith('No chart could be built: No chart could be built');
    expect(q('dai-open')).toBeNull();
    api.retry.and.returnValue(throwError(() => new ApiError(409, 'This build is running')));
    q('dai-retry')!.click();
    fixture.detectChanges();
    expect(q('dai-error')).not.toBeNull();
    flush();
  }));
});
