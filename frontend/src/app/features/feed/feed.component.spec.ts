import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { FeedApi } from '@core/api/feed-api.service';
import { FeedPage } from '@core/api/models';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { Subject, of, throwError } from 'rxjs';
import { FeedComponent } from './feed.component';
import { fakeUnread, feedItem } from './testing/feed-fixtures';

describe('FeedComponent', () => {
  let fixture: ComponentFixture<FeedComponent>;
  let api: jasmine.SpyObj<FeedApi>;
  let unread: ReturnType<typeof fakeUnread>;
  let toast: jasmine.SpyObj<ToastService>;
  let el: HTMLElement;

  const today = new Date().toISOString();
  const briefing = feedItem({
    id: 2,
    type: 'DAILY_BRIEFING',
    title: 'Your daily briefing: 1 update',
    body: '• Open tasks check: Row Count is 45',
    severity: 'INFO',
    reportId: null,
    metric: null,
    createdAt: today,
  });
  const alert = feedItem({
    id: 1,
    type: 'ROUTINE_ALERT',
    title: 'Open tasks check: Row Count is 45',
    body: 'Row Count in “Total open tasks” is 45.',
    routineId: 1,
    metric: { label: 'Row Count', current: 45, previous: null, changePct: null, period: null },
    createdAt: today,
  });

  function setup(first: FeedPage = { items: [briefing, alert], nextBefore: null }, count = 2): void {
    api = jasmine.createSpyObj<FeedApi>('FeedApi', ['list', 'markRead', 'markAllRead', 'refresh']);
    api.list.and.returnValue(of(first));
    api.markRead.and.returnValue(of(undefined));
    api.markAllRead.and.returnValue(of(2));
    api.refresh.and.returnValue(of({ checked: 2, created: 1 }));
    unread = fakeUnread(count);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info', 'error']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: FeedApi, useValue: api },
        { provide: FeedUnread, useValue: unread },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(FeedComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function cards(): HTMLElement[] {
    return Array.from(el.querySelectorAll<HTMLElement>('[data-test="feed-item"]'));
  }

  function button(text: string): HTMLButtonElement {
    return Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;
  }

  it('shows the timeline grouped by day with the briefing first and its lines as a list', () => {
    setup();
    expect(api.list).toHaveBeenCalledWith({ limit: 20, unreadOnly: false });
    expect(unread.refresh).toHaveBeenCalled();
    expect(el.querySelector('h1')!.textContent).toContain('Feed');
    expect(el.querySelector('h2')!.textContent).toContain('Today');
    const [first, second] = cards();
    expect(first.getAttribute('data-type')).toBe('DAILY_BRIEFING');
    expect(first.querySelector('li')!.textContent).toContain('Open tasks check: Row Count is 45');
    expect(second.textContent).toContain('Routine alert');
    expect(second.textContent).toContain('Needs a look');
    expect(second.querySelector('[data-test="feed-metric"]')!.textContent).toContain('45');
    expect(second.querySelector('a[href="/routines?open=1"]')).not.toBeNull();
    expect(second.querySelector('a[href="/reports/16"]')).not.toBeNull();
    expect(second.querySelector('.eb-visually-hidden')!.textContent).toContain('Unread');
    expect(el.querySelector('[data-test="feed-unread-count"]')!.textContent).toContain('2');
    expect(el.textContent).toContain("You've reached the start of your feed.");
  });

  it('renders metric changes with a delta pill and the AI badge', () => {
    setup({ items: [feedItem({ id: 5, aiGenerated: true, read: true, severity: 'GOOD', metric: { label: 'Revenue', current: 1200, previous: 1000, changePct: 20, period: 'vs last week' } })], nextBefore: null }, 0);
    const card = cards()[0];
    expect(card.querySelector('.delta')!.textContent).toContain('▲ 20%');
    expect(card.querySelector('.delta')!.getAttribute('data-tone')).toBe('success');
    expect(card.querySelector('.delta .eb-visually-hidden')!.textContent).toContain('up 20%');
    expect(card.textContent).toContain('Previously 1,000');
    expect(card.textContent).toContain('vs last week');
    expect(card.querySelector('.eb-badge--ai')).not.toBeNull();
    expect(card.querySelector('[data-test="unread-dot"]')).toBeNull();
    expect(card.querySelector('[data-test="mark-read"]')).toBeNull();
    expect(button('Mark all as read').disabled).toBeTrue();
  });

  it('links a knowledge change to the Changes tab', () => {
    setup({ items: [feedItem({ id: 6, type: 'KNOWLEDGE_CHANGE', title: 'sales: 1 new table', body: 'Open Knowledge → Changes.', metric: null, reportId: null, read: true })], nextBefore: null }, 0);
    const card = cards()[0];
    expect(card.textContent).toContain('Data changed');
    expect(card.querySelector('[data-test="feed-knowledge-link"]')!.getAttribute('href')).toBe('/knowledge?tab=changes');
  });

  it('marks an item read once, from the button or a click in the card', () => {
    setup();
    const card = cards()[1];
    (card.querySelector('[data-test="mark-read"]') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(api.markRead).toHaveBeenCalledOnceWith(1);
    expect(unread.decrement).toHaveBeenCalledTimes(1);
    expect(unread.count()).toBe(1);
    expect(cards()[1].classList).not.toContain('unread');
    cards()[1].click();
    expect(api.markRead).toHaveBeenCalledTimes(1);
    // clicking a link in another unread card also marks it read
    cards()[0].click();
    expect(api.markRead).toHaveBeenCalledWith(2);
  });

  it('puts the item back to unread when marking fails', () => {
    setup();
    api.markRead.and.returnValue(throwError(() => new ApiError(500, 'boom')));
    cards()[1].click();
    fixture.detectChanges();
    expect(cards()[1].classList).toContain('unread');
    expect(unread.refresh).toHaveBeenCalledTimes(2);
    expect(toast.error).toHaveBeenCalled();
  });

  it('marks everything read', () => {
    setup();
    button('Mark all as read').click();
    fixture.detectChanges();
    expect(api.markAllRead).toHaveBeenCalled();
    expect(unread.set).toHaveBeenCalledWith(0);
    expect(toast.success).toHaveBeenCalledWith('Marked 2 updates as read.');
    expect(el.querySelectorAll('.unread').length).toBe(0);
    expect(button('Mark all as read').disabled).toBeTrue();
  });

  it('switches to unread only and back', () => {
    setup();
    api.list.and.returnValue(of({ items: [], nextBefore: null }));
    button('Unread').click();
    fixture.detectChanges();
    expect(api.list).toHaveBeenCalledWith({ limit: 20, unreadOnly: true });
    expect(button('Unread').getAttribute('aria-pressed')).toBe('true');
    expect(el.textContent).toContain("You're all caught up");
    button('Show all updates').click();
    fixture.detectChanges();
    expect(api.list.calls.mostRecent().args[0]).toEqual({ limit: 20, unreadOnly: false });
    button('All').click(); // already showing all: no reload
    expect(api.list).toHaveBeenCalledTimes(3);
  });

  it('pages with Load more and keeps items unique', () => {
    setup({ items: [alert], nextBefore: 1 });
    api.list.and.returnValue(of({ items: [alert, feedItem({ id: 0, title: 'Older', createdAt: '2026-01-02T10:00:00Z', read: true })], nextBefore: null }));
    button('Load more').click();
    fixture.detectChanges();
    expect(api.list).toHaveBeenCalledWith({ before: 1, limit: 20, unreadOnly: false });
    expect(cards().length).toBe(2);
    expect(el.textContent).toContain('Older');
    expect(el.querySelector('[data-test="feed-more"]')).toBeNull();
  });

  it('shows an inline error when older items fail and retries', () => {
    setup({ items: [alert], nextBefore: 1 });
    api.list.and.returnValue(throwError(() => new ApiError(500, 'Older failed')));
    button('Load more').click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Older failed');
    api.list.and.returnValue(of({ items: [], nextBefore: null }));
    button('Try again').click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')).toBeNull();
  });

  it('refreshes the feed and reports what was found', () => {
    setup();
    button('Refresh my feed').click();
    fixture.detectChanges();
    expect(api.refresh).toHaveBeenCalledWith({ silent: true });
    expect(toast.success).toHaveBeenCalledWith('Checked 2 reports, 1 new update.');
    expect(api.list).toHaveBeenCalledTimes(2);
  });

  it('explains a refresh that came too soon without an error toast', () => {
    setup();
    api.refresh.and.returnValue(throwError(() => new ApiError(429, 'Feed was refreshed recently; try again in 120 seconds')));
    button('Refresh my feed').click();
    expect(toast.info).toHaveBeenCalledWith('Feed was refreshed recently; try again in 120 seconds');
    expect(toast.error).not.toHaveBeenCalled();
    api.refresh.and.returnValue(throwError(() => new ApiError(500, 'Down')));
    button('Refresh my feed').click();
    expect(toast.error).toHaveBeenCalledWith('Down');
  });

  it('shows skeletons while loading, then the empty state with guidance', () => {
    setup();
    const pending = new Subject<FeedPage>();
    api.list.and.returnValue(pending);
    fixture.componentInstance.load();
    fixture.detectChanges();
    expect(el.querySelector('[aria-busy="true"]')).not.toBeNull();
    pending.next({ items: [], nextBefore: null });
    fixture.detectChanges();
    expect(el.textContent).toContain('Follow a report to see changes here');
    expect(el.querySelector('a[href="/routines"]')).not.toBeNull();
    expect(el.querySelector('a[href="/reports"]')).not.toBeNull();
  });

  it('shows a load error with retry', () => {
    setup();
    api.list.and.returnValue(throwError(() => new ApiError(503, 'Unavailable')));
    fixture.componentInstance.load();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Unavailable');
    api.list.and.returnValue(of({ items: [briefing], nextBefore: null }));
    button('Try again').click();
    fixture.detectChanges();
    expect(cards().length).toBe(1);
  });
});
