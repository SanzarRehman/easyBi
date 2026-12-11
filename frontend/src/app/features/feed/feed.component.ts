import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FeedApi } from '@core/api/feed-api.service';
import { FeedItem } from '@core/api/models';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { ApiError, errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Subscription } from 'rxjs';
import { FeedCardComponent } from './feed-card.component';
import { groupByDay, refreshMessage } from './feed-items';

export const FEED_PAGE_SIZE = 20;

export type FeedFilter = 'all' | 'unread';

interface FeedState {
  items: FeedItem[];
  nextBefore: number | null;
  loading: boolean;
  loadingMore: boolean;
  error: unknown;
  moreError: unknown;
}

const EMPTY: FeedState = { items: [], nextBefore: null, loading: true, loadingMore: false, error: null, moreError: null };

/**
 * Feed: what changed in followed reports, routine alerts and the daily briefing, grouped by day. Reading an item
 * marks it read on the server and updates the unread badge (FeedUnread).
 */
@Component({
  selector: 'eb-feed',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, FeedCardComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './feed.component.html',
  styleUrl: './feed.component.scss',
})
export class FeedComponent {
  private readonly api = inject(FeedApi);
  private readonly unread = inject(FeedUnread);
  private readonly toast = inject(ToastService);

  protected readonly filter = signal<FeedFilter>('all');
  protected readonly state = signal<FeedState>(EMPTY);
  protected readonly refreshing = signal(false);
  protected readonly markingAll = signal(false);

  protected readonly days = computed(() => groupByDay(this.state().items));
  protected readonly unreadCount = this.unread.count;
  protected readonly hasUnread = computed(() => this.unread.count() > 0 || this.state().items.some((i) => !i.read));

  private loadSub: Subscription | null = null;
  private moreSub: Subscription | null = null;

  constructor() {
    this.load();
    this.unread.refresh();
    inject(DestroyRef).onDestroy(() => {
      this.loadSub?.unsubscribe();
      this.moreSub?.unsubscribe();
    });
  }

  setFilter(filter: FeedFilter): void {
    if (filter === this.filter()) return;
    this.filter.set(filter);
    this.load();
  }

  load(): void {
    this.loadSub?.unsubscribe();
    this.moreSub?.unsubscribe();
    this.state.set(EMPTY);
    this.loadSub = this.api.list({ limit: FEED_PAGE_SIZE, unreadOnly: this.filter() === 'unread' }).subscribe({
      next: (page) => this.state.set({ ...EMPTY, loading: false, items: page.items, nextBefore: page.nextBefore }),
      error: (error: unknown) => this.state.set({ ...EMPTY, loading: false, error }),
    });
  }

  loadMore(): void {
    const { nextBefore, loadingMore } = this.state();
    if (nextBefore === null || loadingMore) return;
    this.state.update((s) => ({ ...s, loadingMore: true, moreError: null }));
    this.moreSub = this.api.list({ before: nextBefore, limit: FEED_PAGE_SIZE, unreadOnly: this.filter() === 'unread' }).subscribe({
      next: (page) =>
        this.state.update((s) => {
          const known = new Set(s.items.map((i) => i.id));
          return { ...s, loadingMore: false, items: [...s.items, ...page.items.filter((i) => !known.has(i.id))], nextBefore: page.nextBefore };
        }),
      error: (moreError: unknown) => this.state.update((s) => ({ ...s, loadingMore: false, moreError })),
    });
  }

  /** Marks one item read (optimistic); repeated clicks on an item already read do nothing. */
  markRead(item: FeedItem): void {
    const current = this.state().items.find((i) => i.id === item.id);
    if (!current || current.read) return;
    this.setRead(item.id, true);
    this.unread.decrement();
    this.api.markRead(item.id).subscribe({
      error: () => {
        this.setRead(item.id, false);
        this.unread.refresh();
        this.toast.error('Could not mark this update as read. Try again.');
      },
    });
  }

  markAllRead(): void {
    if (this.markingAll()) return;
    this.markingAll.set(true);
    this.api.markAllRead().subscribe({
      next: (updated) => {
        this.markingAll.set(false);
        this.state.update((s) => ({ ...s, items: s.items.map((i) => (i.read ? i : { ...i, read: true })) }));
        this.unread.set(0);
        this.toast.success(updated === 1 ? 'Marked 1 update as read.' : `Marked ${updated} updates as read.`);
      },
      // The interceptor shows the server's message.
      error: () => this.markingAll.set(false),
    });
  }

  /** Checks followed reports now. A second try within five minutes is refused (429) with the wait in the message. */
  refresh(): void {
    if (this.refreshing()) return;
    this.refreshing.set(true);
    this.api.refresh({ silent: true }).subscribe({
      next: (r) => {
        this.refreshing.set(false);
        this.toast.success(refreshMessage(r.checked, r.created));
        this.load();
        this.unread.refresh();
      },
      error: (error: unknown) => {
        this.refreshing.set(false);
        if (error instanceof ApiError && error.status === 429) {
          this.toast.info(error.message);
        } else {
          this.toast.error(errorMessage(error));
        }
      },
    });
  }

  private setRead(id: number, read: boolean): void {
    this.state.update((s) => ({ ...s, items: s.items.map((i) => (i.id === id ? { ...i, read } : i)) }));
  }
}
