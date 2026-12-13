import { CdkDragEnd, CdkDragMove } from '@angular/cdk/drag-drop';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, DashboardRequest, DashboardTile, ReportListItem, Role } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DashboardEditorComponent } from './dashboard-editor.component';
import { NoteDialogComponent } from './dialogs/note-dialog.component';
import { ReportPickerDialogComponent } from './dialogs/report-picker-dialog.component';
import { TileDialogComponent } from './dialogs/tile-dialog.component';
import { layoutProblems } from './grid-layout';
import { RESULT, RUN, dashboard, dataset, fakeAi, fakeAuth, fakeDialogs } from './testing/dashboard-fixtures';

@Component({ imports: [DashboardEditorComponent], template: `<eb-dashboard-editor [dashboardId]="id()" />` })
class HostComponent {
  id = signal(1);
}

const PICKED: ReportListItem = {
  id: 20,
  workspaceId: 5,
  workspaceName: 'W',
  name: 'Throughput',
  description: null,
  datasetId: 3,
  visualType: 'TABLE',
  latestVersionNo: 1,
  publishedVersionNo: null,
  unpublishedChanges: true,
  createdBy: 'a',
  createdAt: '',
  updatedBy: 'a',
  updatedAt: '',
  publishedAt: null,
};

describe('DashboardEditorComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<DashboardApi>;
  let reports: jasmine.SpyObj<ReportApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let toast: jasmine.SpyObj<ToastService>;
  let el: HTMLElement;

  function setup(d: Dashboard | Error = dashboard(), roles: Role[] = []): void {
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run', 'save', 'publish']);
    api.get.and.returnValue(d instanceof Error ? throwError(() => d) : of(d));
    api.run.and.returnValue(of(RUN));
    api.save.and.returnValue(of(3));
    api.publish.and.returnValue(of(undefined));
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['get', 'run']);
    reports.run.and.returnValue(of(RESULT));
    reports.get.and.returnValue(
      of({
        id: 20,
        workspaceId: 5,
        myRole: 'ADMIN',
        version: { id: 1, versionNo: 1, name: 'Throughput', description: null, datasetId: 3, visual: { type: 'KPI', options: {} }, query: { datasetId: 3, dimensions: [], measures: [], filters: [], sort: [] }, note: null, createdBy: 'a', createdAt: '', published: false },
        latestVersionNo: 1,
        publishedVersionNo: null,
        createdBy: 'a',
        createdAt: '',
        updatedBy: 'a',
        updatedAt: '',
        publishedBy: null,
        publishedAt: null,
      }),
    );
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.callFake((id: number) => of(dataset(id)));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: [], truncated: false, masked: false }));
    dialogs = fakeDialogs();
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: api },
        { provide: ReportApi, useValue: reports },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
  }

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function editor(): DashboardEditorComponent {
    return fixture.debugElement.query(By.directive(DashboardEditorComponent)).componentInstance;
  }

  function tiles() {
    return (editor() as unknown as { tiles: () => DashboardTile[] }).tiles();
  }

  function status(): string {
    return el.querySelector('.status')!.textContent!.trim();
  }

  it('loads the latest version and previews the saved tiles in one run', async () => {
    setup();
    await render();
    expect(api.get).toHaveBeenCalledWith(1, 'LATEST');
    expect(api.run).toHaveBeenCalledWith(1, { version: 'LATEST', pageId: 'page-1' });
    expect((el.querySelector('#dash-edit-name') as HTMLInputElement).value).toBe('Ops overview');
    expect(el.querySelectorAll('.cell').length).toBe(4);
    expect(el.querySelector('.cell')!.getAttribute('aria-label')).toContain('column 1, row 1, 6 columns wide, 4 rows high');
    expect(status()).toBe('Saved · version 2');
  });

  it('adds a text tile in the first free slot and marks the dashboard dirty', async () => {
    setup();
    await render();
    dialogs.answers.set(TileDialogComponent, { titleOverride: null, markdown: '**Hi**' });
    el.querySelector<HTMLButtonElement>('.tools button:nth-child(2)')!.click();
    fixture.detectChanges();
    const added = tiles()[4];
    expect(added).toEqual(jasmine.objectContaining({ type: 'TEXT', markdown: '**Hi**', w: 6, h: 3 }));
    expect(layoutProblems(tiles())).toEqual([]);
    expect(status()).toBe('Unsaved changes');
    expect(el.querySelector('[data-test="announcer"]')!.textContent).toContain('Text tile added');
  });

  it('adds a report tile from the picker and previews it on its own', async () => {
    setup();
    await render();
    dialogs.answers.set(ReportPickerDialogComponent, PICKED);
    editor().addReport();
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledWith(ReportPickerDialogComponent, { workspaceId: 5 }, jasmine.any(Object));
    expect(reports.get).toHaveBeenCalledWith(20, 'LATEST');
    expect(reports.run).toHaveBeenCalledWith(20, { version: 'LATEST' });
    const added = tiles()[4];
    expect(added).toEqual(jasmine.objectContaining({ type: 'REPORT', reportId: 20, w: 6, h: 6 }));
    expect(el.textContent).toContain('Throughput');
  });

  it('shows a failed preview on the tile', async () => {
    setup();
    await render();
    reports.run.and.returnValue(throwError(() => new ApiError(403, 'No access to x')));
    dialogs.answers.set(ReportPickerDialogComponent, PICKED);
    editor().addReport();
    fixture.detectChanges();
    expect(el.textContent).toContain('No access: No access to x');
  });

  it('moves a focused tile with the arrow keys and resizes with Shift', async () => {
    setup();
    await render();
    const cell = el.querySelectorAll<HTMLElement>('.cell')[2]; // text tile, full width at row 5
    cell.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', shiftKey: true, bubbles: true }));
    fixture.detectChanges();
    expect(tiles()[2]).toEqual(jasmine.objectContaining({ w: 11 }));
    cell.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    fixture.detectChanges();
    expect(tiles()[2]).toEqual(jasmine.objectContaining({ x: 1, w: 11 }));
    expect(el.querySelector('[data-test="announcer"]')!.textContent).toContain('column 2');
    expect(status()).toBe('Unsaved changes');
    // Keys on inner controls are ignored.
    cell.querySelector('button')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    expect(tiles()[2].x).toBe(1);
  });

  it('snaps a pointer drag to cells and clamps it to the grid', async () => {
    setup();
    await render();
    const tile = tiles()[0];
    const reset = jasmine.createSpy('reset');
    editor().onMove(tile, { distance: { x: 5000, y: 0 } } as CdkDragMove);
    fixture.detectChanges();
    expect(el.querySelector('.ghost')).not.toBeNull();
    editor().onMoveEnd(tile, { source: { reset } } as unknown as CdkDragEnd);
    expect(reset).toHaveBeenCalled();
    expect(tiles()[0].x).toBe(6);
    expect(layoutProblems(tiles())).toEqual([]);
    editor().onResize(tiles()[2], { distance: { x: -50000, y: 50000 } } as CdkDragMove);
    editor().onResizeEnd(tiles()[2], { source: { reset } } as unknown as CdkDragEnd);
    expect(tiles()[2]).toEqual(jasmine.objectContaining({ w: 1, h: 100 }));
    // A drop where it started changes nothing.
    const before = tiles();
    editor().onMove(before[1], { distance: { x: 0, y: 0 } } as CdkDragMove);
    editor().onMoveEnd(before[1], { source: { reset } } as unknown as CdkDragEnd);
    expect(tiles()).toBe(before);
  });

  it('saves a new version with a note and a layout the backend accepts', async () => {
    setup();
    await render();
    editor().removeTile(tiles()[0]);
    dialogs.answers.set(NoteDialogComponent, 'Tidy up');
    expect(await editor().save()).toBeTrue();
    const request = api.save.calls.mostRecent().args[1] as DashboardRequest;
    expect(api.save.calls.mostRecent().args[0]).toBe(1);
    expect(request.note).toBe('Tidy up');
    expect(request.workspaceId).toBe(5);
    expect(request.layout.pages![0].tiles.length).toBe(3);
    expect(layoutProblems(request.layout.pages![0].tiles)).toEqual([]);
    expect(request.layout.pages![0].tiles.every((t) => t.x + t.w <= 12 && t.h >= 1 && t.h <= 100)).toBeTrue();
    expect(request.layout.pages![0].tiles.find((t) => t.type === 'TEXT')!.reportId).toBeNull();
    expect(toast.success).toHaveBeenCalledWith('Saved as version 3.');
    fixture.detectChanges();
    expect(status()).toBe('Saved · version 3');
  });

  it('does not save when the note dialog is cancelled or the name is empty', async () => {
    setup();
    await render();
    expect(await editor().save()).toBeFalse();
    expect(api.save).not.toHaveBeenCalled();
    const name = el.querySelector('#dash-edit-name') as HTMLInputElement;
    name.value = '  ';
    name.dispatchEvent(new Event('input'));
    expect(await editor().save()).toBeFalse();
    expect(toast.warning).toHaveBeenCalled();
  });

  it('publishes, saving first when there are changes', async () => {
    setup();
    await render();
    await editor().publish();
    expect(api.save).not.toHaveBeenCalled();
    expect(api.publish).toHaveBeenCalledWith(1);
    editor().removeTile(tiles()[1]);
    dialogs.answers.set(NoteDialogComponent, '');
    await editor().publish();
    expect(api.save).toHaveBeenCalled();
    expect(api.publish).toHaveBeenCalledTimes(2);
  });

  it('edits tile titles and text', async () => {
    setup();
    await render();
    dialogs.answers.set(TileDialogComponent, { titleOverride: 'Notes', markdown: 'New text' });
    editor().editTile(tiles()[2]);
    expect(tiles()[2]).toEqual(jasmine.objectContaining({ titleOverride: 'Notes', markdown: 'New text' }));
    dialogs.answers.set(TileDialogComponent, { titleOverride: 'Main', markdown: 'ignored' });
    editor().editTile(tiles()[0]);
    expect(tiles()[0]).toEqual(jasmine.objectContaining({ titleOverride: 'Main', markdown: null }));
  });

  it('edits dashboard filters: add, relabel, limit to datasets, change field, remove', async () => {
    setup();
    await render();
    const e = editor();
    e.addFilter();
    fixture.detectChanges();
    const filters = () => (e as unknown as { filters: () => Dashboard['version']['filters'] }).filters();
    expect(filters().length).toBe(2);
    const added = filters()[1];
    expect(added).toEqual(jasmine.objectContaining({ field: 'created', label: 'Created', operator: 'RELATIVE_DATE' }));
    expect(el.querySelector('#dash-filter-panel')).not.toBeNull();
    e.changeFilter(added.id, { field: 'proc_name', operator: 'IN', values: ['A'] });
    expect(filters()[1]).toEqual(jasmine.objectContaining({ field: 'proc_name', label: 'Process name', values: ['A'] }));
    e.setFilterLabel(added.id, 'Step');
    e.toggleApplies(added.id, 2, true);
    expect(filters()[1]).toEqual(jasmine.objectContaining({ label: 'Step', appliesTo: [2] }));
    e.toggleApplies(added.id, 2, false);
    expect(filters()[1].appliesTo).toBeNull();
    e.removeFilter(added.id);
    expect(filters().length).toBe(1);
  });

  it('asks before leaving with unsaved changes', async () => {
    setup();
    await render();
    expect(await editor().canLeave()).toBeTrue();
    editor().removeTile(tiles()[0]);
    dialogs.confirm.and.resolveTo(false);
    expect(await editor().canLeave()).toBeFalse();
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    editor().done();
    expect(router.navigate).toHaveBeenCalledWith(['/dashboards', 1]);
  });

  it('refuses editing to workspace viewers', async () => {
    setup(dashboard({ myRole: 'VIEWER' }));
    await render();
    expect(el.textContent).toContain('You cannot edit this dashboard');
    expect(el.querySelector('.grid')).toBeNull();
  });

  it('lets platform admins edit any dashboard', async () => {
    setup(dashboard({ myRole: null }), ['PLATFORM_ADMIN']);
    await render();
    expect(el.querySelector('.grid')).not.toBeNull();
  });

  it('shows not found', async () => {
    setup(new ApiError(404, 'gone'));
    await render();
    expect(el.textContent).toContain('Dashboard not found');
  });

  it('marks every tile failed when the preview run fails', async () => {
    setup();
    api.run.and.returnValue(throwError(() => new ApiError(504, 'Too slow')));
    await render();
    expect(el.querySelectorAll('[data-test="tile-error"]').length).toBe(2);
  });
});
