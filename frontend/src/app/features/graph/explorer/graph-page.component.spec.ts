import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { shellAuth } from '@layout/testing/shell-fakes';
import { of, throwError } from 'rxjs';
import { GraphCanvasComponent } from '../graph-canvas.component';
import { COLUMN, ECHARTS, PROCDEF, hood, joinResult, status, sync } from '../testing/graph-fixtures';
import { GraphPageComponent } from './graph-page.component';
import { GraphStatusCardComponent, SYNC_POLL_MS } from './graph-status-card.component';

describe('GraphPageComponent', () => {
  let fixture: ComponentFixture<GraphPageComponent>;
  let el: HTMLElement;
  let api: { status: jasmine.Spy; neighbourhood: jasmine.Spy; joinPath: jasmine.Spy; rebuild: jasmine.Spy; sync: jasmine.Spy };
  let router: Router;

  function setup(roles: Role[] = ['ANALYST']): void {
    api = {
      status: jasmine.createSpy('status').and.returnValue(of(status())),
      neighbourhood: jasmine.createSpy('neighbourhood').and.returnValue(of(hood())),
      joinPath: jasmine.createSpy('joinPath').and.returnValue(of(joinResult())),
      rebuild: jasmine.createSpy('rebuild'),
      sync: jasmine.createSpy('sync'),
    };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: GraphApi, useValue: api },
        { provide: CatalogApi, useValue: { table: (id: number) => of({ table: { id, schema: 's', name: 'act_ru_task' } }), search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: AuthService, useValue: shellAuth(roles) },
      ],
    });
    // The force layout animates for a long time: the page is tested without drawing (graph-chart.spec covers options).
    TestBed.overrideComponent(GraphCanvasComponent, { set: { template: '<div class="stub-canvas"></div>', imports: [] } });
    router = TestBed.inject(Router);
  }
  function render(inputs: Record<string, unknown> = {}): void {
    fixture = TestBed.createComponent(GraphPageComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    el = fixture.nativeElement;
    settle();
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }

  it('asks for a table first, then shows its neighbourhood and re-centres on a click', fakeAsync(() => {
    setup();
    render();
    expect(el.textContent).toContain('Choose a table');
    expect(api.neighbourhood).not.toHaveBeenCalled();
    expect(el.querySelector('[data-test="graph-state"]')!.textContent).toContain('Available');
    expect(el.querySelector('[data-test="graph-rebuild"]')).toBeNull();

    fixture.componentRef.setInput('table', '94');
    settle();
    expect(api.neighbourhood).toHaveBeenCalledWith({ type: 'TABLE', id: 94 }, 1);
    expect(el.textContent).toContain('Table s.act_ru_task');
    expect(el.querySelector('eb-table-picker')!.textContent).toContain('act_ru_task');
    expect(el.querySelectorAll('[data-test="hood-nodes"] li').length).toBe(3);

    const canvas = fixture.debugElement.query((d) => d.componentInstance instanceof GraphCanvasComponent).componentInstance as GraphCanvasComponent;
    canvas.nodeClick.emit(PROCDEF.uid);
    settle();
    expect(api.neighbourhood).toHaveBeenCalledWith({ uid: PROCDEF.uid }, 1);
    api.neighbourhood.calls.reset();
    canvas.nodeClick.emit(hood().root.uid);
    settle();
    expect(api.neighbourhood).not.toHaveBeenCalled();

    el.querySelector<HTMLButtonElement>(`[aria-label="Centre on Column proc_def_id_"]`)!.click();
    settle();
    expect(api.neighbourhood).toHaveBeenCalledWith({ uid: COLUMN.uid }, 1);

    const hops = el.querySelector<HTMLSelectElement>('[data-test="graph-hops"]')!;
    hops.value = '3';
    hops.dispatchEvent(new Event('change'));
    settle();
    expect(api.neighbourhood).toHaveBeenCalledWith({ uid: COLUMN.uid }, 3);

    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    fixture.componentInstance.pickTable(null);
    settle();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { table: null } }));
    expect(el.textContent).toContain('Choose a table');
    fixture.componentInstance.pickTable({ id: 5, schema: 's', name: 'x' });
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { table: 5 } }));
  }));

  it('says when Neo4j is down and points to the join path finder', fakeAsync(() => {
    setup();
    api.status.and.returnValue(of(status({ available: false, error: 'Connection refused' })));
    api.neighbourhood.and.returnValue(throwError(() => new ApiError(503, 'Neo4j is not reachable')));
    render({ table: 94 });
    expect(el.querySelector('[data-test="graph-down"]')!.textContent).toContain('unavailable');
    expect(el.querySelector('[data-test="graph-state"]')!.textContent).toContain('Unavailable');
    expect(el.textContent).toContain('Connection refused');
    expect(el.querySelector('[data-test="hood-unavailable"]')).not.toBeNull();
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    Array.from(el.querySelectorAll<HTMLButtonElement>('[data-test="hood-unavailable"] button'))[0].click();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: 'join-path' } }));
  }));

  it('shows other errors, empty neighbourhoods, truncation and an unconfigured graph', fakeAsync(() => {
    setup();
    api.status.and.returnValue(of(status({ enabled: false, available: false, lastSync: null, lastSuccessfulSync: null, counts: null })));
    api.neighbourhood.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    render({ table: 94 });
    expect(el.textContent).toContain('not configured');
    expect(el.textContent).toContain('Not configured');
    expect(el.textContent).toContain('Never');
    expect(el.textContent).toContain('Could not load the neighbourhood');
    api.neighbourhood.and.returnValue(of(hood({ nodes: [], edges: [], truncated: true })));
    el.querySelector<HTMLButtonElement>('eb-error-state button')!.click();
    settle();
    expect(el.textContent).toContain('Nothing connected');
    expect(el.querySelector('[data-test="hood-truncated"]')).not.toBeNull();
  }));

  it('switches to the join path tab with preset tables', fakeAsync(() => {
    setup();
    render({ tab: 'join-path', from: '9', to: '11' });
    expect(el.querySelector('eb-join-path')).not.toBeNull();
    expect(el.querySelector('eb-graph-status-card')).toBeNull();
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    fixture.componentInstance.selectTab('explore');
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: null } }));
  }));

  it('shows a status error', fakeAsync(() => {
    setup();
    api.status.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    render();
    expect(el.textContent).toContain('Could not read the graph status');
  }));
});

describe('GraphStatusCardComponent', () => {
  let fixture: ComponentFixture<GraphStatusCardComponent>;
  let el: HTMLElement;
  let api: { rebuild: jasmine.Spy; sync: jasmine.Spy };
  let toast: jasmine.SpyObj<ToastService>;
  let reloads: number;

  beforeEach(() => {
    api = { rebuild: jasmine.createSpy('rebuild').and.returnValue(of(9)), sync: jasmine.createSpy('sync') };
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    TestBed.configureTestingModule({ providers: [{ provide: GraphApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(GraphStatusCardComponent);
    fixture.componentRef.setInput('status', status({ recentFailures: [sync({ id: 2, status: 'FAILED', error: 'timeout' })], lastSuccessfulSync: sync({ id: 1 }) }));
    fixture.componentRef.setInput('canRebuild', true);
    reloads = 0;
    fixture.componentInstance.reload.subscribe(() => reloads++);
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  it('shows scope, counts and failures, rebuilds and follows the sync', fakeAsync(() => {
    expect(el.querySelector('[data-test="graph-scope"]')!.textContent).toContain('bpa_final_1');
    expect(el.querySelector('[data-test="graph-counts"]')!.textContent).toContain('1,596 nodes');
    expect(el.textContent).toContain('125 tables');
    expect(el.querySelector('[data-test="graph-failures"]')!.textContent).toContain('timeout');
    expect(el.textContent).toContain('Last success');
    api.sync.and.returnValues(of(sync({ id: 9, status: 'RUNNING', finishedAt: null })), of(sync({ id: 9 })));
    el.querySelector<HTMLButtonElement>('[data-test="graph-rebuild"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="graph-rebuilding"]')).not.toBeNull();
    tick(SYNC_POLL_MS);
    fixture.detectChanges();
    expect(el.querySelector('[data-test="graph-rebuilding"]')).toBeNull();
    expect(toast.success).toHaveBeenCalledWith('1603 nodes and 2051 links written.', 'Graph rebuilt');
    expect(reloads).toBe(1);
    discardPeriodicTasks();
  }));

  it('reports a failed sync, a lost poll and a 503 on start', fakeAsync(() => {
    api.sync.and.returnValue(of(sync({ status: 'FAILED', error: 'Neo4j went away' })));
    el.querySelector<HTMLButtonElement>('[data-test="graph-rebuild"]')!.click();
    tick();
    expect(toast.error).toHaveBeenCalledWith('Neo4j went away', 'Graph rebuild failed');
    api.sync.and.returnValue(of(sync({ status: 'FAILED', error: null, nodesWritten: null, edgesWritten: null })));
    el.querySelector<HTMLButtonElement>('[data-test="graph-rebuild"]')!.click();
    tick();
    expect(toast.error).toHaveBeenCalledWith('The rebuild failed.', 'Graph rebuild failed');
    api.sync.and.returnValue(throwError(() => new ApiError(500, 'lost')));
    el.querySelector<HTMLButtonElement>('[data-test="graph-rebuild"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="graph-rebuild-error"]')!.textContent).toContain('lost');
    api.rebuild.and.returnValue(throwError(() => new ApiError(503, 'The graph (Neo4j) is not reachable')));
    el.querySelector<HTMLButtonElement>('[data-test="graph-rebuild"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="graph-rebuild-error"]')!.textContent).toContain('not reachable');
    el.querySelector<HTMLButtonElement>('[aria-label="Refresh the graph status"]')!.click();
    // Two finished (failed) syncs asked for a reload, then the refresh button.
    expect(reloads).toBe(3);
  }));

  it('shows nothing to rebuild for readers and an empty scope as every schema', () => {
    fixture.componentRef.setInput('canRebuild', false);
    fixture.componentRef.setInput('status', status({ scopeSchemas: [] }));
    fixture.detectChanges();
    expect(el.querySelector('[data-test="graph-rebuild"]')).toBeNull();
    expect(el.querySelector('[data-test="graph-scope"]')!.textContent).toContain('Every schema');
  });
});
