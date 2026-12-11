import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ReportListItem } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { RESULT } from '../testing/dashboard-fixtures';
import { DashboardCreateDialogComponent } from './dashboard-create-dialog.component';
import { NoteDialogComponent } from './note-dialog.component';
import { ReportPickerDialogComponent } from './report-picker-dialog.component';
import { TileDialogComponent } from './tile-dialog.component';
import { TileFullscreenDialogComponent } from './tile-fullscreen-dialog.component';
import { VersionsDialogComponent } from './versions-dialog.component';

describe('dashboard dialogs', () => {
  let ref: jasmine.SpyObj<DialogRef<unknown>>;
  let dashboards: jasmine.SpyObj<DashboardApi>;
  let reports: jasmine.SpyObj<ReportApi>;

  beforeEach(() => {
    ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    dashboards = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['create', 'versions', 'restore']);
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['list']);
  });

  async function open<T>(component: Type<T>, data: unknown) {
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
        { provide: DashboardApi, useValue: dashboards },
        { provide: ReportApi, useValue: reports },
        { provide: ToastService, useValue: jasmine.createSpyObj('ToastService', ['success']) },
      ],
    });
    const fixture = TestBed.createComponent(component);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  function type(el: HTMLElement, selector: string, value: string): void {
    const input = el.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('creates an empty dashboard in the chosen workspace', async () => {
    dashboards.create.and.returnValue(of(42));
    const workspaces = [
      { id: 5, name: 'Ops', description: null, createdBy: 'a', createdAt: '', myRole: 'ADMIN' as const, memberCount: 1 },
      { id: 6, name: 'Sales', description: null, createdBy: 'a', createdAt: '', myRole: 'CONTRIBUTOR' as const, memberCount: 1 },
    ];
    const { fixture, el } = await open(DashboardCreateDialogComponent, { workspaces, workspaceId: 6 });
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    expect(el.textContent).toContain('Give the dashboard a name.');
    expect(dashboards.create).not.toHaveBeenCalled();
    type(el, '#dash-name', ' e2e board ');
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(dashboards.create).toHaveBeenCalledWith(
      { workspaceId: 6, name: 'e2e board', description: null, layout: { tiles: [] }, filters: [], note: 'Created' },
      { silent: true },
    );
    expect(ref.close).toHaveBeenCalledWith(42);
  });

  it('shows why creating failed', async () => {
    dashboards.create.and.returnValue(throwError(() => new ApiError(403, 'Contributors only')));
    const { fixture, el } = await open(DashboardCreateDialogComponent, { workspaces: [{ id: 5, name: 'Ops', description: null, createdBy: 'a', createdAt: '', myRole: 'ADMIN', memberCount: 1 }], workspaceId: null });
    type(el, '#dash-name', 'x');
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Contributors only');
  });

  it('returns a version note', async () => {
    const { el } = await open(NoteDialogComponent, { title: 'Save', confirmLabel: 'Save' });
    type(el, '#version-note', '  moved tiles ');
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith('moved tiles');
  });

  it('lists versions and restores an older one', async () => {
    dashboards.versions.and.returnValue(
      of([
        { id: 2, versionNo: 2, name: 'n', note: 'latest', createdBy: 'a', createdAt: '', published: false, latest: true },
        { id: 1, versionNo: 1, name: 'n', note: null, createdBy: 'a', createdAt: '', published: true, latest: false },
      ]),
    );
    dashboards.restore.and.returnValue(of(3));
    const { el } = await open(VersionsDialogComponent, { dashboardId: 9, canRestore: true });
    expect(el.querySelectorAll('li').length).toBe(2);
    expect(el.textContent).toContain('Published');
    const restore = el.querySelector('[aria-label="Restore version 1"]') as HTMLButtonElement;
    expect(el.querySelector('[aria-label="Restore version 2"]')).toBeNull();
    restore.click();
    expect(dashboards.restore).toHaveBeenCalledWith(9, 1);
    expect(ref.close).toHaveBeenCalledWith(true);
  });

  it('picks a report, filtered by search', async () => {
    const r = (id: number, name: string) => ({ id, name, visualType: 'BAR', publishedVersionNo: id === 1 ? null : 1 });
    reports.list.and.returnValue(of([r(1, 'Tasks'), r(2, 'Revenue')] as unknown as ReportListItem[]));
    const { fixture, el } = await open(ReportPickerDialogComponent, { workspaceId: 5 });
    expect(reports.list).toHaveBeenCalledWith({ workspaceId: 5 });
    expect(el.querySelectorAll('.pick').length).toBe(2);
    expect(el.textContent).toContain('Draft');
    type(el, '#report-search', 'rev');
    fixture.detectChanges();
    const picks = el.querySelectorAll<HTMLButtonElement>('.pick');
    expect(picks.length).toBe(1);
    picks[0].click();
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 2 }));
  });

  it('edits text tiles with a sanitized live preview', async () => {
    const { fixture, el } = await open(TileDialogComponent, { type: 'TEXT', titleOverride: null, markdown: '' });
    type(el, '#tile-markdown', '# Hi <script>x</script>');
    fixture.detectChanges();
    expect(el.querySelector('.preview h3')!.textContent).toContain('Hi');
    expect(el.querySelector('.preview script')).toBeNull();
    type(el, '#tile-title', 'Notes');
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith({ titleOverride: 'Notes', markdown: '# Hi <script>x</script>' });
  });

  it('edits a report tile title only', async () => {
    const { el } = await open(TileDialogComponent, { type: 'REPORT', titleOverride: 'Old', markdown: null, defaultTitle: 'Tasks' });
    expect(el.querySelector('#tile-markdown')).toBeNull();
    type(el, '#tile-title', '  ');
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith({ titleOverride: null, markdown: null });
  });

  it('shows a tile full screen', async () => {
    const { el } = await open(TileFullscreenDialogComponent, { title: 'Big', visual: { type: 'KPI', options: {} }, result: RESULT });
    expect(el.querySelector('h2')!.textContent).toBe('Big');
    expect(el.querySelector('eb-chart')).not.toBeNull();
    (el.querySelector('[aria-label="Close full screen"]') as HTMLButtonElement).click();
    expect(ref.close).toHaveBeenCalled();
  });
});
