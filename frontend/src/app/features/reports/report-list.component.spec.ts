import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Role, WorkspaceView } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of } from 'rxjs';
import { DatasetPickerDialogComponent } from './dialogs/dataset-picker-dialog.component';
import { ReportListComponent } from './report-list.component';
import { fakeAuth, fakeDialogs, listItem, memoryStorage } from './testing/report-fixtures';

const ws = (id: number, myRole: WorkspaceView['myRole']): WorkspaceView => ({ id, name: `WS ${id}`, description: null, createdBy: 'a', createdAt: '', myRole, memberCount: 1 });

describe('ReportListComponent', () => {
  let fixture: ComponentFixture<ReportListComponent>;
  let api: jasmine.SpyObj<ReportApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let router: Router;
  let el: HTMLElement;

  async function render(workspaces: WorkspaceView[], roles: Role[] = []): Promise<void> {
    api = jasmine.createSpyObj<ReportApi>('ReportApi', ['list']);
    api.list.and.returnValue(of([listItem(), listItem({ id: 8, name: 'Other', workspaceId: 6, publishedVersionNo: null, unpublishedChanges: true, description: null })]));
    const wsApi = jasmine.createSpyObj<WorkspaceApi>('WorkspaceApi', ['list']);
    wsApi.list.and.returnValue(of(workspaces));
    dialogs = fakeDialogs();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ReportApi, useValue: api },
        { provide: WorkspaceApi, useValue: wsApi },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(ReportListComponent);
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    el = fixture.nativeElement;
  }

  it('lists reports with status and edit links for contributors', async () => {
    await render([ws(5, 'CONTRIBUTOR'), ws(6, 'VIEWER')]);
    expect(api.list).toHaveBeenCalledWith({ workspaceId: null, q: null });
    const rows = el.querySelectorAll('tbody tr');
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Published v1');
    expect(rows[0].textContent).toContain('Unpublished changes');
    expect(rows[1].textContent).toContain('Draft');
    expect(rows[0].querySelector('[aria-label="Edit Tasks by process"]')).not.toBeNull();
    expect(rows[1].querySelector('[aria-label="Edit Other"]')).toBeNull();
    expect(el.textContent).toContain('New report');
  });

  it('filters by workspace and search text', async () => {
    await render([ws(5, 'ADMIN')]);
    const select = el.querySelector('#reports-workspace') as HTMLSelectElement;
    select.value = '5';
    select.dispatchEvent(new Event('change'));
    const search = el.querySelector('#reports-search') as HTMLInputElement;
    search.value = 'task';
    search.dispatchEvent(new Event('input'));
    for (let i = 0; i < 3; i++) {
      await new Promise((r) => setTimeout(r, 300));
      fixture.detectChanges();
      await fixture.whenStable();
    }
    expect(api.list).toHaveBeenCalledWith({ workspaceId: 5, q: 'task' });
  });

  it('starts a new report from the chosen dataset', async () => {
    await render([ws(5, 'ADMIN'), ws(6, 'VIEWER')]);
    dialogs.answers.set(DatasetPickerDialogComponent, 2);
    fixture.componentInstance.create();
    expect(dialogs.open).toHaveBeenCalledWith(DatasetPickerDialogComponent, { workspaceIds: [5] }, { width: '560px' });
    expect(router.navigate).toHaveBeenCalledWith(['/reports/new'], { queryParams: { datasetId: 2 } });
  });

  it('offers no "New report" to people who only view', async () => {
    await render([ws(6, 'VIEWER')]);
    expect(Array.from(el.querySelectorAll('button')).some((b) => b.textContent!.includes('New report'))).toBeFalse();
  });
});
