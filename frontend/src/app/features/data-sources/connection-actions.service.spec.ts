import { TestBed, fakeAsync, flush } from '@angular/core/testing';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { ConnectionActions } from './connection-actions.service';
import { DeleteConnectionDialogComponent } from './list/delete-connection-dialog.component';
import { connection } from './testing/connection-fixtures';

describe('ConnectionActions', () => {
  let actions: ConnectionActions;
  let api: jasmine.SpyObj<ConnectionApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: jasmine.SpyObj<DialogService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['testSaved', 'scan', 'update']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open']);
    TestBed.configureTestingModule({
      providers: [
        { provide: ConnectionApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    actions = TestBed.inject(ConnectionActions);
  });

  it('test: a good result is toasted with the latency and version and recorded on the connection', () => {
    api.testSaved.and.returnValue(of({ ok: true, millis: 42, message: null, serverVersion: 'PostgreSQL 16.2' }));
    let out = connection({ lastTestOk: false, lastError: 'old' });
    actions.test(out).subscribe((c) => (out = c));
    expect(toast.success).toHaveBeenCalledWith('Connected in 42 ms · PostgreSQL 16.2.', 'Sales DW');
    expect(out.lastTestOk).toBeTrue();
    expect(out.lastError).toBeNull();
  });

  it('test: a failed result and a request error are toasted', () => {
    api.testSaved.and.returnValue(of({ ok: false, millis: 5, message: 'password authentication failed', serverVersion: null }));
    let out = connection();
    actions.test(out).subscribe((c) => (out = c));
    expect(toast.error).toHaveBeenCalledWith('password authentication failed', 'Sales DW: could not connect');
    expect(out.lastTestOk).toBeFalse();
    expect(out.lastError).toBe('password authentication failed');

    api.testSaved.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    const before = connection();
    actions.test(before).subscribe((c) => expect(c).toBe(before));
    expect(toast.error).toHaveBeenCalledWith('Boom', 'Sales DW: the test could not run');
  });

  it('scan: toasts the job id, or the reason it did not start', () => {
    api.scan.and.returnValue(of(12));
    actions.scan(connection()).subscribe((id) => expect(id).toBe(12));
    expect(api.scan).toHaveBeenCalledWith(7, null, { silent: true });
    expect(toast.success).toHaveBeenCalledWith('Scan #12 started. Follow it under Metadata scans.', 'Sales DW');
    api.scan.and.returnValue(throwError(() => new ApiError(409, 'A scan is already running')));
    actions.scan(connection()).subscribe((id) => expect(id).toBeNull());
    expect(toast.error).toHaveBeenCalledWith('A scan is already running', 'Sales DW: the scan did not start');
  });

  it('setEnabled: saves the status and says what it means', () => {
    api.update.and.returnValue(of(connection({ status: 'DISABLED' })));
    actions.setEnabled(connection(), false).subscribe();
    expect(api.update).toHaveBeenCalledWith(7, { status: 'DISABLED' });
    expect(toast.success.calls.mostRecent().args[0]).toContain('is disabled');
    api.update.and.returnValue(of(connection()));
    actions.setEnabled(connection({ status: 'DISABLED' }), true).subscribe();
    expect(api.update).toHaveBeenCalledWith(7, { status: 'ACTIVE' });
    expect(toast.success.calls.mostRecent().args[0]).toBe('“Sales DW” is enabled.');
  });

  it('delete: opens the dialog as an alert dialog and toasts when deleted', fakeAsync(async () => {
    dialogs.open.and.returnValue({ closed: of(true) } as never);
    const c = connection();
    let deleted = false;
    void actions.delete(c).then((d) => (deleted = d));
    flush();
    expect(dialogs.open).toHaveBeenCalledWith(DeleteConnectionDialogComponent, { connection: c }, { width: '480px', role: 'alertdialog' });
    expect(deleted).toBeTrue();
    expect(toast.success).toHaveBeenCalledWith('“Sales DW” deleted.');
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    void actions.delete(c).then((d) => (deleted = d));
    flush();
    expect(deleted).toBeFalse();
  }));
});
