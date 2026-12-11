import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Role, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ToastService } from '@core/notify/toast.service';
import { DashboardCreateDialogComponent } from '@features/dashboards/dialogs/dashboard-create-dialog.component';
import { workspace } from '@features/library/testing/library-fixtures';
import { DatasetPickerDialogComponent } from '@features/reports/dialogs/dataset-picker-dialog.component';
import { WorkspaceCreateDialogComponent } from '@features/workspaces/workspace-create-dialog.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { Observable, of, throwError } from 'rxjs';
import { CreateService } from './create.service';
import { memoryStorage, shellAuth } from './testing/shell-fakes';

describe('CreateService', () => {
  let service: CreateService;
  let dialogs: { open: jasmine.Spy };
  let navigate: jasmine.Spy;
  let toast: jasmine.Spy;
  let closeWith: unknown;

  function setup(roles: Role[], workspaces: WorkspaceView[] | Observable<WorkspaceView[]> = [], current: number | null = null): void {
    closeWith = undefined;
    dialogs = { open: jasmine.createSpy('open').and.callFake(() => ({ closed: of(closeWith) })) };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: WorkspaceApi, useValue: { list: () => (Array.isArray(workspaces) ? of(workspaces) : workspaces) } },
        { provide: DialogService, useValue: dialogs },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage(current ? { 'easybi.workspace': String(current) } : {}) },
      ],
    });
    service = TestBed.inject(CreateService);
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    toast = spyOn(TestBed.inject(ToastService), 'info');
    expect(TestBed.inject(WorkspaceContext).current()).toBe(current);
  }

  describe('kinds', () => {
    it('offers reports and dashboards to everyone, datasets to catalog readers, spaces to space creators', () => {
      setup(['VIEWER']);
      expect(service.kinds()).toEqual(['report', 'dashboard']);
      TestBed.resetTestingModule();
      setup(['ANALYST']);
      expect(service.kinds()).toEqual(['report', 'dashboard', 'dataset']);
      TestBed.resetTestingModule();
      setup(['PLATFORM_ADMIN']);
      expect(service.kinds()).toEqual(['report', 'dashboard', 'dataset', 'space', 'data']);
      TestBed.resetTestingModule();
      setup(['DATA_ADMIN']);
      expect(service.kinds()).toEqual(['report', 'dashboard', 'dataset', 'space', 'data']);
    });
  });

  describe('data', () => {
    it('Get data opens the gallery', async () => {
      setup(['DATA_ADMIN']);
      await service.create('data');
      expect(navigate).toHaveBeenCalledWith(['/data/get']);
      expect(dialogs.open).not.toHaveBeenCalled();
    });
  });

  describe('dataset', () => {
    it('opens the builder in the first space the user can build in', async () => {
      setup(['ANALYST'], [workspace(1, 'Read only', 'VIEWER'), workspace(2, 'Mine'), workspace(3, 'Also mine', 'ADMIN')]);
      await service.create('dataset');
      expect(navigate).toHaveBeenCalledWith(['/datasets/new'], { queryParams: { workspaceId: 2 } });
    });

    it('prefers the current space when the user can build there', async () => {
      setup(['ANALYST'], [workspace(2, 'Mine'), workspace(3, 'Also mine', 'ADMIN')], 3);
      await service.create('dataset');
      expect(navigate).toHaveBeenCalledWith(['/datasets/new'], { queryParams: { workspaceId: 3 } });
    });

    it('explains when there is no space to build in', async () => {
      setup(['ANALYST'], [workspace(1, 'Read only', 'VIEWER')]);
      await service.create('dataset');
      expect(navigate).not.toHaveBeenCalled();
      expect(toast).toHaveBeenCalledWith(jasmine.stringContaining("You can't create datasets"));
    });
  });

  describe('report', () => {
    it('asks for a dataset in the editable spaces, then opens the designer', async () => {
      setup(['VIEWER'], [workspace(1, 'Read only', 'VIEWER'), workspace(2, 'Mine')]);
      closeWith = 5;
      await service.create('report');
      expect(dialogs.open).toHaveBeenCalledWith(DatasetPickerDialogComponent, { workspaceIds: [2] }, { width: '560px' });
      expect(navigate).toHaveBeenCalledWith(['/reports/new'], { queryParams: { datasetId: 5 } });
    });

    it('stays put when the picker is cancelled', async () => {
      setup(['VIEWER'], [workspace(2, 'Mine')]);
      await service.create('report');
      expect(dialogs.open).toHaveBeenCalled();
      expect(navigate).not.toHaveBeenCalled();
    });

    it('explains when spaces cannot be loaded', async () => {
      setup(['VIEWER'], throwError(() => new Error('down')));
      await service.create('report');
      expect(dialogs.open).not.toHaveBeenCalled();
      expect(toast).toHaveBeenCalledWith(jasmine.stringContaining("You can't create reports"));
    });
  });

  describe('dashboard', () => {
    it('creates in an editable space, preselecting the current one, then opens the editor', async () => {
      const spaces = [workspace(1, 'Read only', 'VIEWER'), workspace(2, 'Mine')];
      setup(['VIEWER'], spaces, 2);
      closeWith = 9;
      await service.create('dashboard');
      expect(dialogs.open).toHaveBeenCalledWith(DashboardCreateDialogComponent, { workspaces: [spaces[1]], workspaceId: 2 });
      expect(navigate).toHaveBeenCalledWith(['/dashboards', 9, 'edit']);
    });

    it('lets platform admins create anywhere, without a preselected space when the current one is elsewhere', async () => {
      setup(['PLATFORM_ADMIN'], [workspace(1, 'Any', null)], 7);
      await service.create('dashboard');
      expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ workspaces: [jasmine.objectContaining({ id: 1 })], workspaceId: null });
      expect(navigate).not.toHaveBeenCalled();
    });

    it('explains when no space allows it', async () => {
      setup(['VIEWER'], [workspace(1, 'Read only', 'VIEWER')]);
      await service.create('dashboard');
      expect(toast).toHaveBeenCalledWith(jasmine.stringContaining("You can't create dashboards"));
    });
  });

  describe('space', () => {
    it('opens the create dialog and then the new space', async () => {
      setup(['PLATFORM_ADMIN']);
      closeWith = 4;
      await service.create('space');
      expect(dialogs.open).toHaveBeenCalledWith(WorkspaceCreateDialogComponent);
      expect(navigate).toHaveBeenCalledWith(['/workspaces', 4]);
    });

    it('does nothing when the dialog is cancelled', async () => {
      setup(['PLATFORM_ADMIN']);
      await service.create('space');
      expect(navigate).not.toHaveBeenCalled();
    });
  });
});
