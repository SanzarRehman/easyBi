import { ExportApi } from '@core/api/export-api.service';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { FeedApi } from '@core/api/feed-api.service';
import { DrillThroughTarget, Report } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { PointMenuItem } from '@shared/charts/chart.component';
import { ChartPoint } from '@shared/charts/chart-points';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { DrillThroughNavService } from '@shared/query/drill-through-nav.service';
import { of } from 'rxjs';
import { ReportViewerComponent } from './report-viewer.component';
import { ECHARTS, RESULT, dataset, fakeAi, fakeAuth, fakeDialogs, field, report } from './testing/report-fixtures';

@Component({ imports: [ReportViewerComponent], template: `<eb-report-viewer [reportId]="id()" [filters]="filters()" [from]="from()" />` })
class HostComponent {
  id = signal(7);
  filters = signal<string | undefined>(undefined);
  from = signal<string | undefined>(undefined);
}

const TARGET: DrillThroughTarget = { reportId: 8, name: 'Process detail', description: null, datasetId: 2, visualType: 'TABLE', fields: ['proc_name'], keepAllFilters: true };
const ALPHA: ChartPoint = { label: 'Alpha', values: [{ column: RESULT.columns[0], value: 'Alpha' }] };

/** A report grouped by region, a level of the Geo hierarchy (region → proc_name). */
function byRegion(): Report {
  const r = report();
  return {
    ...r,
    version: {
      ...r.version,
      visual: { type: 'TABLE', options: { v: 1, wells: { category: [{ field: 'region' }], values: [{ field: null, aggregation: 'COUNT' }] } } },
      query: { ...r.version.query, dimensions: [{ field: 'region', timeGrain: null }], filters: [] },
    },
  };
}

describe('ReportViewerComponent drill-through and hierarchy drill', () => {
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<ReportApi>;
  let router: Router;

  async function setup(r: Report = report()): Promise<void> {
    api = jasmine.createSpyObj<ReportApi>('ReportApi', ['drillThroughTargets', 'get', 'run']);
    api.drillThroughTargets.and.returnValue(of([TARGET]));
    api.get.and.callFake((id: number) => of({ ...r, id }));
    api.run.and.returnValue(of(RESULT));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    const fields = [...dataset().fields, field('region', 'Region')];
    datasets.get.and.returnValue(of(dataset({ fields, hierarchies: [{ name: 'Geo', levels: ['region', 'proc_name'] }] })));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    const feed = jasmine.createSpyObj<FeedApi>('FeedApi', ['follows', 'setFollow']);
    feed.follows.and.returnValue(of([]));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ReportApi, useValue: api },
        { provide: ExportApi, useValue: jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']) },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: fakeDialogs() },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success']) },
        { provide: FeedApi, useValue: feed },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    spyOn(router, 'navigateByUrl').and.resolveTo(true);
    fixture = TestBed.createComponent(HostComponent);
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  function viewer(): ReportViewerComponent {
    return fixture.debugElement.query(By.directive(ReportViewerComponent)).componentInstance;
  }

  const lastRun = () => api.run.calls.mostRecent().args[1]!;
  const el = () => fixture.nativeElement as HTMLElement;

  it('offers drill-through targets on a point and opens one with the value and the filters added here', async () => {
    await setup();
    await settle();
    expect(api.drillThroughTargets).toHaveBeenCalledWith(7, null, 'LATEST');
    const items = (viewer() as unknown as { menuFor: (p: ChartPoint) => PointMenuItem[] }).menuFor(ALPHA);
    expect(items.map((i) => i.id)).toContain('drillthrough:8');

    fixture.ngZone!.run(() => viewer().addFilter('created'));
    viewer().setFilter(0, { field: 'created', operator: 'GTE', values: ['2026-01-01'] });
    viewer().drillThrough(TARGET, ALPHA);
    const [commands, extras] = (router.navigate as jasmine.Spy).calls.mostRecent().args;
    expect(commands).toEqual(['/reports', 8]);
    expect(JSON.parse(extras.queryParams.filters)).toEqual([
      { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
      { field: 'created', operator: 'GTE', values: ['2026-01-01'] },
    ]);
    expect(extras.queryParams.from).toBe('drillthrough');
    expect(TestBed.inject(DrillThroughNavService).origin()).toEqual(jasmine.objectContaining({ key: 'report:7', label: 'Tasks by process' }));
  });

  it('opens with the URL filters on its own fields, notes the others, and goes back to the source', async () => {
    await setup();
    const nav = TestBed.inject(DrillThroughNavService);
    nav.push({ key: 'dashboard:1', url: '/dashboards/1?page=p2', label: 'Sales', state: {} });
    fixture.componentInstance.filters.set(
      JSON.stringify([
        { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
        { field: 'nowhere', operator: 'EQ', values: [1] },
        { field: 'salary', operator: 'GT', values: [1] },
      ]),
    );
    fixture.componentInstance.from.set('drillthrough');
    await settle();
    expect(lastRun().filters).toEqual([{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }]);
    expect(el().querySelector('[data-test="drillthrough-note"]')!.textContent).toContain('2 filters from the previous view did not apply');
    const back = el().querySelector<HTMLButtonElement>('[data-test="drillthrough-back"]')!;
    expect(back.textContent).toContain('Back to Sales');
    back.click();
    expect(router.navigateByUrl).toHaveBeenCalledWith('/dashboards/1?page=p2');
    expect(nav.origin()).toBeNull();

    fixture.componentInstance.id.set(9);
    fixture.componentInstance.filters.set(undefined);
    await settle();
    expect(lastRun().filters).withContext('another report starts without the previous filters').toEqual([]);
  });

  it('drills along a dataset hierarchy and sends the hierarchy level', async () => {
    await setup(byRegion());
    await settle();
    const north: ChartPoint = { label: 'North', values: [{ column: { ...RESULT.columns[0], name: 'region', field: 'region' }, value: 'North' }] };
    fixture.ngZone!.run(() => viewer().drillInto(north));
    await settle();
    expect(lastRun().drill).toEqual({ field: 'region', hierarchy: 'Geo', level: 'proc_name' });
    expect(lastRun().filters).toEqual([{ field: 'region', operator: 'EQ', values: ['North'] }]);
    expect(el().querySelector('[data-test="drill-trail"]')!.textContent).toContain('All › North');
  });
});
