import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { Component } from '@angular/core';
import { TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { UnverifiedJoin } from '@core/api/graph-models';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { shellAuth } from '@layout/testing/shell-fakes';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { unverified } from '../testing/graph-fixtures';
import { DatasetPublisher, unverifiedJoinsOf } from './dataset-publisher.service';
import { UnverifiedJoinsDialogComponent } from './unverified-joins-dialog.component';
import { UnverifiedJoinsComponent } from './unverified-joins.component';

function conflict(joins: UnverifiedJoin[] | null, detail = '1 join is not backed by a verified relationship.'): ApiError {
  return new ApiError(409, detail, { status: 409, title: 'Unverified joins', detail, ...(joins ? { unverifiedJoins: joins } : {}) } as never);
}

describe('unverifiedJoinsOf', () => {
  it('reads the joins of a 409 only', () => {
    expect(unverifiedJoinsOf(conflict([unverified()]))!.length).toBe(1);
    expect(unverifiedJoinsOf(conflict(null))).toBeNull();
    expect(unverifiedJoinsOf(new ApiError(409, 'x'))).toBeNull();
    expect(unverifiedJoinsOf(new ApiError(400, 'x'))).toBeNull();
    expect(unverifiedJoinsOf('x')).toBeNull();
  });
});

describe('DatasetPublisher', () => {
  let publisher: DatasetPublisher;
  let api: { publish: jasmine.Spy };
  let dialogAnswer: boolean | undefined;
  let dialogs: { open: jasmine.Spy };
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = { publish: jasmine.createSpy('publish').and.returnValue(of(undefined)) };
    dialogAnswer = true;
    dialogs = { open: jasmine.createSpy('open').and.callFake(() => ({ closed: of(dialogAnswer) })) };
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['error', 'success']);
    TestBed.configureTestingModule({
      providers: [
        { provide: DatasetApi, useValue: api },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
    publisher = TestBed.inject(DatasetPublisher);
  });

  it('publishes directly when every join is verified', async () => {
    expect(await publisher.publish(3, 'Tasks')).toBeTrue();
    expect(api.publish).toHaveBeenCalledOnceWith(3, { silent: true });
    expect(dialogs.open).not.toHaveBeenCalled();
  });

  it('on 409 lists the joins and re-sends with the acknowledgement when confirmed', async () => {
    api.publish.and.returnValues(throwError(() => conflict([unverified()])), of(undefined));
    expect(await publisher.publish(3, 'Tasks')).toBeTrue();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ datasetName: 'Tasks', joins: [unverified()] });
    expect(api.publish).toHaveBeenCalledWith(3, { silent: true }, true);
  });

  it('stops when the user cancels, and reports a refused acknowledgement', async () => {
    api.publish.and.returnValue(throwError(() => conflict([unverified()])));
    dialogAnswer = false;
    expect(await publisher.publish(3, 'Tasks')).toBeFalse();
    expect(api.publish).toHaveBeenCalledTimes(1);
    dialogAnswer = true;
    api.publish.and.returnValues(
      throwError(() => conflict([unverified()])),
      throwError(() => new ApiError(409, "Join 'proc' uses relationship 4, which a reviewer rejected")),
    );
    expect(await publisher.publish(3, 'Tasks')).toBeFalse();
    expect(toast.error).toHaveBeenCalledWith("Join 'proc' uses relationship 4, which a reviewer rejected", 'Could not publish the dataset');
  });

  it('shows other errors as a toast', async () => {
    api.publish.and.returnValue(throwError(() => new ApiError(403, 'Only workspace admins can publish')));
    expect(await publisher.publish(3, 'Tasks')).toBeFalse();
    expect(toast.error).toHaveBeenCalledWith('Only workspace admins can publish', 'Could not publish the dataset');
  });
});

describe('UnverifiedJoinsDialogComponent', () => {
  function render(joins: UnverifiedJoin[]) {
    const ref = jasmine.createSpyObj<DialogRef>('DialogRef', ['close']);
    TestBed.configureTestingModule({
      providers: [
        { provide: DIALOG_DATA, useValue: { datasetName: 'Tasks', joins } },
        { provide: DialogRef, useValue: ref },
      ],
    });
    const fixture = TestBed.createComponent(UnverifiedJoinsDialogComponent);
    fixture.detectChanges();
    return { el: fixture.nativeElement as HTMLElement, ref };
  }

  it('asks to publish anyway', () => {
    const { el, ref } = render([unverified(), unverified({ alias: 'b', relationshipState: 'PENDING_REVIEW', relationshipId: 4 })]);
    expect(el.textContent).toContain('2 joins of “Tasks” are not backed');
    expect(el.querySelector('[data-test="uj-list"]')!.textContent).toContain('Not in the registry');
    expect(el.querySelector('[data-test="uj-list"]')!.textContent).toContain('Pending review');
    el.querySelector<HTMLButtonElement>('[data-test="uj-confirm"]')!.click();
    expect(ref.close).toHaveBeenCalledWith(true);
  });

  it('blocks a rejected join', () => {
    const { el, ref } = render([unverified({ relationshipState: 'REJECTED', relationshipId: 4 })]);
    expect(el.querySelector('[data-test="uj-blocked"]')!.textContent).toContain('rejected one of these joins');
    expect(el.querySelector('[data-test="uj-confirm"]')).toBeNull();
    el.querySelector<HTMLButtonElement>('button')!.click();
    expect(ref.close).toHaveBeenCalledWith(false);
  });

  it('labels range and cross joins, which no relationship can back', () => {
    const { el } = render([
      unverified({ kind: 'RANGE', conditions: ['s.sold_on BETWEEN r.valid_from AND r.valid_to'] }),
      unverified({ alias: 'c', kind: 'CROSS', conditions: [] }),
    ]);
    const list = el.querySelector('[data-test="uj-list"]')!.textContent!;
    expect(list).toContain('Range join');
    expect(list).toContain('s.sold_on BETWEEN r.valid_from AND r.valid_to');
    expect(list).toContain('Cross join');
    expect(list).not.toContain('Not in the registry');
  });

  it('words a single join', () => {
    const { el } = render([unverified()]);
    expect(el.textContent).toContain('One join of “Tasks” is not backed');
  });
});

describe('UnverifiedJoinsComponent', () => {
  @Component({
    imports: [UnverifiedJoinsComponent],
    template: `<eb-unverified-joins [joins]="joins" />`,
  })
  class HostComponent {
    joins: UnverifiedJoin[] = [];
  }

  function render(roles: Role[], joins: UnverifiedJoin[]): HTMLElement {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: AuthService, useValue: shellAuth(roles) }] });
    const fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.joins = joins;
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('lists unverified joins with their state and a link for catalog readers', fakeAsync(() => {
    const el = render(['BI_DEVELOPER'], [unverified(), unverified({ alias: 'x', relationshipState: 'REJECTED' })]);
    flush();
    const box = el.querySelector('[data-test="unverified-joins"]')!;
    expect(box.textContent).toContain('2 joins are not verified, 1 rejected');
    expect(box.textContent).toContain('Not in the registry');
    expect(box.querySelector('a[href="/catalog/relationships?state=ALL&tableId=78"]')).not.toBeNull();
  }));

  it('describes range and cross joins by their conditions', () => {
    const el = render(['VIEWER'], [unverified({ kind: 'RANGE', conditions: ['s.day >= r.start'] }), unverified({ alias: 'c', kind: 'CROSS' })]);
    const box = el.querySelector('[data-test="unverified-joins"]')!;
    expect(box.textContent).toContain('s.day >= r.start');
    expect(box.textContent).toContain('Range join');
    expect(box.textContent).toContain('Cross join');
    expect(box.textContent).toContain('each publish needs a reviewer');
  });

  it('hides the link for others and everything when there is nothing to say', () => {
    let el = render(['VIEWER'], [unverified()]);
    expect(el.textContent).toContain('1 join is not verified');
    expect(el.querySelector('a')).toBeNull();
    TestBed.resetTestingModule();
    el = render(['VIEWER'], []);
    expect(el.querySelector('[data-test="unverified-joins"]')).toBeNull();
  });
});
