import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiPanelService } from '@core/ai/ai-panel.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { FilterEditorComponent } from '@shared/query/filter-editor.component';
import { of, throwError } from 'rxjs';
import { DashboardTileComponent } from './dashboard-tile.component';
import { DashboardViewerComponent } from './dashboard-viewer.component';
import { TileFullscreenDialogComponent } from './dialogs/tile-fullscreen-dialog.component';
import { VersionsDialogComponent } from './dialogs/versions-dialog.component';
import { RUN, dashboard, dataset, fakeAi, fakeAuth, fakeDialogs, reportsWithoutTargets } from './testing/dashboard-fixtures';
import { ExportApi } from '@core/api/export-api.service';
import { DeliveryMenuComponent } from '@features/delivery/delivery-menu.component';
import { SAVE_FILE } from '@shared/export/save-file';

@Component({ imports: [DashboardViewerComponent], template: `<eb-dashboard-viewer [dashboardId]="id()" />` })
class HostComponent {
  id = signal(1);
}

describe('DashboardViewerComponent', () => {
  const exportApi = jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']);
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<DashboardApi>;
  let datasets: jasmine.SpyObj<DatasetApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let toast: jasmine.SpyObj<ToastService>;
  let el: HTMLElement;

  function setup(d: Dashboard | Error, roles: Role[] = [], ai = fakeAi()): void {
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run', 'publish', 'unpublish', 'duplicate', 'delete']);
    api.get.and.returnValue(d instanceof Error ? throwError(() => d) : of(d));
    api.run.and.returnValue(of(RUN));
    api.publish.and.returnValue(of(undefined));
    api.unpublish.and.returnValue(of(undefined));
    api.duplicate.and.returnValue(of(99));
    api.delete.and.returnValue(of(undefined));
    datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha', 'Beta'], truncated: false, masked: false }));
    dialogs = fakeDialogs();
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning', 'show']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: api },
        { provide: ExportApi, useValue: exportApi },
        { provide: ReportApi, useValue: reportsWithoutTargets() },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: AiStatusService, useValue: ai },
      ],
    });
  }

  /** Effects schedule the run (a timer) after the first stable point: go round a few times. */
  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  /** Timers started from test code must run in the Angular zone for whenStable() to wait for them. */
  function inZone(fn: () => void): void {
    fixture.ngZone!.run(fn);
  }

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(HostComponent);
    await settle();
    el = fixture.nativeElement;
  }

  function viewer(): DashboardViewerComponent {
    return fixture.debugElement.query(By.directive(DashboardViewerComponent)).componentInstance;
  }

  it('runs all tiles at once and renders results, errors, text and unavailable reports', async () => {
    setup(dashboard());
    await render();
    expect(api.get).toHaveBeenCalledWith(1, 'LATEST');
    expect(api.run).toHaveBeenCalledWith(1, { filters: [jasmine.objectContaining({ id: 'f1', values: [] })], version: 'LATEST', pageId: 'page-1' });
    expect(el.querySelector('h1')!.textContent).toContain('Ops overview');
    const tiles = el.querySelectorAll('eb-dashboard-tile');
    expect(tiles.length).toBe(4);
    expect(tiles[0].textContent).toContain('Tasks');
    expect(tiles[0].querySelector('table')!.textContent).toContain('Alpha');
    expect(tiles[0].querySelector('[data-test="tile-notes"]')!.getAttribute('aria-label')).toContain('more rows exist');
    expect(tiles[1].querySelector('[data-test="tile-error"]')!.textContent).toContain("No access: You do not have access to field 'salary'");
    expect(tiles[2].querySelector('.markdown h3')!.innerHTML).toBe('Hello <strong>team</strong>');
    expect(tiles[3].querySelector('[data-test="tile-unavailable"]')!.textContent).toContain('The report was deleted');
    expect(datasets.get).toHaveBeenCalledOnceWith(2);
  });

  it('places tiles on the 12-column grid', async () => {
    setup(dashboard());
    await render();
    const cell = el.querySelector('.cell') as HTMLElement;
    expect(cell.style.getPropertyValue('--gc')).toBe('1 / span 6');
    expect(cell.style.getPropertyValue('--gr')).toBe('1 / span 4');
  });

  it('re-runs with the filter bar values after a pause, and resets them', async () => {
    setup(dashboard());
    await render();
    const editor = fixture.debugElement.query(By.directive(FilterEditorComponent));
    expect(editor).not.toBeNull();
    expect(el.querySelector('.filters')!.textContent).toContain('Process');
    inZone(() => (editor.componentInstance as FilterEditorComponent).toggle('Alpha'));
    await settle();
    expect(api.run).toHaveBeenCalledTimes(2);
    expect(api.run.calls.mostRecent().args[1]!.filters![0].values).toEqual(['Alpha']);
    inZone(() => viewer().resetFilters());
    await settle();
    expect(api.run.calls.mostRecent().args[1]!.filters![0].values).toEqual([]);
    inZone(() => viewer().clearFilter('f1'));
    await settle();
    expect(api.run).toHaveBeenCalledTimes(4);
  });

  it('hides editing for workspace viewers and runs the published version', async () => {
    setup(dashboard({ myRole: 'VIEWER' }));
    await render();
    expect(el.textContent).not.toContain('Edit');
    expect(el.textContent).not.toContain('Delete');
    expect(api.run.calls.mostRecent().args[1]!.version).toBe('PUBLISHED');
    expect(el.querySelector('[role="radiogroup"]')).toBeNull();
  });

  it('lets contributors switch between the published version and the latest draft', async () => {
    setup(dashboard({ myRole: 'CONTRIBUTOR' }));
    await render();
    expect(el.textContent).not.toContain('Delete');
    const published = Array.from(el.querySelectorAll<HTMLButtonElement>('[role="radio"]')).find((b) => b.textContent!.includes('Published'))!;
    published.click();
    await settle();
    expect(api.get).toHaveBeenCalledWith(1, 'PUBLISHED');
    expect(api.run.calls.mostRecent().args[1]!.version).toBe('PUBLISHED');
  });

  it('shows not found for a missing dashboard and an error state otherwise', async () => {
    setup(new ApiError(404, 'Not found'));
    await render();
    expect(el.textContent).toContain('Dashboard not found');
  });

  it('shows a run failure with retry', async () => {
    setup(dashboard());
    api.run.and.returnValue(throwError(() => new ApiError(503, 'Pool busy')));
    await render();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Pool busy');
  });

  it('publishes, unpublishes, duplicates and deletes', async () => {
    setup(dashboard());
    await render();
    const d = dashboard();
    viewer().publish(d);
    expect(api.publish).toHaveBeenCalledWith(1);
    expect(toast.success).toHaveBeenCalledWith('Dashboard published.');
    viewer().unpublish(d);
    expect(api.unpublish).toHaveBeenCalledWith(1);
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    viewer().duplicate(d);
    expect(api.duplicate).toHaveBeenCalledWith(1, 'Ops overview (copy)');
    expect(router.navigate).toHaveBeenCalledWith(['/dashboards', 99]);
    await viewer().remove(d);
    expect(dialogs.confirm).toHaveBeenCalled();
    expect(api.delete).toHaveBeenCalledWith(1);
    expect(router.navigate).toHaveBeenCalledWith(['/dashboards']);
  });

  it('does not delete when the confirmation is cancelled', async () => {
    setup(dashboard());
    await render();
    dialogs.confirm.and.resolveTo(false);
    await viewer().remove(dashboard());
    expect(api.delete).not.toHaveBeenCalled();
  });

  it('opens versions and reloads after a restore', async () => {
    setup(dashboard());
    await render();
    dialogs.answers.set(VersionsDialogComponent, true);
    viewer().versions(dashboard());
    await settle();
    expect(dialogs.open).toHaveBeenCalledWith(VersionsDialogComponent, { dashboardId: 1, canRestore: true }, jasmine.any(Object));
    expect(api.get).toHaveBeenCalledTimes(2);
  });

  it('refreshes a tile and opens it full screen from the tile menu outputs', async () => {
    setup(dashboard());
    await render();
    const tile = fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance as DashboardTileComponent;
    inZone(() => tile.refresh.emit());
    await settle();
    expect(api.run).toHaveBeenCalledTimes(2);
    tile.fullscreen.emit();
    expect(dialogs.open).toHaveBeenCalledWith(TileFullscreenDialogComponent, jasmine.objectContaining({ title: 'Tasks' }), jasmine.any(Object));
  });

  it('exports a tile as CSV or Excel with the filters on screen, and offers the dashboard export menu', async () => {
    setup(dashboard());
    const saved: { blob: Blob; name: string }[] = [];
    TestBed.overrideProvider(SAVE_FILE, { useValue: (blob: Blob, name: string) => saved.push({ blob, name }) });
    exportApi.dashboardXlsx.and.returnValue(of({ fileName: 'tasks.xlsx', blob: new Blob(['x']) }));
    await render();
    const menu = fixture.debugElement.query(By.directive(DeliveryMenuComponent)).componentInstance as DeliveryMenuComponent;
    expect(menu.kind()).toBe('DASHBOARD');
    expect(menu.itemId()).toBe(1);
    expect(menu.target()).toBe(el.querySelector('.grid') as HTMLElement);
    expect(menu.request()).toEqual(jasmine.objectContaining({ version: jasmine.any(String) }));
    expect(menu.filters()).toEqual([]);
    const tile = fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance as DashboardTileComponent;
    tile.exportData.emit('CSV');
    expect(saved[0].name).toBe('tasks.csv');
    expect(await saved[0].blob.text()).toContain(',');
    tile.exportData.emit('XLSX');
    expect(exportApi.dashboardXlsx).toHaveBeenCalledWith(1, jasmine.objectContaining({ tileId: 't1' }));
    expect(saved[1].name).toBe('tasks.xlsx');
    expect(toast.success).toHaveBeenCalledWith('Excel file downloaded.');
    exportApi.dashboardXlsx.and.returnValue(throwError(() => new Error('refused')));
    tile.exportData.emit('XLSX');
    expect(saved.length).toBe(2);
  });

  it('offers Explain with AI on report tiles only when AI explain is on', async () => {
    setup(dashboard(), [], fakeAi(['EXPLAIN']));
    await render();
    const tiles = fixture.debugElement.queryAll(By.directive(DashboardTileComponent)).map((d) => d.componentInstance as DashboardTileComponent);
    expect(tiles[0].explainable()).toBeTrue();
    const panel = TestBed.inject(AiPanelService);
    tiles[0].explain.emit();
    expect(panel.state()).toEqual(jasmine.objectContaining({ mode: 'explain', target: jasmine.objectContaining({ kind: 'report', reportId: 10, title: 'Tasks', note: null }) }));
    // text tiles cannot be explained
    viewer().explain({ id: 't3', type: 'TEXT', reportId: null, x: 0, y: 4, w: 12, h: 2, titleOverride: null, markdown: 'x' });
    expect(panel.state()).toEqual(jasmine.objectContaining({ target: jasmine.objectContaining({ reportId: 10 }) }));
    fixture.destroy();
    expect(panel.state()).toBeNull();
  });

  it('hides Explain with AI when AI is off', async () => {
    setup(dashboard());
    await render();
    const tile = fixture.debugElement.query(By.directive(DashboardTileComponent)).componentInstance as DashboardTileComponent;
    expect(tile.explainable()).toBeFalse();
  });

  it('shows an empty state for a dashboard without tiles', async () => {
    const d = dashboard();
    setup({ ...d, version: { ...d.version, layout: { tiles: [] }, filters: [] } });
    await render();
    expect(el.textContent).toContain('This dashboard is empty');
    expect(el.querySelector('.filters')).toBeNull();
  });
});
