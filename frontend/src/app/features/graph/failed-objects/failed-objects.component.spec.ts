import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { shellAuth } from '@layout/testing/shell-fakes';
import { of, throwError } from 'rxjs';
import { failed } from '../testing/graph-fixtures';
import { FailedObjectsComponent, groupByConnection } from './failed-objects.component';

describe('FailedObjectsComponent', () => {
  let fixture: ComponentFixture<FailedObjectsComponent>;
  let el: HTMLElement;
  let api: { failedObjects: jasmine.Spy; retryFailed: jasmine.Spy };
  let connections: { list: jasmine.Spy };
  let toast: jasmine.SpyObj<ToastService>;
  let retried: number[];

  const objects = [
    failed(),
    failed({ id: 2, objectType: 'VIEW', name: 'v_secret', stage: 'VIEW_DEFINITION', reason: null, lastFailedScanId: null }),
    failed({ id: 3, connectionKey: 'sales', objectType: 'SCHEMA', schema: 'hr', name: null, stage: 'SCHEMA_ACCESS' }),
    failed({ id: 4, status: 'RESOLVED', resolvedAt: '2026-12-11T09:00:00Z' }),
  ];

  function setup(roles: Role[] = ['DATA_ADMIN'], connectionId: number | null = null): void {
    api = {
      failedObjects: jasmine.createSpy('failedObjects').and.returnValue(of(objects)),
      retryFailed: jasmine.createSpy('retryFailed').and.callFake((id: number, ids: number[] | null) => of({ id: 40 + id, objects: ids?.length ?? 2 })),
    };
    connections = { list: jasmine.createSpy('list').and.returnValue(of([{ id: 1, key: 'primary' }, { id: 2, key: 'sales' }])) };
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: GraphApi, useValue: api },
        { provide: ConnectionApi, useValue: connections },
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(FailedObjectsComponent);
    fixture.componentRef.setInput('connectionId', connectionId);
    retried = [];
    fixture.componentInstance.retried.subscribe((id) => retried.push(id));
    el = fixture.nativeElement;
    settle();
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s)!;

  it('groups ids by connection', () => {
    expect([...groupByConnection(objects)]).toEqual([
      ['primary', [1, 2, 4]],
      ['sales', [3]],
    ]);
  });

  it('lists failures with stage, reason and scan; retries all per connection', fakeAsync(() => {
    setup();
    expect(api.failedObjects).toHaveBeenCalledWith(null, 'FAILED');
    expect(q('[data-test="failed-count"]').textContent).toContain('3');
    const first = q('tr[data-failed="1"]').textContent!;
    expect(first).toContain('locked.secret_table');
    expect(first).toContain('Privileges');
    expect(first).toContain('permission denied');
    expect(q('tr[data-failed="1"] a[href="/scans/31"]')).not.toBeNull();
    expect(q('tr[data-failed="3"]').textContent).toContain('Schema access');
    expect(q('tr[data-failed="3"]').textContent).toContain('sales');
    expect(q('tr[data-failed="4"]').textContent).toContain('Resolved');
    expect(q('tr[data-failed="4"] input')).toBeNull();
    q<HTMLButtonElement>('[data-test="retry-all"]').click();
    settle();
    expect(api.retryFailed).toHaveBeenCalledWith(1, null, { silent: true });
    expect(api.retryFailed).toHaveBeenCalledWith(2, null, { silent: true });
    expect(retried).toEqual([41, 42]);
    expect(toast.success).toHaveBeenCalledWith('Retrying 4 objects. The scan history shows the progress.', 'Retry started');
  }));

  it('retries the selection on the page connection, and reports refusals', fakeAsync(() => {
    setup(['PLATFORM_ADMIN'], 1);
    expect(api.failedObjects).toHaveBeenCalledWith(1, 'FAILED');
    expect(q<HTMLButtonElement>('[data-test="retry-selected"]').disabled).toBeTrue();
    q<HTMLInputElement>('tr[data-failed="2"] input').click();
    settle();
    expect(q('[data-test="retry-selected"]').textContent).toContain('(1)');
    q<HTMLButtonElement>('[data-test="retry-selected"]').click();
    settle();
    expect(connections.list).not.toHaveBeenCalled();
    expect(api.retryFailed).toHaveBeenCalledWith(1, [2], { silent: true });
    expect(toast.success).toHaveBeenCalledWith('Retrying 1 object. The scan history shows the progress.', 'Retry started');

    q<HTMLInputElement>('thead input').click();
    settle();
    api.retryFailed.and.returnValue(throwError(() => new ApiError(404, 'Some of these objects are not open failures')));
    q<HTMLButtonElement>('[data-test="retry-selected"]').click();
    settle();
    expect(toast.error).toHaveBeenCalledWith('Some of these objects are not open failures', 'Could not retry on primary');
    fixture.componentInstance.toggleAll(false);
    settle();
    expect(q<HTMLButtonElement>('[data-test="retry-selected"]').disabled).toBeTrue();
    fixture.componentInstance.toggle(1, true);
    fixture.componentInstance.toggle(1, false);
    settle();
    expect(q<HTMLButtonElement>('[data-test="retry-selected"]').disabled).toBeTrue();
  }));

  it('cannot retry a connection it cannot find', fakeAsync(() => {
    setup();
    connections.list.and.returnValue(throwError(() => new ApiError(403, 'x')));
    q<HTMLButtonElement>('[data-test="retry-all"]').click();
    settle();
    expect(api.retryFailed).not.toHaveBeenCalled();
    expect(toast.error).toHaveBeenCalledWith('Connection “primary” not found', 'Could not retry on primary');
  }));

  it('readers see the list without retry; resolved ones on request; empty and error states', fakeAsync(() => {
    setup(['ANALYST']);
    expect(el.querySelector('[data-test="retry-all"]')).toBeNull();
    expect(el.querySelector('input[aria-label^="Select"]')).toBeNull();
    const resolved = el.querySelector<HTMLInputElement>('.show-resolved input')!;
    resolved.click();
    settle();
    expect(api.failedObjects).toHaveBeenCalledWith(null, 'ALL');
    TestBed.resetTestingModule();

    setup();
    api.failedObjects.and.returnValue(of([]));
    fixture.componentInstance.reload();
    settle();
    expect(el.textContent).toContain('Every object was read');
    api.failedObjects.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    fixture.componentInstance.reload();
    settle();
    expect(el.textContent).toContain('Could not load the failed objects');
  }));
});
