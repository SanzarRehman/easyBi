import { DestroyRef, Injectable, effect, inject, signal, untracked } from '@angular/core';
import { FeedApi } from '@core/api/feed-api.service';
import { AuthService } from '@core/auth/auth.service';
import { FEATURES } from '@core/features';

const POLL_MS = 60_000;

/**
 * Unread feed items, for the badges on the rail, the tab bar and the bell. Loaded after sign-in and every minute
 * while the tab is visible; screens that change read state call `refresh()` or `set()`.
 */
@Injectable({ providedIn: 'root' })
export class FeedUnread {
  private readonly api = inject(FeedApi);
  private readonly auth = inject(AuthService);
  readonly count = signal(0);
  private timer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    effect(() => {
      const signedIn = !!this.auth.user();
      untracked(() => (signedIn && FEATURES.feed === 'on' ? this.start() : this.stop()));
    });
    inject(DestroyRef).onDestroy(() => this.stop());
  }

  refresh(): void {
    this.api.unreadCount().subscribe({ next: (n) => this.count.set(n), error: () => undefined });
  }

  set(count: number): void {
    this.count.set(Math.max(0, count));
  }

  decrement(): void {
    this.count.update((n) => Math.max(0, n - 1));
  }

  private start(): void {
    this.refresh();
    this.stop();
    this.timer = setInterval(() => {
      if (typeof document === 'undefined' || document.visibilityState === 'visible') this.refresh();
    }, POLL_MS);
  }

  private stop(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
  }
}

/** The text of an unread badge: the count, capped at "99+". */
export function unreadBadge(count: number): string {
  return count > 99 ? '99+' : String(count);
}
