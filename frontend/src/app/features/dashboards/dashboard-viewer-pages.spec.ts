import { ExportApi } from '@core/api/export-api.service';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, DashboardRun, DashboardTile, DrillThroughTarget, QueryResult } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { PointMenuItem } from '@shared/charts/chart.component';
import { ChartPoint } from '@shared/charts/chart-points';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { DrillThroughNavService } from '@shared/query/drill-through-nav.service';
import { of } from 'rxjs';
import { ECHARTS } from '@features/reports/testing/report-fixtures';
import { DashboardTileComponent } from './dashboard-tile.component';
import { DashboardViewerComponent } from './dashboard-viewer.component';
import { RESULT, dashboard, dataset, datasetField, fakeAi, fakeAuth, fakeDialogs, reportsWithoutTargets } from './testing/dashboard-fixtures';

@Component({ imports: [DashboardViewerComponent], template: `<eb-dashboard-viewer [dashboardId]="1" [page]="page()" />` })
class HostComponent {
  page = signal<string | undefined>(undefined);
}

const BY_REGION: QueryResult = {
  ...RESULT,
  truncated: false,
  warnings: [],
  columns: [
    { name: 'region', label: 'Region', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'region', aggregation: null, timeGrain: null },
    RESULT.columns[1],
  ],
  rows: [['North', 4]],
};

const TARGET: DrillThroughTarget = { reportId: 30, name: 'Orders by region', description: null, datasetId: 2, visualType: 'TABLE', fields: ['region'], keepAllFilters: true };

function tile(id: string, reportId: number | null, x = 0): DashboardTile {
  return { id, type: reportId === null ? 'TEXT' : 'REPORT', reportId, x, y: 0, w: 6, h: 4, titleOverride: null, markdown: reportId === null ? 'Notes' : null };
}

/** Two pages: "Overview" (a region bar drillable along Geo, a text tile) and "Detail" (one table). */
function board(): Dashboard {
  const d = dashboard();
  return {
    ...d,
    version: {
      ...d.version,
      layout: {
        pages: [
          { id: 'p1', name: 'Overview', tiles: [tile('t1', 10), tile('t2', null, 6)] },
          { id: 'p2', name: 'Detail', tiles: [tile('t3', 11)] },
        ],
      },
      filters: [{ id: 'f1', label: 'Process', field: 'proc_name', operator: 'IN', values: ['Alpha'], appliesTo: null }],
    },
    reports: [
      {
        ...d.reports[0],
        visual: { type: 'BAR', options: {} },
        query: { datasetId: 2, dimensions: [{ field: 'region', timeGrain: null }], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [] },
      },
      d.reports[1],
    ],
  };
}

function run(tiles: string[]): DashboardRun {
  return {
    dashboardId: 1,
    versionNo: 2,
    tiles: tiles.map((id) => ({ tileId: id, reportId: 10, result: BY_REGION, errorStatus: null, error: null })),
    elapsedMillis: 1,
    executedAt: '',
  };
}

describe('Dashboard viewer pages, hierarchy drill and drill-through', () => {
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<DashboardApi>;
  let reports: ReturnType<typeof reportsWithoutTargets>;
  let router: Router;
  let el: HTMLElement;

  beforeEach(async () => {
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run']);
    api.get.and.returnValue(of(board()));
    api.run.and.callFake((_id, request) => of(run(request?.pageId === 'p2' ? ['t3'] : ['t1'])));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    const fields = [datasetField('proc_name', 'Process'), datasetField('region', 'Region'), datasetField('city', 'City'), datasetField('store', 'Store')];
    datasets.get.and.returnValue(of({ ...dataset(2, fields), hierarchies: [{ name: 'Geo', levels: ['region', 'city', 'store'] }] }));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    reports = reportsWithoutTargets([TARGET]);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: DashboardApi, useValue: api },
        { provide: ReportApi, useValue: reports },
        { provide: ExportApi, useValue: jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']) },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: fakeDialogs() },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success']) },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(HostComponent);
    await settle();
    el = fixture.nativeElement;
  });

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  function viewer(): DashboardViewerComponent {
    return fixture.debugElement.query(By.directive(DashboardViewerComponent)).componentInstance;
  }

  function tileComponent(i: number): DashboardTileComponent {
    return fixture.debugElement.queryAll(By.directive(DashboardTileComponent))[i].componentInstance;
  }

  function lastRun() {
    return api.run.calls.mostRecent().args[1]!;
  }

  const NORTH: ChartPoint = { label: 'North', values: [{ column: BY_REGION.columns[0], value: 'North' }] };

  it('shows page tabs and runs only the page shown, from the URL', async () => {
    expect(Array.from(el.querySelectorAll('[role="tab"]')).map((t) => t.textContent!.trim())).toEqual(['Overview', 'Detail']);
    expect(lastRun().pageId).toBe('p1');
    expect(el.querySelectorAll('eb-dashboard-tile').length).toBe(2);

    el.querySelectorAll<HTMLButtonElement>('[role="tab"]')[1].click();
    expect(router.navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { page: 'p2' }, replaceUrl: true }));

    fixture.componentInstance.page.set('p2');
    await settle();
    expect(lastRun().pageId).toBe('p2');
    expect(lastRun().filters).withContext('dashboard filters apply on every page').toEqual([jasmine.objectContaining({ id: 'f1', values: ['Alpha'] })]);
    expect(el.querySelectorAll('eb-dashboard-tile').length).toBe(1);
    const runs = api.run.calls.count();
    viewer().selectPage('p2');
    expect(api.run.calls.count()).toBe(runs);
  });

  it('drills a tile along a dataset hierarchy with the clicked value as a filter, and back up', async () => {
    const t = tileComponent(0);
    expect(t.drill()).not.toBeNull();
    const t1 = board().version.layout.pages![0].tiles[0];
    fixture.ngZone!.run(() => viewer().drillDown(t1, NORTH));
    await settle();
    expect(lastRun().drills).toEqual([{ tileId: 't1', field: 'region', hierarchy: 'Geo', level: 'city', filters: [{ field: 'region', operator: 'EQ', values: ['North'] }] }]);
    expect(el.querySelector('[data-test="drill-trail"]')!.textContent).toContain('All › North');
    fixture.ngZone!.run(() => viewer().expand(t1));
    await settle();
    expect(lastRun().drills![0].level).toBe('store');
    fixture.ngZone!.run(() => {
      viewer().drillUp(t1);
      viewer().drillUp(t1);
    });
    await settle();
    expect(lastRun().drills).toBeUndefined();

    fixture.ngZone!.run(() => viewer().drillDown(t1, NORTH));
    fixture.componentInstance.page.set('p2');
    await settle();
    expect(lastRun().drills).withContext('drills stay on their page').toBeUndefined();
  });

  it('offers drill-through to target reports and opens one with the clicked value and the tile filters', async () => {
    expect(reports.drillThroughTargets).toHaveBeenCalledWith(10, 1, 'LATEST');
    const items = (tileComponent(0) as unknown as { menuFor: (p: ChartPoint) => PointMenuItem[] }).menuFor(NORTH);
    expect(items.map((i) => i.label)).toContain('Drill through → Orders by region');

    const t1 = board().version.layout.pages![0].tiles[0];
    viewer().drillThrough(t1, { target: TARGET, point: NORTH });
    const [commands, extras] = (router.navigate as jasmine.Spy).calls.mostRecent().args;
    expect(commands).toEqual(['/reports', 30]);
    expect(extras.queryParams.from).toBe('drillthrough');
    expect(JSON.parse(extras.queryParams.filters)).toEqual([
      { field: 'region', operator: 'IN', values: ['North'] },
      { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
    ]);
    const nav = TestBed.inject(DrillThroughNavService);
    expect(nav.origin()).toEqual(jasmine.objectContaining({ key: 'dashboard:1', label: 'Ops overview' }));
  });

  it('restores filters, selections and drills when coming back from a drill-through', async () => {
    const nav = TestBed.inject(DrillThroughNavService);
    nav.push({
      key: 'dashboard:1',
      url: '/dashboards/1',
      label: 'Ops overview',
      state: { filters: [{ id: 'f1', label: 'Process', field: 'proc_name', operator: 'IN', values: ['Beta'], appliesTo: null }], selections: [], drills: {} },
    });
    nav.back();
    api.get.and.returnValue(of({ ...board(), id: 1 }));
    fixture.destroy();
    fixture = TestBed.createComponent(HostComponent);
    await settle();
    expect(lastRun().filters).toEqual([jasmine.objectContaining({ id: 'f1', values: ['Beta'] })]);
  });
});
