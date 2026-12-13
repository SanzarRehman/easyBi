import { Injectable, computed, effect, inject, signal, untracked } from '@angular/core';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DashboardAiApi } from '@core/api/dashboard-ai-api.service';
import { DashboardBuild } from '@core/api/dashboard-ai-models';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';

/** How often running builds are checked while one is running. */
export const BUILD_POLL_MS = 5000;
/** Finished-build notices stay up longer than ordinary toasts: the user may be busy on another page. */
const NOTICE_MS = 12000;

/**
 * The signed-in user's AI dashboard builds, watched across the whole app: a build keeps running on the server
 * when its page is left, so this lists it on the Dashboards page and the "Create with AI" page and, when it
 * finishes while the user is elsewhere, says so with a link to the result. Polls only while a build runs.
 */
@Injectable({ providedIn: 'root' })
export class DashboardBuildTracker {
  private readonly api = inject(DashboardAiApi);
  private readonly ai = inject(AiStatusService);
  private readonly auth = inject(AuthService);
  private readonly toast = inject(ToastService);

  private readonly items = signal<DashboardBuild[]>([]);
  /** Recent builds, running ones first (summaries: `charts` may be empty). */
  readonly builds = this.items.asReadonly();
  readonly running = computed(() => this.items().filter((b) => b.status === 'RUNNING'));
  /** Goes up by one each time a build finishes, so lists of dashboards can reload. */
  readonly finishedCount = signal(0);

  private timer: ReturnType<typeof setTimeout> | null = null;
  private loading = false;
  /** The build whose page is open: that page announces its own end. */
  private watched: number | null = null;

  constructor() {
    effect(() => {
      const user = this.auth.user()?.id ?? null;
      const can = this.ai.canAsk();
      untracked(() => (user !== null && can ? this.refresh() : this.reset()));
    });
  }

  /** Reads the list again (and keeps polling while a build runs). */
  refresh(): void {
    if (this.loading) return;
    this.loading = true;
    this.api.list(10).subscribe({
      next: (list) => {
        this.loading = false;
        this.apply(list);
      },
      error: () => {
        this.loading = false;
        this.schedule();
      },
    });
  }

  /** The newest state of one build (its page polls it): merged in, announced if it just ended elsewhere. */
  update(build: DashboardBuild): void {
    const rest = this.items().filter((b) => b.id !== build.id);
    this.apply(build.status === 'RUNNING' ? [build, ...rest] : [...rest.filter((b) => b.status === 'RUNNING'), build, ...rest.filter((b) => b.status !== 'RUNNING')]);
  }

  /** The build page tells which build it shows (null when it closes), so its end is not announced twice. */
  watch(id: number | null): void {
    this.watched = id;
  }

  private apply(list: DashboardBuild[]): void {
    const before = new Map(this.items().map((b) => [b.id, b.status]));
    this.items.set(list);
    for (const b of list) {
      if (before.get(b.id) === 'RUNNING' && b.status !== 'RUNNING') this.ended(b);
    }
    this.schedule();
  }

  private ended(b: DashboardBuild): void {
    this.finishedCount.update((n) => n + 1);
    if (b.id === this.watched) return;
    const review = { label: 'Review the build', url: '/dashboards/ai', queryParams: { build: b.id } };
    if (b.status === 'SUCCEEDED') {
      const open = b.dashboardId !== null ? { label: 'Open dashboard', url: `/dashboards/${b.dashboardId}` } : review;
      this.toast.show('success', `Dashboard "${b.name}" is ready.`, 'Built with AI', NOTICE_MS, open);
    } else if (b.status === 'PARTIAL') {
      this.toast.show('info', `Dashboard "${b.name}" was created, but some charts could not be built.`, 'Built with AI', NOTICE_MS, review);
    } else if (b.status === 'CANCELLED') {
      this.toast.show('info', `The build of "${b.name}" was cancelled.`, 'Built with AI', NOTICE_MS, review);
    } else {
      this.toast.show('warning', `No chart of "${b.name}" could be built.`, 'Built with AI', NOTICE_MS, review);
    }
  }

  private schedule(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = this.running().length ? setTimeout(() => {
      this.timer = null;
      this.refresh();
    }, BUILD_POLL_MS) : null;
  }

  private reset(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    this.watched = null;
    this.items.set([]);
  }
}
