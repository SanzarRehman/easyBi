import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { FeedApi } from '@core/api/feed-api.service';
import { QueryResult, Report } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { DetailsDialogComponent, DetailsDialogData } from '@shared/charts/details-dialog.component';
import { PointsDialogComponent } from '@shared/charts/points-dialog.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of } from 'rxjs';
import { ReportViewerComponent } from './report-viewer.component';
import { ECHARTS, RESULT, dataset, fakeAi, fakeAuth, fakeDialogs, report } from './testing/report-fixtures';
import { ExportApi } from '@core/api/export-api.service';

@Component({ imports: [ReportViewerComponent], template: `<eb-report-viewer [reportId]="7" />` })
class HostComponent {}

const QUARTERLY: QueryResult = {
  ...RESULT,
  columns: [
    { name: 'created__quarter', label: 'Created (Quarter)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'QUARTER' },
    RESULT.columns[1],
  ],
  rows: [
    ['2026-01-01', 3],
    ['2026-04-01', 5],
  ],
};

function quarterly(): Report {
  const r = report();
  return {
    ...r,
    version: {
      ...r.version,
      visual: { type: 'TABLE', options: { v: 1, wells: { category: [{ field: 'created', timeGrain: 'QUARTER' }], values: [{ field: null, aggregation: 'COUNT' }] } } },
      query: { ...r.version.query, dimensions: [{ field: 'created', timeGrain: 'QUARTER' }], filters: [] },
    },
  };
}

describe('ReportViewerComponent drill and details', () => {
  const exportApi = jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']);
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<ReportApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let el: HTMLElement;

  async function setup(r: Report, result: QueryResult): Promise<void> {
    api = jasmine.createSpyObj<ReportApi>('ReportApi', ['drillThroughTargets', 'get', 'run']);
    api.drillThroughTargets.and.returnValue(of([]));
    api.get.and.returnValue(of(r));
    api.run.and.returnValue(of(result));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha', 'Beta'], truncated: false, masked: false }));
    const feed = jasmine.createSpyObj<FeedApi>('FeedApi', ['follows', 'setFollow']);
    feed.follows.and.returnValue(of([]));
    dialogs = fakeDialogs();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ReportApi, useValue: api },
        { provide: ExportApi, useValue: exportApi },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success']) },
        { provide: FeedApi, useValue: feed },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    fixture = TestBed.createComponent(HostComponent);
    await settle();
    el = fixture.nativeElement;
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  async function click(target: Element | null, init: MouseEventInit = {}): Promise<void> {
    fixture.ngZone!.run(() => target!.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ...init })));
    await settle();
  }

  const lastRun = () => api.run.calls.mostRecent().args[1]!;
  const menu = () => el.querySelector('[data-test="point-menu"]');

  it('drills into a clicked quarter in drill mode, expands and drills back up', async () => {
    await setup(quarterly(), QUARTERLY);
    expect(lastRun()).toEqual({ filters: [], version: 'LATEST' });
    const up = el.querySelector<HTMLButtonElement>('[data-test="drill-up"]')!;
    expect(up.disabled).toBeTrue();

    await click(el.querySelector('[data-test="drill-mode"]'));
    await click(el.querySelectorAll('.cell-btn')[1]);
    expect(lastRun()).toEqual({
      filters: [
        { field: 'created', operator: 'GTE', values: ['2026-04-01'] },
        { field: 'created', operator: 'LT', values: ['2026-07-01'] },
      ],
      version: 'LATEST',
      drill: { field: 'created', timeGrain: 'MONTH' },
    });
    expect(el.querySelector('[data-test="drill-trail"]')!.textContent).toContain('Q2 2026 › by month');

    await click(el.querySelector('[data-test="drill-expand"]'));
    expect(lastRun().drill).toEqual({ field: 'created', timeGrain: 'DAY' });
    expect(el.querySelector<HTMLButtonElement>('[data-test="drill-expand"]')!.disabled).toBeTrue();
    await click(el.querySelector('[data-test="drill-up"]'));
    await click(el.querySelector('[data-test="drill-up"]'));
    expect(lastRun()).toEqual({ filters: [], version: 'LATEST' });
  });

  it('opens the point menu on a click outside drill mode, to drill or show details', async () => {
    await setup(quarterly(), QUARTERLY);
    await click(el.querySelectorAll('.cell-btn')[0]);
    expect(Array.from(menu()!.querySelectorAll<HTMLElement>('[data-action]')).map((b) => b.dataset['action'])).toEqual(['drill', 'details']);
    await click(menu()!.querySelector('[data-action="drill"]'));
    expect(lastRun().drill).toEqual({ field: 'created', timeGrain: 'MONTH' });

    fixture.ngZone!.run(() =>
      el.querySelectorAll('.cell-btn')[0].dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 5, clientY: 5 })),
    );
    await settle();
    await click(menu()!.querySelector('[data-action="details"]'));
    const [component, data] = dialogs.open.calls.mostRecent().args as [unknown, DetailsDialogData];
    expect(component).toBe(DetailsDialogComponent);
    expect(data).toEqual(
      jasmine.objectContaining({
        reportId: 7,
        version: 'LATEST',
        title: 'Tasks by process',
        filters: [
          { field: 'created', operator: 'GTE', values: ['2026-01-01'] },
          { field: 'created', operator: 'LT', values: ['2026-04-01'] },
          { field: 'created', operator: 'GTE', values: ['2026-01-01'] },
          { field: 'created', operator: 'LT', values: ['2026-04-01'] },
        ],
      }),
    );
  });

  it('shows details from the data points table for a report that cannot drill', async () => {
    await setup(report(), RESULT);
    expect(el.querySelector('[data-test="drill-toolbar"]')).toBeNull();
    const viewer = fixture.debugElement.children[0].componentInstance as ReportViewerComponent;
    viewer.addFilter('proc_name');
    viewer.setFilter(0, { field: 'proc_name', operator: 'IN', values: ['Beta'] });
    await settle();
    dialogs.answers.set(PointsDialogComponent, { action: 'details', point: { values: [{ column: RESULT.columns[0], value: 'Alpha' }], label: 'Alpha' } });
    await click(el.querySelector('[data-test="report-points"]'));
    expect(dialogs.open).toHaveBeenCalledWith(PointsDialogComponent, jasmine.objectContaining({ title: 'Tasks by process' }), jasmine.any(Object));
    const data = dialogs.open.calls.mostRecent().args[1] as DetailsDialogData;
    expect(data.pointLabel).toBe('Alpha');
    expect(data.filters).toEqual([
      { field: 'proc_name', operator: 'IN', values: ['Beta'] },
      { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
    ]);
    viewer.drillInto({ values: [], label: '' });
    viewer.expandDrill();
    viewer.drillBack();
    viewer.details({ values: [], label: '' });
    expect(dialogs.open.calls.count()).toBe(2);
  });
});
