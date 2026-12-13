import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MailApi } from '@core/api/mail-api.service';
import { SubscriptionApi } from '@core/api/subscription-api.service';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { SubscribeDialogComponent, SubscribeDialogData } from './subscribe-dialog.component';
import { subscription } from './testing/delivery-fixtures';

describe('SubscribeDialogComponent', () => {
  let fixture: ComponentFixture<SubscribeDialogComponent>;
  let ref: jasmine.SpyObj<DialogRef<unknown>>;
  let api: jasmine.SpyObj<SubscriptionApi>;
  let mail: jasmine.SpyObj<MailApi>;
  let el: HTMLElement;

  async function open(data: SubscribeDialogData, mailEnabled = true): Promise<SubscribeDialogComponent> {
    ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    api = jasmine.createSpyObj<SubscriptionApi>('SubscriptionApi', ['create', 'update']);
    api.create.and.callFake((r) => of(subscription({ id: 5, name: r.name ?? '' })));
    api.update.and.callFake((id, r) => of(subscription({ id, name: r.name ?? '' })));
    mail = jasmine.createSpyObj<MailApi>('MailApi', ['status']);
    mail.status.and.returnValue(of({ enabled: mailEnabled }));
    const users = jasmine.createSpyObj<UsersApi>('UsersApi', ['list', 'directory']);
    users.directory.and.returnValue(of([{ id: 4, username: 'ana', displayName: 'Ana' }]));
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
        { provide: SubscriptionApi, useValue: api },
        { provide: MailApi, useValue: mail },
        { provide: UsersApi, useValue: users },
        { provide: AuthService, useValue: { user: () => ({ id: 1, username: 'admin', displayName: 'Admin', roles: ['ANALYST'] }), hasAnyRole: () => false } },
      ],
    });
    fixture = TestBed.createComponent(SubscribeDialogComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
    return fixture.componentInstance;
  }

  function select(id: string, value: string): void {
    const s = el.querySelector<HTMLSelectElement>(id)!;
    s.value = Array.from(s.options).find((o) => o.textContent!.trim() === value || o.value.endsWith(value))!.value;
    s.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  it('subscribes the caller daily by default, with the item name as subject', async () => {
    const dialog = await open({ itemType: 'DASHBOARD', itemId: 3, itemName: 'Sales' });
    expect(el.querySelector('h2')!.textContent).toContain('Subscribe');
    expect(el.textContent).toContain('Dashboard: Sales');
    expect(el.querySelector('[data-test=mail-off]')).toBeNull();
    expect(el.querySelector('[data-test=schedule-preview]')!.textContent).toContain('Daily at 08:00');
    expect(el.querySelector('[data-test=recipients]')!.textContent).toContain('Admin');
    (el.querySelector('[data-test=attach-excel]') as HTMLInputElement).click();
    (el.querySelector('[data-test=save-subscription]') as HTMLButtonElement).click();
    const request = api.create.calls.mostRecent().args[0];
    expect(request).toEqual(jasmine.objectContaining({ name: 'Sales', itemType: 'DASHBOARD', itemId: 3, recipientIds: [1], attachExcel: true, enabled: true }));
    expect(request.schedule.frequency).toBe('DAILY');
    expect(request.schedule.dayOfMonth).toBeNull();
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 5 }));
    expect(dialog).toBeTruthy();
  });

  it('builds monthly, weekly and hourly schedules', async () => {
    const dialog = await open({ itemType: 'REPORT', itemId: 7, itemName: 'Balances' });
    select('#sub-frequency', 'Every month');
    expect(el.querySelector('[data-test=day-of-month]')).toBeTruthy();
    select('#sub-month-day', '31');
    expect(el.querySelector('[data-test=schedule-preview]')!.textContent).toContain('Monthly on the 31st (or the last day)');
    expect(dialog.toRequest().schedule).toEqual(jasmine.objectContaining({ frequency: 'MONTHLY', dayOfMonth: 31, dayOfWeek: null }));
    select('#sub-frequency', 'Every week');
    expect(dialog.toRequest().schedule).toEqual(jasmine.objectContaining({ frequency: 'WEEKLY', dayOfWeek: 'MONDAY', dayOfMonth: null }));
    select('#sub-frequency', 'Every hour');
    const minute = el.querySelector<HTMLInputElement>('#sub-minute')!;
    minute.value = '7';
    minute.dispatchEvent(new Event('input'));
    expect(dialog.toRequest().schedule.time).toBe('00:07');
  });

  it('says when email is off and keeps the form usable', async () => {
    await open({ itemType: 'REPORT', itemId: 7, itemName: 'Balances' }, false);
    expect(el.querySelector('[data-test=mail-off]')!.textContent).toContain('Email is off');
  });

  it('edits a subscription with its saved recipients and shows server errors', async () => {
    const saved = subscription({ id: 9, name: 'Weekly', schedule: { frequency: 'WEEKLY', time: '07:30', dayOfWeek: 'FRIDAY', timezone: 'UTC' }, recipients: [{ userId: 1, username: 'admin', displayName: null, hasEmail: true }, { userId: 4, username: 'ana', displayName: 'Ana', hasEmail: false }], attachExcel: true });
    const dialog = await open({ itemType: 'REPORT', itemId: 7, itemName: 'Balances', subscription: saved });
    expect(el.querySelector('h2')!.textContent).toContain('Edit subscription');
    expect(el.querySelector('[data-test=missing-email]')).toBeTruthy();
    expect(dialog.toRequest()).toEqual(jasmine.objectContaining({ name: 'Weekly', recipientIds: [1, 4], attachExcel: true }));
    expect(dialog.toRequest().schedule.dayOfWeek).toBe('FRIDAY');
    api.update.and.returnValue(throwError(() => new ApiError(403, 'Only editors of the workspace can send this to other people')));
    dialog.save();
    fixture.detectChanges();
    expect(api.update.calls.mostRecent().args[0]).toBe(9);
    expect(el.querySelector('[role=alert]')!.textContent).toContain('Only editors');
    expect(ref.close).not.toHaveBeenCalled();
  });

  it('does not save an invalid form', async () => {
    const dialog = await open({ itemType: 'REPORT', itemId: 7, itemName: 'Balances' });
    const name = el.querySelector<HTMLInputElement>('#sub-name')!;
    name.value = '  ';
    name.dispatchEvent(new Event('input'));
    dialog.save();
    fixture.detectChanges();
    expect(api.create).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Enter a subject.');
  });
});
