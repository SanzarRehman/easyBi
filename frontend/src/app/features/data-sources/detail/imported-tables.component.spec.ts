import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, ScheduleView } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { copyConnection, csvConnection, importRun, importedTable, restConnection } from '../testing/connection-fixtures';
import { ImportedTablesComponent } from './imported-tables.component';
import { ScheduleDialogComponent } from './schedule-dialog.component';

describe('ImportedTablesComponent', () => {
  let fixture: ComponentFixture<ImportedTablesComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let cache: { invalidate: jasmine.Spy };

  const daily: ScheduleView = { frequency: 'DAILY', time: '06:00', day: null, nextRunAt: '2026-12-12T06:00:00Z', schedulable: true, timeZone: 'Europe/Berlin' };
  const apiTable = () => importedTable({ id: 2, tableName: 'orders', sourceKind: 'API', sourceName: '/orders', schedule: daily, catalogTableId: null });

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['tables', 'refreshTable', 'deleteTable', 'run', 'table']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open', 'confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    cache = { invalidate: jasmine.createSpy('invalidate') };
    api.tables.and.returnValue(of([importedTable(), apiTable()]));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ConnectionApi, useValue: api },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: SchemaCache, useValue: cache },
      ],
    });
  });

  function render(c: ConnectionView = restConnection()): void {
    fixture = TestBed.createComponent(ImportedTablesComponent);
    fixture.componentRef.setInput('connection', c);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const card = (name: string) => el.querySelector<HTMLElement>(`[data-table="${name}"]`)!;
  const names = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="imported-table"]')).map((t) => t.dataset['table']);

  it('shows rows, last refresh, schedule and the actions for each kind of table', fakeAsync(() => {
    render();
    expect(names()).toEqual(['budget_2026', 'orders']);
    const file = card('budget_2026');
    expect(file.textContent).toContain('1,200');
    expect(file.textContent).toContain('Upload a new version to update');
    expect(file.querySelector('a[href="/data/connections/9/upload?table=budget_2026"]')).not.toBeNull();
    expect(file.querySelector('a[href="/catalog/tables/501"]')).not.toBeNull();
    const orders = card('orders');
    expect(orders.textContent).toContain('Every day at 06:00');
    expect(orders.textContent).toContain('Europe/Berlin');
    expect(orders.querySelector('[data-test="refresh-table"]')).not.toBeNull();
    expect(orders.querySelector('a[href^="/catalog/tables"]')).toBeNull();
  }));

  it('tables read from Google Sheets, BigQuery or Athena are refreshed from their source', fakeAsync(() => {
    api.tables.and.returnValue(
      of([
        importedTable({ id: 4, tableName: 'budget', sourceKind: 'GOOGLE_SHEETS', sourceName: 'Google Sheets tab Budget', schedule: daily, catalogTableId: null }),
        importedTable({ id: 5, tableName: 'events', sourceKind: 'BIGQUERY', sourceName: null, schedule: daily, catalogTableId: null }),
        importedTable({ id: 6, tableName: 'items', sourceKind: 'REST_API', sourceName: '/items', schedule: daily, catalogTableId: null }),
      ]),
    );
    render();
    expect(card('budget').querySelector('[data-test="refresh-table"]')).not.toBeNull();
    expect(card('budget').querySelector('a[href*="/upload"]')).toBeNull();
    expect(card('budget').textContent).toContain('From Google Sheets tab Budget');
    expect(card('events').textContent).toContain('From the source');
    expect(card('items').textContent).toContain('From /items');
    expect(card('items').querySelector('[data-test="refresh-table"]')).not.toBeNull();
  }));

  it('refreshes an API table and reloads when the run finishes', fakeAsync(() => {
    api.refreshTable.and.returnValue(of(importRun({ connectionId: 9, tableName: 'orders' })));
    api.run.and.returnValue(of(importRun({ connectionId: 9, tableName: 'orders', status: 'SUCCEEDED', rowsLoaded: 5, millis: 10 })));
    api.table.and.returnValue(of(apiTable()));
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="refresh-table"]')!.click();
    fixture.detectChanges();
    expect(api.refreshTable).toHaveBeenCalledWith(9, 'orders');
    expect(el.querySelector('eb-run-progress [data-status="RUNNING"]')).not.toBeNull();
    expect(card('orders').querySelector<HTMLButtonElement>('[data-test="refresh-table"]')!.disabled).toBeTrue();
    tick(1500);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    expect(api.tables).toHaveBeenCalledTimes(2);
    expect(el.querySelector('eb-run-progress')!.textContent).toContain('Loaded 5 rows');
    discardPeriodicTasks();
  }));

  it('a refresh that does not start re-enables the button', fakeAsync(() => {
    api.refreshTable.and.returnValue(throwError(() => new ApiError(409, 'Already running')));
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="refresh-table"]')!.click();
    fixture.detectChanges();
    expect(card('orders').querySelector<HTMLButtonElement>('[data-test="refresh-table"]')!.disabled).toBeFalse();
  }));

  it('edits the schedule in a dialog', fakeAsync(() => {
    const weekly: ScheduleView = { ...daily, frequency: 'WEEKLY', day: 'FRIDAY', time: '07:30' };
    dialogs.open.and.returnValue({ closed: of(weekly) } as never);
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="edit-schedule"]')!.click();
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledWith(ScheduleDialogComponent, { connectionId: 9, table: jasmine.objectContaining({ tableName: 'orders' }) }, { width: '460px' });
    expect(toast.success).toHaveBeenCalledWith('Every Friday at 07:30.', 'orders');
    expect(card('orders').textContent).toContain('Every Friday at 07:30');
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    card('orders').querySelector<HTMLButtonElement>('[data-test="edit-schedule"]')!.click();
    expect(toast.success).toHaveBeenCalledTimes(1);
  }));

  it('deletes a table after confirming', fakeAsync(() => {
    dialogs.confirm.and.resolveTo(true);
    api.deleteTable.and.returnValue(of(undefined));
    render();
    card('budget_2026').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    fixture.detectChanges();
    expect(api.deleteTable).toHaveBeenCalledWith(9, 'budget_2026', false, { silent: true });
    expect(cache.invalidate).toHaveBeenCalled();
    expect(names()).toEqual(['orders']);
  }));

  it('a table in use is deleted only after a second confirmation', fakeAsync(() => {
    dialogs.confirm.and.resolveTo(true);
    api.deleteTable.and.returnValues(throwError(() => new ApiError(409, '2 datasets use it.')), of(undefined));
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    fixture.detectChanges();
    expect(dialogs.confirm.calls.mostRecent().args[0].message).toContain('2 datasets use it.');
    expect(api.deleteTable).toHaveBeenCalledWith(9, 'orders', true);
    expect(names()).toEqual(['budget_2026']);
  }));

  it('cancelling, a declined force and other errors keep the table', fakeAsync(() => {
    render();
    dialogs.confirm.and.resolveTo(false);
    card('orders').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    expect(api.deleteTable).not.toHaveBeenCalled();

    dialogs.confirm.and.returnValues(Promise.resolve(true), Promise.resolve(false));
    api.deleteTable.and.returnValue(throwError(() => new ApiError(409, 'in use')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    expect(api.deleteTable).toHaveBeenCalledTimes(1);

    dialogs.confirm.and.resolveTo(true);
    api.deleteTable.and.returnValue(throwError(() => new ApiError(500, 'Data store down')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    expect(toast.error).toHaveBeenCalledWith('Data store down');

    api.deleteTable.and.returnValues(throwError(() => new ApiError(409, 'in use')), throwError(() => new ApiError(500, 'x')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="delete-table"]')!.click();
    flush();
    fixture.detectChanges();
    expect(names()).toEqual(['budget_2026', 'orders']);
    expect(toast.success).not.toHaveBeenCalled();
  }));

  it('copied tables say where they come from and can be refreshed; an empty copy connection points to the Copies tab', fakeAsync(() => {
    api.tables.and.returnValue(of([importedTable({ tableName: 'orders', sourceKind: 'DATABASE', sourceName: 'sales.orders' }), importedTable({ id: 3, tableName: 'lines', sourceKind: 'DATABASE', sourceName: null })]));
    render(copyConnection());
    expect(card('orders').textContent).toContain('Copied from sales.orders');
    expect(card('lines').textContent).toContain('Copied from a live database');
    expect(card('orders').querySelector('[data-test="refresh-table"]')).not.toBeNull();
    api.tables.and.returnValue(of([]));
    render(copyConnection());
    expect(el.textContent).toContain('No tables copied yet');
  }));

  it('empty states point to the upload or the endpoint import; errors can be retried', fakeAsync(() => {
    api.tables.and.returnValue(of([]));
    render(csvConnection());
    expect(el.textContent).toContain('Upload a file to create the first table');
    expect(el.querySelector('a[href="/data/connections/8/upload"]')).not.toBeNull();
    render(restConnection());
    expect(el.querySelector('a[href="/data/connections/9/api-import"]')).not.toBeNull();
    api.tables.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render();
    expect(el.textContent).toContain('Could not load the imported tables');
  }));
});
