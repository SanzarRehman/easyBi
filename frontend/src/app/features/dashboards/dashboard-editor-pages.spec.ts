import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dashboard, DashboardPage, DashboardRequest, DashboardTile } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of } from 'rxjs';
import { DashboardEditorComponent } from './dashboard-editor.component';
import { NoteDialogComponent } from './dialogs/note-dialog.component';
import { RESULT, RUN, dashboard, dataset, fakeAi, fakeAuth, fakeDialogs } from './testing/dashboard-fixtures';

@Component({ imports: [DashboardEditorComponent], template: `<eb-dashboard-editor [dashboardId]="1" [page]="page" />` })
class HostComponent {
  page: string | undefined = 'p2';
}

function tile(id: string, reportId: number, x = 0): DashboardTile {
  return { id, type: 'REPORT', reportId, x, y: 0, w: 6, h: 4, titleOverride: null, markdown: null };
}

function board(): Dashboard {
  const d = dashboard();
  return {
    ...d,
    version: {
      ...d.version,
      layout: {
        pages: [
          { id: 'p1', name: 'Overview', tiles: [tile('t1', 10), tile('t2', 11, 6)] },
          { id: 'p2', name: 'Detail', tiles: [tile('t4', 10)] },
        ],
      },
    },
  };
}

describe('DashboardEditorComponent pages', () => {
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<DashboardApi>;
  let reports: jasmine.SpyObj<ReportApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;

  beforeEach(async () => {
    api = jasmine.createSpyObj<DashboardApi>('DashboardApi', ['get', 'run', 'save']);
    api.get.and.returnValue(of(board()));
    api.run.and.returnValue(of({ ...RUN, tiles: [{ ...RUN.tiles[0], tileId: 't4' }] }));
    api.save.and.returnValue(of(3));
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['get', 'run']);
    reports.run.and.returnValue(of(RESULT));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.callFake((id: number) => of(dataset(id)));
    dialogs = fakeDialogs();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DashboardApi, useValue: api },
        { provide: ReportApi, useValue: reports },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth([]) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']) },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  function editor(): DashboardEditorComponent {
    return fixture.debugElement.query(By.directive(DashboardEditorComponent)).componentInstance;
  }

  function view() {
    return editor() as unknown as { tiles: () => DashboardTile[]; pageId: () => string; allPages: () => DashboardPage[] };
  }

  async function saved(): Promise<DashboardRequest> {
    dialogs.answers.set(NoteDialogComponent, '');
    expect(await editor().save()).toBeTrue();
    return api.save.calls.mostRecent().args[1] as DashboardRequest;
  }

  it('opens the page from the URL, previews it and saves every page', async () => {
    expect(view().pageId()).toBe('p2');
    expect(view().tiles().map((t) => t.id)).toEqual(['t4']);
    expect(api.run).toHaveBeenCalledWith(1, { version: 'LATEST', pageId: 'p2' });
    expect(fixture.nativeElement.querySelectorAll('[role="tab"]').length).toBe(2);

    editor().selectPage('p1');
    expect(view().tiles().map((t) => t.id)).toEqual(['t1', 't2']);
    expect(reports.run).toHaveBeenCalledTimes(2);
    editor().removeTile(view().tiles()[1]);
    const request = await saved();
    expect(request.layout.pages!.map((p) => [p.id, p.tiles.map((t) => t.id)])).toEqual([
      ['p1', ['t1']],
      ['p2', ['t4']],
    ]);
  });

  it('adds, renames, moves, duplicates and deletes pages, and moves a tile to another page', async () => {
    editor().addPage();
    expect(view().allPages().length).toBe(3);
    expect(view().pageId()).toBe(view().allPages()[2].id);
    const added = view().pageId();

    dialogs.answers.set(NoteDialogComponent, 'Regions');
    await editor().pageAction({ id: added, action: 'rename' });
    expect(view().allPages()[2].name).toBe('Regions');
    await editor().pageAction({ id: added, action: 'left' });
    expect(view().allPages().map((p) => p.name)).toEqual(['Overview', 'Regions', 'Detail']);
    await editor().pageAction({ id: added, action: 'right' });
    expect(view().allPages().map((p) => p.name)).toEqual(['Overview', 'Detail', 'Regions']);

    editor().selectPage('p1');
    await editor().pageAction({ id: 'p1', action: 'duplicate' });
    expect(view().allPages().map((p) => p.name)).toEqual(['Overview', 'Overview (copy)', 'Detail', 'Regions']);
    expect(view().allPages()[1].tiles.length).toBe(2);
    const copy = view().pageId();

    editor().selectPage('p1');
    editor().moveTileTo(view().tiles()[0], 'p2');
    expect(view().tiles().map((t) => t.id)).toEqual(['t2']);
    expect(view().allPages().find((p) => p.id === 'p2')!.tiles.map((t) => t.id)).toEqual(['t4', 't1']);

    await editor().pageAction({ id: copy, action: 'delete' });
    expect(dialogs.confirm).toHaveBeenCalled();
    expect(view().allPages().length).toBe(3);
    dialogs.confirm.and.resolveTo(false);
    await editor().pageAction({ id: 'p1', action: 'delete' });
    expect(view().allPages().length).toBe(3);
    await editor().pageAction({ id: added, action: 'delete' });
    expect(view().allPages().map((p) => p.name)).withContext('an empty page goes without asking').toEqual(['Overview', 'Detail']);
  });

  it('returns to the viewer on the page being edited', () => {
    const router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    editor().done();
    expect(router.navigate).toHaveBeenCalledWith(['/dashboards', 1], { queryParams: { page: 'p2' } });
  });
});
