import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SubscriptionView } from '@core/api/delivery-models';
import { MailApi } from '@core/api/mail-api.service';
import { SubscriptionApi } from '@core/api/subscription-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { MySubscriptionsComponent, runSummary } from './my-subscriptions.component';
import { SubscribeDialogComponent } from './subscribe-dialog.component';
import { subscription, subscriptionRun } from './testing/delivery-fixtures';

describe('MySubscriptionsComponent', () => {
  let fixture: ComponentFixture<MySubscriptionsComponent>;
  let api: jasmine.SpyObj<SubscriptionApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: { open: jasmine.Spy; confirm: jasmine.Spy };
  let dialogAnswer: unknown;
  let el: HTMLElement;

  async function render(list: SubscriptionView[], mailEnabled = true): Promise<void> {
    api = jasmine.createSpyObj<SubscriptionApi>('SubscriptionApi', ['list', 'setEnabled', 'sendNow', 'delete', 'unsubscribe', 'runs']);
    api.list.and.returnValue(of(list));
    api.setEnabled.and.callFake((id, enabled) => of(subscription({ id, enabled })));
    api.sendNow.and.returnValue(of(subscriptionRun()));
    api.delete.and.returnValue(of(undefined));
    api.unsubscribe.and.returnValue(of(undefined));
    api.runs.and.returnValue(of([subscriptionRun({ status: 'PARTIAL', sent: 1, deliveries: [{ userId: 3, username: 'bo', status: 'SKIPPED', reason: 'No email address is known' }] })]));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning', 'error']);
    dialogAnswer = undefined;
    dialogs = {
      open: jasmine.createSpy('open').and.callFake(() => ({ closed: of(dialogAnswer) })),
      confirm: jasmine.createSpy('confirm').and.resolveTo(true),
    };
    const mail = jasmine.createSpyObj<MailApi>('MailApi', ['status']);
    mail.status.and.returnValue(of({ enabled: mailEnabled }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SubscriptionApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
        { provide: MailApi, useValue: mail },
        { provide: AuthService, useValue: { user: () => ({ id: 1, username: 'admin', displayName: 'Admin', roles: [] }) } },
      ],
    });
    fixture = TestBed.createComponent(MySubscriptionsComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function click(test: string, card = 0): void {
    el.querySelectorAll('[data-test=subscription-card]')[card].querySelector<HTMLButtonElement>(`[data-test=${test}]`)!.click();
    fixture.detectChanges();
  }

  it('shows an empty state and the email-off notice', async () => {
    await render([], false);
    expect(el.textContent).toContain('No subscriptions yet');
    expect(el.querySelector('[data-test=mail-off]')).toBeTruthy();
  });

  it('lists owned and received subscriptions with their schedule and recipients', async () => {
    await render([
      subscription({ recipients: [{ userId: 1, username: 'admin', displayName: null, hasEmail: true }, { userId: 3, username: 'bo', displayName: null, hasEmail: false }], attachExcel: true, consecutiveFailures: 2, lastRunAt: '2026-12-13T08:00:00Z', lastStatus: 'PARTIAL' }),
      subscription({ id: 2, name: 'From Ana', owned: false, ownerName: 'Ana', itemType: 'DASHBOARD', enabled: false }),
    ]);
    const cards = el.querySelectorAll('[data-test=subscription-card]');
    expect(cards.length).toBe(2);
    expect(cards[0].textContent).toContain('Daily at 08:00 (UTC)');
    expect(cards[0].textContent).toContain('You and 1 other · Excel attached');
    expect(cards[0].textContent).toContain('1 recipient has no email address');
    expect(cards[0].textContent).toContain('Failed 2 times in a row');
    expect(cards[0].textContent).toContain('Partly sent');
    expect(cards[1].textContent).toContain('From Ana');
    expect(cards[1].querySelector('[data-test=send-now]')).toBeNull();
    expect(cards[1].querySelector('a')!.getAttribute('href')).toBe('/dashboards/7');
  });

  it('sends now, pauses, edits and shows the history', async () => {
    await render([subscription()]);
    click('send-now');
    expect(api.sendNow).toHaveBeenCalledWith(1);
    expect(toast.success).toHaveBeenCalledWith('Sent to 2 of 2', 'Daily balances');
    api.sendNow.and.returnValue(of(subscriptionRun({ status: 'FAILED', sent: 0, error: 'Email is off' })));
    click('send-now');
    expect(toast.error).toHaveBeenCalledWith('Email is off', 'Daily balances');
    api.sendNow.and.returnValue(of(subscriptionRun({ status: 'PARTIAL', sent: 1 })));
    click('send-now');
    expect(toast.warning).toHaveBeenCalled();
    click('toggle');
    expect(api.setEnabled).toHaveBeenCalledWith(1, false);
    expect(toast.success).toHaveBeenCalledWith('“Daily balances” paused.');
    click('history');
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.runs).toHaveBeenCalledWith(1);
    expect(el.querySelector('[data-test=subscription-run]')!.textContent).toContain('bo: No email address is known');
    click('send-now');
    await fixture.whenStable();
    expect(api.runs).toHaveBeenCalledTimes(2);
    click('history');
    expect(el.querySelector('[data-test=subscription-run]')).toBeNull();
    dialogAnswer = subscription({ name: 'Renamed' });
    const edit = Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Edit'))!;
    edit.click();
    fixture.detectChanges();
    expect(dialogs.open.calls.mostRecent().args[0]).toBe(SubscribeDialogComponent);
    expect(el.textContent).toContain('Renamed');
  });

  it('deletes and unsubscribes after confirming', async () => {
    await render([subscription(), subscription({ id: 2, owned: false, name: 'Shared' })]);
    click('delete');
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.delete).toHaveBeenCalledWith(1);
    click('unsubscribe');
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.unsubscribe).toHaveBeenCalledWith(2);
    expect(el.querySelectorAll('[data-test=subscription-card]').length).toBe(0);
  });

  it('keeps the card when the server refuses, and when the user cancels', async () => {
    await render([subscription()]);
    dialogs.confirm.and.resolveTo(false);
    click('delete');
    await fixture.whenStable();
    expect(api.delete).not.toHaveBeenCalled();
    api.setEnabled.and.returnValue(throwError(() => new Error('x')));
    api.sendNow.and.returnValue(throwError(() => new Error('x')));
    click('toggle');
    click('send-now');
    expect(el.querySelectorAll('[data-test=subscription-card]').length).toBe(1);
  });

  it('words runs', () => {
    expect(runSummary(subscriptionRun())).toBe('Sent to 2 of 2');
    expect(runSummary(subscriptionRun({ status: 'FAILED', error: null }))).toBe('Nobody got the email');
  });
});
