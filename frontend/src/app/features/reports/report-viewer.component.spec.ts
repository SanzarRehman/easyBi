import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { FeedApi } from '@core/api/feed-api.service';
import { Role } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { ReportVersionsDialogComponent } from './dialogs/versions-dialog.component';
import { ReportViewerComponent } from './report-viewer.component';
import { ECHARTS, RESULT, dataset, fakeAi, fakeAuth, fakeDialogs, report } from './testing/report-fixtures';
import { ExportApi } from '@core/api/export-api.service';
import { DeliveryMenuComponent } from '@features/delivery/delivery-menu.component';

@Component({ imports: [ReportViewerComponent], template: `<eb-report-viewer [reportId]="id()" />` })
class HostComponent {
  id = signal(7);
}

describe('ReportViewerComponent', () => {
  const exportApi = jasmine.createSpyObj<ExportApi>('ExportApi', ['reportXlsx', 'dashboardXlsx']);
  let fixture: ComponentFixture<HostComponent>;
  let api: jasmine.SpyObj<ReportApi>;
  let datasets: jasmine.SpyObj<DatasetApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let toast: jasmine.SpyObj<ToastService>;
  let feed: jasmine.SpyObj<FeedApi>;
  let router: Router;
  let el: HTMLElement;

  function setup(roles: Role[] = [], r = report()): void {
    api = jasmine.createSpyObj<ReportApi>('ReportApi', ['drillThroughTargets', 'get', 'run', 'publish', 'unpublish', 'duplicate', 'delete']);
    api.drillThroughTargets.and.returnValue(of([]));
    api.get.and.returnValue(of(r));
    api.run.and.returnValue(of(RESULT));
    api.publish.and.returnValue(of(undefined));
    api.unpublish.and.returnValue(of(undefined));
    api.duplicate.and.returnValue(of(12));
    api.delete.and.returnValue(of(undefined));
    datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: [], truncated: false, masked: false }));
    dialogs = fakeDialogs();
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info']);
    feed = jasmine.createSpyObj<FeedApi>('FeedApi', ['follows', 'setFollow']);
    feed.follows.and.returnValue(of([]));
    feed.setFollow.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ReportApi, useValue: api },
        { provide: ExportApi, useValue: exportApi },
        { provide: DatasetApi, useValue: datasets },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: FeedApi, useValue: feed },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  async function render(): Promise<void> {
    fixture = TestBed.createComponent(HostComponent);
    await settle();
    el = fixture.nativeElement;
  }

  function viewer(): ReportViewerComponent {
    return fixture.debugElement.query(By.directive(ReportViewerComponent)).componentInstance;
  }

  function buttonNamed(text: string): HTMLButtonElement | undefined {
    return Array.from(el.querySelectorAll<HTMLButtonElement>('button, a')).find((b) => b.textContent!.trim() === text) as HTMLButtonElement | undefined;
  }

  it('runs the report and shows the result, saved filters and actions for admins', async () => {
    setup();
    await render();
    expect(api.get).toHaveBeenCalledWith(7, 'LATEST');
    expect(api.run).toHaveBeenCalledWith(7, { filters: [], version: 'LATEST' });
    expect(el.querySelector('h1')!.textContent).toContain('Tasks by process');
    expect(el.textContent).toContain('Report filters: Process is one of Alpha, Beta');
    expect(el.querySelector('[data-test="result-meta"]')!.textContent).toContain('2 rows');
    for (const label of ['Edit', 'Versions', 'Duplicate', 'Unpublish', 'Publish latest', 'Delete', 'Export CSV']) {
      expect(buttonNamed(label)).withContext(label).toBeTruthy();
    }
    // contributors can switch between the published version and the latest draft
    expect(el.querySelector('[aria-label="Version shown"]')).not.toBeNull();
    viewer().setVersion('PUBLISHED');
    await settle();
    expect(api.get).toHaveBeenCalledWith(7, 'PUBLISHED');
  });

  it('hides editing for viewers', async () => {
    setup(['VIEWER'], report({ myRole: 'VIEWER' }));
    await render();
    expect(buttonNamed('Edit')).toBeUndefined();
    expect(buttonNamed('Delete')).toBeUndefined();
    expect(el.querySelector('[aria-label="Version shown"]')).toBeNull();
    expect(buttonNamed('Export CSV')).toBeTruthy();
  });

  it('adds viewer filters on top of the report and runs with complete ones only', async () => {
    setup();
    await render();
    viewer().addFilter('proc_name');
    viewer().addFilter('missing');
    await settle();
    expect(api.run.calls.mostRecent().args[1]).toEqual({ filters: [], version: 'LATEST' });
    viewer().setFilter(0, { field: 'proc_name', operator: 'IN', values: ['Alpha'] });
    await settle();
    expect(api.run.calls.mostRecent().args[1]).toEqual({ filters: [{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }], version: 'LATEST' });
    viewer().removeFilter(0);
    await settle();
    expect(api.run.calls.mostRecent().args[1]!.filters).toEqual([]);
  });

  it('exports the current result as CSV', async () => {
    setup();
    await render();
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    spyOn(URL, 'createObjectURL').and.returnValue('blob:x');
    viewer().exportCsv();
    expect(click).toHaveBeenCalled();
    expect(URL.createObjectURL).toHaveBeenCalled();
  });

  it('offers Excel, PDF, PNG, print and Subscribe for the report with the filters on screen', async () => {
    setup();
    await render();
    const menu = fixture.debugElement.query(By.directive(DeliveryMenuComponent)).componentInstance as DeliveryMenuComponent;
    expect(menu.kind()).toBe('REPORT');
    expect(menu.itemId()).toBe(7);
    expect(menu.target()).toBe(el.querySelector('.visual-card') as HTMLElement);
    expect(menu.request()).toEqual(jasmine.objectContaining({ filters: [] }));
    expect(menu.filters()).toEqual(jasmine.any(Array));
  });

  it('publishes, unpublishes, duplicates and deletes', async () => {
    setup();
    await render();
    viewer().publish();
    expect(api.publish).toHaveBeenCalledWith(7);
    viewer().unpublish();
    expect(api.unpublish).toHaveBeenCalledWith(7);
    viewer().duplicate();
    expect(router.navigate).toHaveBeenCalledWith(['/reports', 12, 'edit']);
    await viewer().remove();
    expect(api.delete).toHaveBeenCalledWith(7);
    expect(router.navigate).toHaveBeenCalledWith(['/reports']);
    dialogs.answers.set(ReportVersionsDialogComponent, true);
    viewer().versions();
    expect(dialogs.open).toHaveBeenCalled();
  });

  it('keeps the page when the delete is refused or cancelled', async () => {
    setup();
    await render();
    dialogs.confirm.and.resolveTo(false);
    await viewer().remove();
    expect(api.delete).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.delete.and.returnValue(throwError(() => new ApiError(409, 'Used by 1 dashboard')));
    await viewer().remove();
    expect(router.navigate).not.toHaveBeenCalledWith(['/reports']);
  });

  it('shows run errors with a retry, and a not-found state', async () => {
    setup();
    api.run.and.returnValue(throwError(() => new ApiError(504, 'Took too long')));
    await render();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Took too long');
    TestBed.resetTestingModule();
    setup();
    api.get.and.returnValue(throwError(() => new ApiError(404, 'nope')));
    await render();
    expect(el.textContent).toContain('Report not found');
  });

  it('works without the dataset (no extra filters)', async () => {
    setup(['VIEWER'], report({ myRole: 'VIEWER' }));
    datasets.get.and.returnValue(throwError(() => new ApiError(404, 'no')));
    await render();
    expect(el.querySelector('#viewer-add-filter')).toBeNull();
    expect(el.textContent).toContain('Report filters: proc_name is one of Alpha, Beta');
  });
  function followButton(): HTMLButtonElement | null {
    return el.querySelector<HTMLButtonElement>('[data-test="follow-report"]');
  }

  it('follows and unfollows the report', async () => {
    setup();
    await render();
    expect(feed.follows).toHaveBeenCalled();
    expect(followButton()!.getAttribute('aria-pressed')).toBe('false');
    expect(followButton()!.textContent).toContain('Follow');
    followButton()!.click();
    await settle();
    expect(feed.setFollow).toHaveBeenCalledWith(7, true);
    expect(toast.success).toHaveBeenCalledWith("You'll see changes to this report in your feed.");
    expect(followButton()!.getAttribute('aria-pressed')).toBe('true');
    expect(followButton()!.textContent).toContain('Following');
    followButton()!.click();
    await settle();
    expect(feed.setFollow).toHaveBeenCalledWith(7, false);
    expect(toast.success).toHaveBeenCalledWith('Unfollowed');
    expect(followButton()!.getAttribute('aria-pressed')).toBe('false');
  });

  it('shows the report as followed and puts the state back when the server refuses', async () => {
    setup(['VIEWER'], report({ myRole: 'VIEWER' }));
    feed.follows.and.returnValue(of([{ reportId: 7, name: 'Tasks', workspaceId: 5, workspaceName: 'Ops', followedAt: '', lastCheckedAt: null, lastError: null }]));
    await render();
    expect(followButton()!.getAttribute('aria-pressed')).toBe('true');
    feed.setFollow.and.returnValue(throwError(() => new ApiError(500, 'nope')));
    followButton()!.click();
    await settle();
    expect(followButton()!.getAttribute('aria-pressed')).toBe('true');
    expect(toast.success).not.toHaveBeenCalled();
  });

  it('hides the follow button when follows cannot be loaded', async () => {
    setup();
    feed.follows.and.returnValue(throwError(() => new ApiError(503, 'down')));
    await render();
    expect(followButton()).toBeNull();
    viewer().toggleFollow();
    expect(feed.setFollow).not.toHaveBeenCalled();
  });
});
