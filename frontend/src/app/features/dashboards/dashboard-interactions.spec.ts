import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, DashboardRun, QueryResult } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { PointMenuChoice } from '@shared/charts/chart.component';
import { DetailsDialogComponent, DetailsDialogData } from '@shared/charts/details-dialog.component';
import { PointsDialogComponent } from '@shared/charts/points-dialog.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of } from 'rxjs';
import { DashboardTileComponent } from './dashboard-tile.component';
import { DashboardViewerComponent } from './dashboard-viewer.component';
import { RESULT, dashboard, dataset, datasetField, fakeAi, fakeAuth, fakeDialogs, reportsWithoutTargets } from './testing/dashboard-fixtures';
import { ExportApi } from '@core/api/export-api.service';

@Component({ imports: [DashboardViewerComponent], template: `<eb-dashboard-viewer [dashboardId]="1" />` })
class HostComponent {
  id = signal(1);
}

/** Yearly result of the drillable tile t2 (created by year). */
const YEARLY: QueryResult = {
  ...RESULT,
  truncated: false,
  warnings: [],
  columns: [
    { name: 'created__year', label: 'Created (Year)', role: 'DIMENSION', dataType: 'DATE', format: 'DATE', masked: false, field: 'created', aggregation: null, timeGrain: 'YEAR' },
    RESULT.columns[1],
  ],
  rows: [
    ['2025-01-01', 4],
    ['2026-01-01', 6],
  ],
};

const RUN: DashboardRun = {
  dashboardId: 1,
  versionNo: 2,
  tiles: [
    { tileId: 't1', reportId: 10, result: { ...RESULT, truncated: false, warnings: [] }, errorStatus: null, error: null },
    { tileId: 't2', reportId: 11, result: YEARLY, errorStatus: null, error: null },
  ],
  elapsedMillis: 5,
  executedAt: '2026-12-01T00:00:00Z',
};

/** t1: process table on dataset 2; t2: yearly table on dataset 3 (which has no process field). */
function board(): Dashboard {
  const d = dashboard();
  return {
    ...d,
    version: { ...d.version, filters: [{ id: 'f1', label: 'Process', field: 'proc_name', operator: 'IN', values: ['Alpha'], appliesTo: null }] },
    reports: [
      { ...d.reports[0] },
      {
        ...d.reports[1],
        datasetId: 3,
        query: { datasetId: 3, dimensions: [{ field: 'created', timeGrain: 'YEAR' }], measures: [{ field: null, aggregation: 'COUNT' }], filters: [], sort: [] },
      },
      d.reports[2],
    ],
  };
}

describe('Dashboard interactions', () => {
  const exportApi = jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']);
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<DashboardApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let el: HTMLElement;

  beforeEach(async () => {
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run']);
    api.get.and.returnValue(of(board()));
    api.run.and.returnValue(of(RUN));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.callFake((id: number) => of(id === 3 ? dataset(3, [datasetField('created', 'Created', { dataType: 'DATE' })]) : dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    dialogs = fakeDialogs();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: api },
        { provide: ExportApi, useValue: exportApi },
        { provide: ReportApi, useValue: reportsWithoutTargets() },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success']) },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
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

  function tiles(): HTMLElement[] {
    return Array.from(el.querySelectorAll<HTMLElement>('eb-dashboard-tile'));
  }

  function tile(i: number): DashboardTileComponent {
    return fixture.debugElement.queryAll(By.directive(DashboardTileComponent))[i].componentInstance;
  }

  function lastRun() {
    return api.run.calls.mostRecent().args[1]!;
  }

  async function click(target: Element | null, init: MouseEventInit = {}): Promise<void> {
    fixture.ngZone!.run(() => target!.dispatchEvent(new MouseEvent('click', { bubbles: true, ...init })));
    await settle();
  }

  it('cross-filters the other tiles from a clicked value, with a chip and a hint where it cannot apply', async () => {
    expect(lastRun().crossFilters).toBeUndefined();
    await click(tiles()[0].querySelector('.cell-btn'));
    expect(lastRun().crossFilters).toEqual([{ sourceTileId: 't1', filters: [{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }] }]);
    expect(lastRun().filters).toEqual([jasmine.objectContaining({ id: 'f1', values: ['Alpha'] })]);
    const chip = el.querySelector('[data-test="selection-chip"]')!;
    expect(chip.textContent).toContain('Process: Alpha');
    expect(tiles()[0].querySelector('.cell-btn')!.getAttribute('aria-pressed')).toBe('true');
    expect(tiles()[0].querySelector('[data-test="tile-hint"]')).toBeNull();
    expect(tiles()[1].querySelector('[data-test="tile-hint"]')!.textContent).toContain('Not filtered by Process: Alpha');

    await click(chip.querySelector('button'));
    expect(lastRun().crossFilters).toBeUndefined();
    expect(el.querySelector('[data-test="selection-chip"]')).toBeNull();
  });

  it('adds values with Ctrl/Cmd, and Escape clears every selection', async () => {
    await click(tiles()[0].querySelector('.cell-btn'));
    await click(tiles()[1].querySelector('.cell-btn'), { ctrlKey: true });
    expect(lastRun().crossFilters!.map((c) => c.sourceTileId)).toEqual(['t1', 't2']);
    expect(lastRun().crossFilters![1].filters).toEqual([
      { field: 'created', operator: 'GTE', values: ['2025-01-01'] },
      { field: 'created', operator: 'LT', values: ['2026-01-01'] },
    ]);
    expect(el.querySelectorAll('[data-test="selection-chip"]').length).toBe(2);
    expect(el.textContent).toContain('Clear selections');

    const runs = api.run.calls.count();
    fixture.ngZone!.run(() => document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })));
    await settle();
    expect(api.run.calls.count()).toBe(runs + 1);
    expect(lastRun().crossFilters).toBeUndefined();
    fixture.ngZone!.run(() => document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true })));
    await settle();
    expect(api.run.calls.count()).withContext('nothing to clear: no run').toBe(runs + 1);
  });

  it('drills a date tile down, expands it and drills back up, per tile', async () => {
    const toolbar = tiles()[1].querySelector('[data-test="drill-toolbar"]')!;
    expect(toolbar).not.toBeNull();
    expect(tiles()[0].querySelector('[data-test="drill-toolbar"]')).withContext('no date hierarchy').toBeNull();
    expect(toolbar.querySelector<HTMLButtonElement>('[data-test="drill-up"]')!.disabled).toBeTrue();

    await click(toolbar.querySelector('[data-test="drill-mode"]'));
    expect(toolbar.querySelector('[data-test="drill-mode"]')!.getAttribute('aria-pressed')).toBe('true');
    await click(tiles()[1].querySelectorAll('.cell-btn')[1]);
    expect(lastRun().crossFilters).withContext('drill mode drills instead of selecting').toBeUndefined();
    expect(lastRun().drills).toEqual([
      {
        tileId: 't2',
        field: 'created',
        timeGrain: 'QUARTER',
        filters: [
          { field: 'created', operator: 'GTE', values: ['2026-01-01'] },
          { field: 'created', operator: 'LT', values: ['2027-01-01'] },
        ],
      },
    ]);
    expect(tiles()[1].querySelector('[data-test="drill-trail"]')!.textContent).toContain('2026 › by quarter');

    await click(tiles()[1].querySelector('[data-test="drill-expand"]'));
    expect(lastRun().drills![0].timeGrain).toBe('MONTH');
    await click(tiles()[1].querySelector('[data-test="drill-up"]'));
    await click(tiles()[1].querySelector('[data-test="drill-up"]'));
    expect(lastRun().drills).toBeUndefined();
    expect(tiles()[1].querySelector('[data-test="drill-trail"]')).toBeNull();
  });

  it('drops a tile selection when the tile drills', async () => {
    await click(tiles()[1].querySelector('.cell-btn'));
    expect(lastRun().crossFilters!.length).toBe(1);
    await click(tiles()[1].querySelector('[data-test="drill-expand"]'));
    expect(lastRun().crossFilters).toBeUndefined();
    expect(lastRun().drills![0]).toEqual({ tileId: 't2', field: 'created', timeGrain: 'QUARTER', filters: [] });
  });

  it('shows details for a point with every filter that shapes the tile', async () => {
    await click(tiles()[0].querySelector('.cell-btn'));
    const cell = tiles()[1].querySelectorAll('.cell-btn')[0];
    fixture.ngZone!.run(() => cell.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 10, clientY: 10 })));
    await settle();
    const menu = tiles()[1].querySelector('[data-test="point-menu"]')!;
    expect(Array.from(menu.querySelectorAll<HTMLElement>('[data-action]')).map((b) => b.dataset['action'])).toEqual(['select', 'drill', 'details']);
    await click(menu.querySelector('[data-action="details"]'));
    const [component, data] = dialogs.open.calls.mostRecent().args as [unknown, DetailsDialogData];
    expect(component).toBe(DetailsDialogComponent);
    expect(data.reportId).toBe(11);
    expect(data.version).toBe('LATEST');
    expect(data.pointLabel).toBe('2025');
    expect(data.filters).toEqual([
      { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
      { field: 'proc_name', operator: 'IN', values: ['Alpha'] },
      { field: 'created', operator: 'GTE', values: ['2025-01-01'] },
      { field: 'created', operator: 'LT', values: ['2026-01-01'] },
    ]);
  });

  it('offers the point actions from the tile menu through the data points table', async () => {
    dialogs.answers.set(PointsDialogComponent, { action: 'select', point: { values: [{ column: RESULT.columns[0], value: 'Alpha' }], label: 'Alpha' } } satisfies PointMenuChoice);
    fixture.ngZone!.run(() => tile(0)['openPoints']());
    await settle();
    expect(dialogs.open).toHaveBeenCalledWith(PointsDialogComponent, jasmine.objectContaining({ title: 'Tasks' }), jasmine.any(Object));
    expect(lastRun().crossFilters).toEqual([{ sourceTileId: 't1', filters: [{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }] }]);
    fixture.ngZone!.run(() => tile(0).clearSelection.emit());
    await settle();
    expect(lastRun().crossFilters).toBeUndefined();
  });
});
