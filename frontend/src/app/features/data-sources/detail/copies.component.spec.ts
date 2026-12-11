import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, ScheduleView } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { connection, copyOverview, importRun, importedTable } from '../testing/connection-fixtures';
import { CopiesComponent, usagePercent } from './copies.component';
import { CopyTableDialogComponent } from './copy-table-dialog.component';
import { ScheduleDialogComponent } from './schedule-dialog.component';

describe('usagePercent', () => {
  it('is the share of the copy space in use, capped, or null without a cap', () => {
    expect(usagePercent(512, 2048)).toBe(25);
    expect(usagePercent(4096, 2048)).toBe(100);
    expect(usagePercent(1, 0)).toBeNull();
    expect(usagePercent(1, -1)).toBeNull();
  });
});

describe('CopiesComponent', () => {
  let fixture: ComponentFixture<CopiesComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let cache: { invalidate: jasmine.Spy };

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['copies', 'refreshTable', 'deleteTable', 'run', 'table']);
    api.copies.and.returnValue(of(copyOverview()));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open', 'confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    cache = { invalidate: jasmine.createSpy('invalidate') };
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

  function render(c: ConnectionView = connection()): void {
    fixture = TestBed.createComponent(CopiesComponent);
    fixture.componentRef.setInput('connection', c);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const card = (name: string) => q(`[data-table="${name}"]`)!;
  const names = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="copied-table"]')).map((t) => t.dataset['table']);

  it('explains that copies keep the source security and shows the space used', fakeAsync(() => {
    render();
    expect(q('[data-test="copies-note"]')!.textContent).toContain('row and column policies apply to its copy');
    expect(q('[data-test="copies-note"]')!.textContent).toContain('not with this connection');
    expect(q('[data-test="copies-usage"]')!.textContent).toContain('512 MB of 2,048 MB');
    expect(q<HTMLProgressElement>('[data-test="copies-usage"] progress')!.value).toBe(25);
    expect(q('[data-test="copies-connection"]')!.getAttribute('href')).toBe('/data/connections/12');
    expect(q('[data-test="copies-runs"]')!.getAttribute('href')).toBe('/data/connections/12?tab=runs');
  }));

  it('lists copies with rows, size, source, truncation and the last error', fakeAsync(() => {
    render();
    expect(names()).toEqual(['orders', 'customers']);
    expect(card('orders').textContent).toContain('sales.orders');
    expect(card('orders').textContent).toContain('5,400');
    expect(card('orders').querySelector('[data-test="copy-truncated"]')).toBeNull();
    expect(card('orders').querySelector('a[href="/catalog/tables/601"]')).not.toBeNull();
    expect(card('customers').querySelector('[data-test="copy-truncated"]')).not.toBeNull();
    expect(card('customers').querySelector('[data-test="copy-error"]')!.textContent).toContain('timeout');
  }));

  it('copies a table in a dialog and follows the load; the first copy reloads for the links', fakeAsync(() => {
    api.copies.and.returnValue(of(copyOverview({ copyConnectionId: null, copyConnectionKey: null, tables: [] })));
    dialogs.open.and.returnValue({ closed: of(importRun({ connectionId: 12, tableName: 'orders' })) } as never);
    api.run.and.returnValue(of(importRun({ connectionId: 12, tableName: 'orders' })));
    render();
    expect(el.textContent).toContain('No copies yet');
    expect(q('[data-test="copies-connection"]')).toBeNull();
    q<HTMLButtonElement>('[data-test="copy-table"]')!.click();
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledWith(
      CopyTableDialogComponent,
      jasmine.objectContaining({ connectionId: 7, connectionName: 'Sales DW', existing: null }),
      { width: '520px' },
    );
    expect(api.copies).toHaveBeenCalledTimes(2);
    expect(q('eb-run-progress')).not.toBeNull();
    expect(q<HTMLButtonElement>('[data-test="copy-table"]')!.disabled).toBeTrue();
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('copies again with other settings; a cancelled dialog changes nothing', fakeAsync(() => {
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-again"]')!.click();
    fixture.detectChanges();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({ existing: jasmine.objectContaining({ tableName: 'orders' }) }));
    expect(q('eb-run-progress')).toBeNull();
    expect(api.copies).toHaveBeenCalledTimes(1);
  }));

  it('a disabled connection cannot copy', fakeAsync(() => {
    render(connection({ status: 'DISABLED' }));
    expect(q<HTMLButtonElement>('[data-test="copy-table"]')!.disabled).toBeTrue();
    q<HTMLButtonElement>('[data-test="copy-table"]')!.click();
    expect(dialogs.open).not.toHaveBeenCalled();
  }));

  it('refreshes through the copy connection; a refused refresh re-enables the buttons', fakeAsync(() => {
    api.refreshTable.and.returnValue(throwError(() => new ApiError(409, 'Already running')));
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-refresh"]')!.click();
    fixture.detectChanges();
    expect(api.refreshTable).toHaveBeenCalledWith(12, 'orders');
    expect(card('orders').querySelector<HTMLButtonElement>('[data-test="copy-refresh"]')!.disabled).toBeFalse();

    api.refreshTable.and.returnValue(of(importRun({ connectionId: 12, tableName: 'orders' })));
    api.run.and.returnValue(of(importRun({ connectionId: 12, tableName: 'orders', status: 'SUCCEEDED', rowsLoaded: 5, millis: 3 })));
    api.table.and.returnValue(of(importedTable({ tableName: 'orders', sourceKind: 'DATABASE' })));
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-refresh"]')!.click();
    fixture.detectChanges();
    expect(q('eb-run-progress')).not.toBeNull();
    tick(1500);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    expect(cache.invalidate).toHaveBeenCalled();
    expect(api.copies.calls.count()).toBeGreaterThan(1);
    fixture.destroy();
    discardPeriodicTasks();
  }));

  it('edits the schedule on the copy connection', fakeAsync(() => {
    const weekly: ScheduleView = { frequency: 'WEEKLY', time: '07:30', day: 'FRIDAY', nextRunAt: null, schedulable: true, timeZone: null };
    dialogs.open.and.returnValue({ closed: of(weekly) } as never);
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-schedule"]')!.click();
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledWith(ScheduleDialogComponent, { connectionId: 12, table: jasmine.objectContaining({ tableName: 'orders' }) }, { width: '460px' });
    expect(toast.success).toHaveBeenCalledWith('Every Friday at 07:30.', 'orders');
    expect(card('orders').textContent).toContain('Every Friday at 07:30');
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-schedule"]')!.click();
    expect(toast.success).toHaveBeenCalledTimes(1);
  }));

  it('deletes a copy after confirming; one in use only after a second confirmation', fakeAsync(() => {
    dialogs.confirm.and.resolveTo(true);
    api.deleteTable.and.returnValue(of(undefined));
    render();
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    fixture.detectChanges();
    expect(dialogs.confirm.calls.mostRecent().args[0].message).toContain('sales.orders in the source is not touched');
    expect(api.deleteTable).toHaveBeenCalledWith(12, 'orders', false, { silent: true });
    expect(names()).toEqual(['customers']);
    expect(cache.invalidate).toHaveBeenCalled();

    api.deleteTable.and.returnValues(throwError(() => new ApiError(409, '1 dataset uses it.')), of(undefined));
    card('customers').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    fixture.detectChanges();
    expect(dialogs.confirm.calls.mostRecent().args[0].message).toContain('1 dataset uses it.');
    expect(api.deleteTable).toHaveBeenCalledWith(12, 'customers', true);
    expect(names()).toEqual([]);
  }));

  it('cancelling, a declined force and other errors keep the copy', fakeAsync(() => {
    render();
    dialogs.confirm.and.resolveTo(false);
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    expect(api.deleteTable).not.toHaveBeenCalled();

    dialogs.confirm.and.returnValues(Promise.resolve(true), Promise.resolve(false));
    api.deleteTable.and.returnValue(throwError(() => new ApiError(409, 'in use')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    expect(api.deleteTable).toHaveBeenCalledTimes(1);

    dialogs.confirm.and.resolveTo(true);
    api.deleteTable.and.returnValue(throwError(() => new ApiError(500, 'Data store down')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    expect(toast.error).toHaveBeenCalledWith('Data store down', 'Could not delete the copy');

    api.deleteTable.and.returnValues(throwError(() => new ApiError(409, 'in use')), throwError(() => new ApiError(500, 'x')));
    card('orders').querySelector<HTMLButtonElement>('[data-test="copy-delete"]')!.click();
    flush();
    fixture.detectChanges();
    expect(names()).toEqual(['orders', 'customers']);
    expect(toast.success).not.toHaveBeenCalled();
  }));

  it('shows an error that can be retried', fakeAsync(() => {
    api.copies.and.returnValue(throwError(() => new ApiError(400, 'Not a live database')));
    render();
    expect(el.textContent).toContain('Could not load the copies');
  }));
});
