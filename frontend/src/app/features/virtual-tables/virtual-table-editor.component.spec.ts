import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { AuthService } from '@core/auth/auth.service';
import { Role } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { connection, csvConnection } from '@features/data-sources/testing/connection-fixtures';
import { fakeAuth, sqlError, validation, virtualTable } from './testing/virtual-fixtures';
import { VirtualTableEditorComponent } from './virtual-table-editor.component';

describe('VirtualTableEditorComponent', () => {
  let fixture: ComponentFixture<VirtualTableEditorComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<VirtualTableApi>;
  let connections: jasmine.SpyObj<ConnectionApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;
  let navigate: jasmine.Spy;
  let crumbs: jasmine.SpyObj<BreadcrumbService>;

  function setup(roles: Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN']): void {
    api = jasmine.createSpyObj<VirtualTableApi>('VirtualTableApi', ['get', 'validate', 'create', 'update', 'refresh', 'delete']);
    api.get.and.returnValue(of(virtualTable()));
    connections = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['list']);
    connections.list.and.returnValue(of([connection({ id: 9, name: 'Warehouse' }), csvConnection(), connection()]));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning', 'error', 'info']);
    crumbs = jasmine.createSpyObj<BreadcrumbService>('BreadcrumbService', ['set']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: VirtualTableApi, useValue: api },
        { provide: ConnectionApi, useValue: connections },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: BreadcrumbService, useValue: crumbs },
      ],
    });
    router = TestBed.inject(Router);
    navigate = spyOn(router, 'navigate').and.resolveTo(true);
  }

  function render(inputs: { id?: string; connectionId?: string } = {}): void {
    fixture = TestBed.createComponent(VirtualTableEditorComponent);
    if (inputs.id) fixture.componentRef.setInput('id', inputs.id);
    if (inputs.connectionId) fixture.componentRef.setInput('connectionId', inputs.connectionId);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const sqlInput = () => q<HTMLTextAreaElement>('[data-test="sql-input"]')!;
  function type(selector: string, value: string): void {
    const input = q<HTMLInputElement | HTMLTextAreaElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }
  function click(selector: string): void {
    q<HTMLButtonElement>(selector)!.click();
    flush();
    fixture.detectChanges();
  }

  describe('a new table', () => {
    beforeEach(() => setup());

    it('for a given connection: name, SQL, check with columns and tables read, then create', fakeAsync(() => {
      render({ connectionId: '7' });
      expect(q('[data-test="vt-title"]')!.textContent).toContain('New custom SQL table');
      expect(q('#vt-connection')!.textContent).toContain('Sales DW');
      expect(crumbs.set).toHaveBeenCalledWith([jasmine.objectContaining({ label: 'Custom SQL tables' }), jasmine.objectContaining({ label: 'New custom SQL table' })]);
      expect(q<HTMLButtonElement>('[data-test="vt-check"]')!.disabled).toBeTrue();
      expect(q<HTMLButtonElement>('[data-test="vt-save"]')!.disabled).toBeTrue();

      type('[data-test="vt-name"]', 'Open_Tasks ');
      type('[data-test="sql-input"]', 'select id_, name_ from bpa_final_1.act_ru_task');
      api.validate.and.returnValue(of(validation({ warnings: ['bpa_final_1.act_ru_task'] })));
      click('[data-test="vt-check"]');
      expect(api.validate).toHaveBeenCalledWith(7, 'select id_, name_ from bpa_final_1.act_ru_task');
      expect(q('[data-test="vt-check-result"]')!.textContent).toContain('Check passed');
      expect(q('[data-test="vt-check-result"]')!.textContent).toContain('bpa_final_1.act_ru_task');
      expect(el.querySelectorAll('[data-test="vt-column"]').length).toBe(2);
      expect(q('[data-test="vt-warnings"]')!.textContent).toContain('Security policies do not apply inside this SQL');
      expect(q('[data-test="vt-warnings"]')!.getAttribute('role')).toBe('alert');

      type('[data-test="sql-input"]', 'select id_ from bpa_final_1.act_ru_task');
      expect(q('[data-test="vt-stale"]')).not.toBeNull();

      api.create.and.returnValue(of(virtualTable({ id: 11 })));
      click('[data-test="vt-save"]');
      expect(api.create).toHaveBeenCalledWith({ connectionId: 7, name: 'open_tasks', description: null, sql: 'select id_ from bpa_final_1.act_ru_task' });
      expect(toast.success).toHaveBeenCalledWith(jasmine.stringContaining('created'));
      expect(navigate).toHaveBeenCalledWith(['/catalog/custom-sql', 11], { replaceUrl: true });
    }));

    it('without a connection: choose one of the live connections', fakeAsync(() => {
      render();
      const select = q<HTMLSelectElement>('[data-test="vt-connection"]')!;
      expect(Array.from(select.options).map((o) => o.textContent!.trim())).toEqual(['Choose a live connection…', 'Sales DW', 'Warehouse']);
      select.value = '9';
      select.dispatchEvent(new Event('change'));
      fixture.detectChanges();
      type('[data-test="sql-input"]', 'select 1');
      api.validate.and.returnValue(of(validation({ tables: [] })));
      click('[data-test="vt-check"]');
      expect(api.validate).toHaveBeenCalledWith(9, 'select 1');
      expect(q('[data-test="vt-check-result"]')!.textContent).toContain('No tables');
      select.value = '';
      select.dispatchEvent(new Event('change'));
      fixture.detectChanges();
      expect(q('[data-test="vt-check-result"]')).toBeNull();
      expect(q<HTMLButtonElement>('[data-test="vt-check"]')!.disabled).toBeTrue();
    }));

    it('shows SQL errors with their code, underlines the position and puts the caret there', fakeAsync(() => {
      render({ connectionId: '7' });
      type('[data-test="sql-input"]', 'select id_ from nowhere');
      api.validate.and.returnValue(throwError(() => sqlError('SQL_UNKNOWN_TABLE', 'Table nowhere does not exist', 16)));
      click('[data-test="vt-check"]');
      tick();
      fixture.detectChanges();
      expect(q('[data-test="sql-error"]')!.textContent).toContain('SQL_UNKNOWN_TABLE');
      expect(q('[data-test="sql-error"]')!.textContent).toContain('at character 17');
      expect(q('[data-test="sql-error-span"]')!.textContent).toBe('n');
      expect(sqlInput().selectionStart).toBe(16);
      expect(q('[data-test="vt-check-result"]')).toBeNull();
      type('[data-test="sql-input"]', 'select id_ from somewhere');
      expect(q('[data-test="sql-errors"]')).toBeNull();
    }));

    it('a name error from the server and other errors are shown apart from the SQL', fakeAsync(() => {
      render({ connectionId: '7' });
      type('[data-test="vt-name"]', 'open_tasks');
      type('[data-test="sql-input"]', 'select 1');
      api.create.and.returnValue(throwError(() => sqlError('NAME_TAKEN', 'The name is taken', null, 'name')));
      click('[data-test="vt-save"]');
      expect(q('#vt-name-hint')!.textContent).toContain('The name is taken');
      type('[data-test="vt-name"]', 'open_tasks_2');
      expect(q('#vt-name-hint')!.textContent).not.toContain('The name is taken');

      api.create.and.returnValue(throwError(() => new ApiError(500, 'Source unreachable')));
      click('[data-test="vt-save"]');
      expect(q('[data-test="vt-form-error"]')!.textContent).toContain('Source unreachable');
    }));

    it('a 409 on create means the name is taken on this connection', fakeAsync(() => {
      render({ connectionId: '7' });
      type('[data-test="vt-name"]', 'open_tasks');
      type('[data-test="sql-input"]', 'select 1');
      api.create.and.returnValue(throwError(() => new ApiError(409, '')));
      click('[data-test="vt-save"]');
      expect(q('#vt-name-hint')!.textContent).toContain('already has a custom SQL table named “open_tasks”');
      expect(navigate).not.toHaveBeenCalled();
    }));

    it('checks the name before saving', fakeAsync(() => {
      render({ connectionId: '7' });
      type('[data-test="vt-name"]', '9lives');
      q('[data-test="vt-name"]')!.dispatchEvent(new Event('blur'));
      fixture.detectChanges();
      expect(q('#vt-name-hint')!.textContent).toContain('Use lower-case letters');
      expect(q<HTMLButtonElement>('[data-test="vt-save"]')!.disabled).toBeTrue();
    }));

    it('Ctrl + Enter in the editor checks', fakeAsync(() => {
      render({ connectionId: '7' });
      type('[data-test="sql-input"]', 'select 1');
      api.validate.and.returnValue(of(validation()));
      sqlInput().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', ctrlKey: true }));
      flush();
      expect(api.validate).toHaveBeenCalled();
    }));
  });

  describe('an existing table', () => {
    it('authors change the description and SQL and save', fakeAsync(() => {
      setup();
      render({ id: '5' });
      expect(api.get).toHaveBeenCalledWith(5);
      expect(q('[data-test="vt-title"]')!.textContent).toContain('open_tasks');
      expect(q('[data-test="vt-catalog"]')!.getAttribute('href')).toBe('/catalog/tables/900');
      expect(sqlInput().value).toContain('act_ru_task');
      expect(el.querySelectorAll('[data-test="vt-column"]').length).toBe(2);
      expect(q('[data-test="vt-name"]')).toBeNull();
      expect(q<HTMLButtonElement>('[data-test="vt-save"]')!.disabled).toBeTrue();
      expect(q('[data-test="vt-save"]')!.textContent).toContain('Save');
      type('[data-test="vt-description"]', ' Open tasks ');
      api.update.and.returnValue(of(virtualTable({ description: 'Open tasks' })));
      click('[data-test="vt-save"]');
      expect(api.update).toHaveBeenCalledWith(5, { description: 'Open tasks', sql: 'select id_, name_ from bpa_final_1.act_ru_task' });
      expect(toast.success).toHaveBeenCalledWith('“open_tasks” saved.');
      expect(crumbs.set).toHaveBeenCalledWith([jasmine.anything(), jasmine.objectContaining({ label: 'open_tasks' })]);
    }));

    it('readers see the table read-only, without actions', fakeAsync(() => {
      setup(['BI_DEVELOPER']);
      api.get.and.returnValue(of(virtualTable({ warnings: ['sales.orders'] })));
      render({ id: '5' });
      expect(q('[data-test="vt-readonly"]')).not.toBeNull();
      expect(sqlInput().readOnly).toBeTrue();
      expect(q<HTMLTextAreaElement>('[data-test="vt-description"]')!.readOnly).toBeTrue();
      for (const action of ['vt-check', 'vt-save', 'vt-refresh', 'vt-delete']) expect(q(`[data-test="${action}"]`)).withContext(action).toBeNull();
      expect(q('[data-test="vt-warnings"]')!.textContent).toContain('sales.orders');
      expect(connections.list).not.toHaveBeenCalled();
    }));

    it('readers cannot open the new page', fakeAsync(() => {
      setup(['AUDITOR']);
      render();
      expect(el.textContent).toContain('Only data administrators create custom SQL tables');
    }));

    it('shows the drift of a changed source and the error of a failed one', fakeAsync(() => {
      setup();
      api.get.and.returnValue(of(virtualTable({ status: 'SOURCE_CHANGED', drift: { added: ['due_'], removed: ['name_'], changed: [] } })));
      render({ id: '5' });
      expect(q('[data-test="vt-status"]')!.textContent).toContain('The columns changed');
      expect(q('[data-test="vt-drift"]')!.textContent).toContain('due_');
      expect(q('[data-test="vt-drift"]')!.textContent).toContain('name_');
      expect(q('[data-test="vt-drift"]')!.textContent).not.toContain('Type changed');

      api.get.and.returnValue(of(virtualTable({ status: 'ERROR', lastError: 'relation does not exist' })));
      render({ id: '5' });
      expect(q('[data-test="vt-status"]')!.classList).toContain('eb-banner--danger');
      expect(q('[data-test="vt-last-error"]')!.textContent).toContain('relation does not exist');
    }));

    it('refreshes and says what happened', fakeAsync(() => {
      setup();
      render({ id: '5' });
      api.refresh.and.returnValue(of(virtualTable()));
      click('[data-test="vt-refresh"]');
      expect(api.refresh).toHaveBeenCalledWith(5, { silent: true });
      expect(toast.success).toHaveBeenCalledWith(jasmine.any(String), 'Refreshed');
      api.refresh.and.returnValue(of(virtualTable({ status: 'SOURCE_CHANGED', drift: { added: [], removed: [], changed: ['id_'] } })));
      click('[data-test="vt-refresh"]');
      expect(toast.warning).toHaveBeenCalledWith(jasmine.any(String), 'Source changed');
      expect(q('[data-test="vt-drift"]')!.textContent).toContain('Type changed');
      api.refresh.and.returnValue(of(virtualTable({ status: 'ERROR', lastError: 'boom' })));
      click('[data-test="vt-refresh"]');
      expect(toast.error).toHaveBeenCalledWith('boom', 'Refresh failed');
      api.refresh.and.returnValue(of(virtualTable({ status: 'ERROR', lastError: null })));
      click('[data-test="vt-refresh"]');
      expect(toast.error).toHaveBeenCalledWith('The SQL failed.', 'Refresh failed');
      api.refresh.and.returnValue(throwError(() => new ApiError(500, 'Down')));
      click('[data-test="vt-refresh"]');
      expect(toast.error).toHaveBeenCalledWith('Down', 'Could not refresh');
    }));

    it('deletes after confirming and goes back to the connection', fakeAsync(() => {
      setup();
      render({ id: '5' });
      dialogs.confirm.and.resolveTo(true);
      api.delete.and.returnValue(of(undefined));
      click('[data-test="vt-delete"]');
      expect(api.delete).toHaveBeenCalledWith(5, false, { silent: true });
      expect(toast.success).toHaveBeenCalledWith('“open_tasks” deleted.');
      expect(navigate).toHaveBeenCalledWith(['/data/connections', 7], { queryParams: { tab: 'sql' } });
    }));

    it('a table in use is deleted only after a second, explicit confirmation', fakeAsync(() => {
      setup(['DATA_ADMIN']);
      render({ id: '5' });
      dialogs.confirm.and.resolveTo(true);
      api.delete.and.returnValues(throwError(() => new ApiError(409, '2 datasets use it.')), of(undefined));
      click('[data-test="vt-delete"]');
      const second = dialogs.confirm.calls.mostRecent().args[0];
      expect(second.confirmLabel).toBe('Delete anyway');
      expect(second.message).toContain('2 datasets use it.');
      expect(second.message).toContain('stop working');
      expect(api.delete).toHaveBeenCalledWith(5, true, { silent: true });
      expect(navigate).toHaveBeenCalled();
    }));

    it('cancelling, a declined force and errors keep the table', fakeAsync(() => {
      setup();
      render({ id: '5' });
      dialogs.confirm.and.resolveTo(false);
      click('[data-test="vt-delete"]');
      expect(api.delete).not.toHaveBeenCalled();

      dialogs.confirm.and.returnValues(Promise.resolve(true), Promise.resolve(false));
      api.delete.and.returnValue(throwError(() => new ApiError(409, 'in use')));
      click('[data-test="vt-delete"]');
      expect(api.delete).toHaveBeenCalledTimes(1);

      dialogs.confirm.and.resolveTo(true);
      api.delete.and.returnValue(throwError(() => new ApiError(500, 'Down')));
      click('[data-test="vt-delete"]');
      expect(toast.error).toHaveBeenCalledWith('Down', 'Could not delete');

      api.delete.and.returnValues(throwError(() => new ApiError(409, 'in use')), throwError(() => new ApiError(500, 'Still down')));
      click('[data-test="vt-delete"]');
      expect(toast.error).toHaveBeenCalledWith('Still down', 'Could not delete');
      expect(navigate).not.toHaveBeenCalled();
      expect(q<HTMLButtonElement>('[data-test="vt-delete"]')!.disabled).toBeFalse();
    }));

    it('a missing table says so; other load errors can be retried', fakeAsync(() => {
      setup();
      api.get.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
      render({ id: '5' });
      expect(el.textContent).toContain('Custom SQL table not found');
      api.get.and.returnValue(throwError(() => new ApiError(500, 'Down')));
      render({ id: '5' });
      expect(el.textContent).toContain('Could not load this custom SQL table');
    }));
  });
});
