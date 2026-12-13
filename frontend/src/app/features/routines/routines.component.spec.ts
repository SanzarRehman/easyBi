import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RoutineView } from '@core/api/models';
import { RoutineApi } from '@core/api/routine-api.service';
import { MailApi } from '@core/api/mail-api.service';
import { SubscriptionApi } from '@core/api/subscription-api.service';
import { AuthService } from '@core/auth/auth.service';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { Subject, of, throwError } from 'rxjs';
import { fakeUnread, routine, run } from '../feed/testing/feed-fixtures';
import { RoutineDialogComponent } from './routine-dialog.component';
import { RoutineHistoryComponent } from './routine-history.component';
import { RoutinesComponent } from './routines.component';

describe('RoutinesComponent', () => {
  let fixture: ComponentFixture<RoutinesComponent>;
  let api: jasmine.SpyObj<RoutineApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let unread: ReturnType<typeof fakeUnread>;
  let router: Router;
  let answers: Map<unknown, unknown>;
  let closed: Map<unknown, Subject<unknown>>;
  let dialogs: { open: jasmine.Spy; confirm: jasmine.Spy };
  let el: HTMLElement;

  function setup(list: RoutineView[] = [routine()]): void {
    api = jasmine.createSpyObj<RoutineApi>('RoutineApi', ['list', 'update', 'run', 'delete']);
    api.list.and.returnValue(of(list));
    api.update.and.callFake((id, request) => of(routine({ id, ...request, condition: request.condition ?? null })));
    api.run.and.returnValue(of(run()));
    api.delete.and.returnValue(of(undefined));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info', 'warning', 'error']);
    unread = fakeUnread();
    answers = new Map();
    closed = new Map();
    dialogs = {
      open: jasmine.createSpy('open').and.callFake((component: unknown) => ({ closed: closed.get(component) ?? of(answers.get(component)) })),
      confirm: jasmine.createSpy('confirm').and.resolveTo(true),
    };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: RoutineApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: FeedUnread, useValue: unread },
        { provide: DialogService, useValue: dialogs },
        { provide: SubscriptionApi, useValue: { list: () => of([]) } },
        { provide: MailApi, useValue: { status: () => of({ enabled: true }) } },
        { provide: AuthService, useValue: { user: () => null } },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  }

  async function render(open: string | null = null): Promise<void> {
    fixture = TestBed.createComponent(RoutinesComponent);
    if (open) fixture.componentRef.setInput('open', open);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  function button(text: string, root: ParentNode = el): HTMLButtonElement {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.includes(text))!;
  }

  function component(): RoutinesComponent {
    return fixture.componentInstance;
  }

  it('lists routines with schedule, condition, report link and last run in words', async () => {
    setup([routine(), routine({ id: 2, name: 'Weekly sales', enabled: false, condition: null, schedule: { frequency: 'WEEKLY', time: '08:00', dayOfWeek: 'MONDAY', timezone: null }, lastRunAt: null, lastStatus: null, consecutiveFailures: 2 })]);
    await render();
    const cards = el.querySelectorAll<HTMLElement>('[data-test="routine-card"]');
    expect(cards.length).toBe(2);
    expect(el.querySelector('[data-test="routine-count"]')!.textContent).toContain('2 of 20 routines');
    expect(cards[0].querySelector('h2')!.textContent).toContain('Open tasks check');
    expect(cards[0].querySelector('a[href="/reports/16"]')!.textContent).toContain('Total open tasks');
    expect(cards[0].textContent).toContain('Daily at 09:00 (Asia/Dhaka)');
    expect(cards[0].textContent).toContain('Row count above 40');
    expect(cards[0].textContent).toContain('Succeeded');
    expect((cards[0].querySelector('input[role="switch"]') as HTMLInputElement).checked).toBeTrue();
    expect(cards[1].classList).toContain('paused');
    expect(cards[1].textContent).toContain('Weekly on Monday at 08:00');
    expect(cards[1].textContent).toContain('No condition');
    expect(cards[1].textContent).toContain('Not run yet');
    expect(cards[1].textContent).toContain('Failed 2 times in a row');
  });

  it('explains routines when there are none', async () => {
    setup([]);
    await render();
    expect(el.textContent).toContain('Let EasyBI check your reports for you');
    button('New routine', el.querySelector('eb-empty-state')!).click();
    expect(dialogs.open).toHaveBeenCalledWith(RoutineDialogComponent, { routine: null }, { width: '600px' });
  });

  it('shows a load error with retry', async () => {
    setup();
    api.list.and.returnValue(throwError(() => new ApiError(500, 'Broken')));
    await render();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Broken');
    api.list.and.returnValue(of([routine()]));
    button('Try again').click();
    await settle();
    expect(el.querySelectorAll('[data-test="routine-card"]').length).toBe(1);
  });

  it('creates and edits through the dialog and reloads', async () => {
    setup();
    await render();
    answers.set(RoutineDialogComponent, routine({ id: 3, name: 'New one' }));
    button('New routine').click();
    expect(toast.success).toHaveBeenCalledWith('“New one” created. Its runs will show up in your feed.');
    expect(api.list).toHaveBeenCalledTimes(1); // reload is async
    await settle();
    expect(api.list).toHaveBeenCalledTimes(2);
    button('Edit').click();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ routine: routine() });
    expect(toast.success).toHaveBeenCalledWith('“New one” saved.');
    answers.set(RoutineDialogComponent, undefined);
    toast.success.calls.reset();
    button('Edit').click();
    expect(toast.success).not.toHaveBeenCalled();
  });

  it('pauses and resumes with the full request', async () => {
    setup();
    await render();
    const toggle = el.querySelector<HTMLInputElement>('input[role="switch"]')!;
    toggle.click();
    fixture.detectChanges();
    expect(api.update).toHaveBeenCalledWith(1, {
      name: 'Open tasks check',
      reportId: 16,
      schedule: { frequency: 'DAILY', time: '09:00', dayOfWeek: null, timezone: 'Asia/Dhaka' },
      condition: { measure: 'row_count', operator: 'GT', threshold: 40 },
      enabled: false,
      email: false,
      recipientIds: null,
    });
    expect(toast.success).toHaveBeenCalledWith('“Open tasks check” is paused.');
    expect(el.querySelector('[data-test="routine-card"]')!.classList).toContain('paused');
    component().toggle(routine({ enabled: false }), true);
    expect(toast.success).toHaveBeenCalledWith('“Open tasks check” is on.');
  });

  it('puts the switch back when saving fails', async () => {
    setup();
    await render();
    api.update.and.returnValue(throwError(() => new ApiError(409, 'Limit')));
    el.querySelector<HTMLInputElement>('input[role="switch"]')!.click();
    fixture.detectChanges();
    expect(el.querySelector<HTMLInputElement>('input[role="switch"]')!.checked).toBeTrue();
    expect(el.querySelector('[data-test="routine-card"]')!.classList).not.toContain('paused');
  });

  it('runs now and tells what happened', async () => {
    setup();
    await render();
    button('Run now').click();
    expect(api.run).toHaveBeenCalledWith(1);
    expect(toast.warning).toHaveBeenCalledWith('Condition met: the value is 45. An alert is in your feed.', 'Open tasks check');
    expect(unread.refresh).toHaveBeenCalled();
    api.run.and.returnValue(of(run({ conditionMet: false })));
    button('Run now').click();
    expect(toast.success).toHaveBeenCalledWith('Checked: the value is 45. The condition is not met.', 'Open tasks check');
    api.run.and.returnValue(of(run({ status: 'FAILED', error: 'Timeout' })));
    button('Run now').click();
    expect(toast.error).toHaveBeenCalledWith('The run failed: Timeout.', 'Open tasks check');
    api.run.and.returnValue(throwError(() => new ApiError(500, 'x')));
    button('Run now').click();
    fixture.detectChanges();
    expect(button('Run now').disabled).toBeFalse();
  });

  it('shows a spinner while a run is going and ignores double clicks', async () => {
    setup();
    await render();
    const pending = new Subject<ReturnType<typeof run>>();
    api.run.and.returnValue(pending);
    button('Run now').click();
    fixture.detectChanges();
    expect(button('Run now').disabled).toBeTrue();
    component().runNow(routine());
    expect(api.run).toHaveBeenCalledTimes(1);
    pending.next(run());
    fixture.detectChanges();
    expect(button('Run now').disabled).toBeFalse();
  });

  it('opens the history drawer at the right edge', async () => {
    setup();
    await render();
    button('History').click();
    const [componentType, data, config] = dialogs.open.calls.mostRecent().args;
    expect(componentType).toBe(RoutineHistoryComponent);
    expect(data).toEqual({ routine: routine() });
    expect(config.height).toBe('100%');
    expect(config.panelClass).toBe('eb-drawer-panel');
    expect(config.ariaLabelledBy).toBe('routine-history-title');
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('opens the history from ?open= and clears the parameter on close', async () => {
    setup();
    const close = new Subject<unknown>();
    await render();
    closed.set(RoutineHistoryComponent, close);
    fixture.componentRef.setInput('open', '1');
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledTimes(1);
    expect(dialogs.open.calls.mostRecent().args[0]).toBe(RoutineHistoryComponent);
    fixture.detectChanges(); // same value: not opened again
    expect(dialogs.open).toHaveBeenCalledTimes(1);
    close.next(undefined);
    expect(router.navigate).toHaveBeenCalledWith([], { queryParams: { open: null }, queryParamsHandling: 'merge', replaceUrl: true });
    fixture.componentRef.setInput('open', null);
    fixture.detectChanges();
    fixture.componentRef.setInput('open', '1');
    fixture.detectChanges();
    expect(dialogs.open).toHaveBeenCalledTimes(2);
  });

  it('says so when ?open= names a routine that is gone', async () => {
    setup();
    await render('99');
    expect(dialogs.open).not.toHaveBeenCalled();
    expect(toast.info).toHaveBeenCalled();
    expect(router.navigate).toHaveBeenCalled();
  });

  it('deletes after confirming', async () => {
    setup();
    await render();
    dialogs.confirm.and.resolveTo(false);
    await component().remove(routine());
    expect(api.delete).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.list.and.returnValue(of([]));
    await component().remove(routine());
    expect(api.delete).toHaveBeenCalledWith(1);
    expect(toast.success).toHaveBeenCalledWith('“Open tasks check” deleted.');
    api.delete.and.returnValue(throwError(() => new ApiError(404, 'gone')));
    await component().remove(routine());
    expect(toast.success).toHaveBeenCalledTimes(1);
  });

  it('shows alert email recipients on the card', async () => {
    setup([routine({ email: true, recipients: [{ userId: 1, username: 'a', displayName: null, hasEmail: true }, { userId: 2, username: 'b', displayName: null, hasEmail: true }] })]);
    await render();
    expect(el.querySelector('[data-test="routine-email-fact"]')!.textContent).toContain('2 people');
  });

  it('has a My subscriptions tab, opened with ?tab=subscriptions', async () => {
    setup();
    fixture = TestBed.createComponent(RoutinesComponent);
    fixture.componentRef.setInput('tab', 'subscriptions');
    await settle();
    el = fixture.nativeElement;
    expect(el.querySelector('eb-my-subscriptions')).toBeTruthy();
    expect(button('New routine')).toBeUndefined();
    expect(el.textContent).toContain('No subscriptions yet');
    component().selectTab('routines');
    expect(router.navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: null } }));
    component().selectTab('subscriptions');
    expect(router.navigate).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: 'subscriptions' } }));
  });
});
