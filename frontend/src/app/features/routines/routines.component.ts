import { Overlay } from '@angular/cdk/overlay';
import { ChangeDetectionStrategy, Component, WritableSignal, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { RoutineView } from '@core/api/models';
import { RoutineApi } from '@core/api/routine-api.service';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { MySubscriptionsComponent } from '@features/delivery/my-subscriptions.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { RoutineDialogComponent, RoutineDialogData } from './routine-dialog.component';
import { HISTORY_TITLE_ID, RoutineHistoryComponent, RoutineHistoryData } from './routine-history.component';
import { MAX_ROUTINES, describeCondition, describeSchedule, formatWhen, runMessage, toRequest } from './routine-text';

/**
 * Routines: scheduled checks on reports with an optional condition. Toggle, run now, history drawer, edit, delete.
 * `?open=<id>` opens that routine's history (links from the feed). `?tab=subscriptions` shows "My subscriptions"
 * (scheduled emails of dashboards and reports).
 */
@Component({
  selector: 'eb-routines',
  imports: [
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    TabsComponent,
    MySubscriptionsComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './routines.component.html',
  styleUrl: './routines.component.scss',
})
export class RoutinesComponent {
  private readonly api = inject(RoutineApi);
  private readonly dialogs = inject(DialogService);
  private readonly overlay = inject(Overlay);
  private readonly toast = inject(ToastService);
  private readonly unread = inject(FeedUnread);
  private readonly router = inject(Router);

  /** Query parameter ?open=<routine id>. */
  readonly open = input<string | null | undefined>(null);
  /** Query parameter ?tab=subscriptions. */
  readonly tab = input<string | null | undefined>(null);
  protected readonly tabs: TabItem[] = [
    { id: 'routines', label: 'Routines' },
    { id: 'subscriptions', label: 'My subscriptions' },
  ];
  protected readonly activeTab = computed(() => (this.tab() === 'subscriptions' ? 'subscriptions' : 'routines'));

  protected readonly max = MAX_ROUTINES;
  protected readonly routines = rxResource({ loader: () => this.api.list() });
  protected readonly list = computed(() => this.routines.value() ?? []);
  protected readonly running = signal<ReadonlySet<number>>(new Set());
  protected readonly toggling = signal<ReadonlySet<number>>(new Set());

  protected readonly schedule = describeSchedule;
  protected readonly condition = describeCondition;
  protected readonly when = formatWhen;

  private handledOpen: string | null = null;

  constructor() {
    effect(() => {
      const open = this.open() ?? null;
      const list = this.routines.value();
      untracked(() => {
        if (!open) {
          this.handledOpen = null;
          return;
        }
        if (!list || open === this.handledOpen) return;
        this.handledOpen = open;
        const routine = list.find((r) => String(r.id) === open);
        if (routine) {
          this.history(routine, true);
        } else {
          this.toast.info('That routine is no longer there. It may have been deleted.');
          this.clearOpenParam();
        }
      });
    });
  }

  selectTab(id: string): void {
    void this.router.navigate([], { queryParams: { tab: id === 'subscriptions' ? id : null }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  create(): void {
    this.openDialog({ routine: null });
  }

  edit(routine: RoutineView): void {
    this.openDialog({ routine });
  }

  private openDialog(data: RoutineDialogData): void {
    this.dialogs
      .open<RoutineView, RoutineDialogData>(RoutineDialogComponent, data, { width: '600px' })
      .closed.subscribe((saved) => {
        if (!saved) return;
        this.toast.success(data.routine ? `“${saved.name}” saved.` : `“${saved.name}” created. Its runs will show up in your feed.`);
        this.routines.reload();
      });
  }

  /** Pauses or resumes; PUT takes the whole routine. Optimistic, put back on failure (the interceptor explains). */
  toggle(routine: RoutineView, enabled: boolean): void {
    if (this.toggling().has(routine.id)) return;
    this.toggling.update((s) => new Set(s).add(routine.id));
    this.patch(routine.id, { enabled });
    this.api.update(routine.id, toRequest(routine, { enabled })).subscribe({
      next: (saved) => {
        this.done(this.toggling, routine.id);
        this.replace(saved);
        this.toast.success(enabled ? `“${saved.name}” is on.` : `“${saved.name}” is paused.`);
      },
      error: () => {
        this.done(this.toggling, routine.id);
        this.patch(routine.id, { enabled: !enabled });
      },
    });
  }

  runNow(routine: RoutineView): void {
    if (this.running().has(routine.id)) return;
    this.running.update((s) => new Set(s).add(routine.id));
    this.api.run(routine.id).subscribe({
      next: (run) => {
        this.done(this.running, routine.id);
        const message = runMessage(run);
        if (message.kind === 'error') this.toast.error(message.text, routine.name);
        else if (message.kind === 'warning') this.toast.warning(message.text, routine.name);
        else this.toast.success(message.text, routine.name);
        this.routines.reload();
        this.unread.refresh();
      },
      error: () => this.done(this.running, routine.id),
    });
  }

  history(routine: RoutineView, fromLink = false): void {
    this.dialogs
      .open<void, RoutineHistoryData>(
        RoutineHistoryComponent,
        { routine },
        {
          width: '460px',
          maxWidth: '100vw',
          height: '100%',
          positionStrategy: this.overlay.position().global().top('0').right('0'),
          panelClass: 'eb-drawer-panel',
          ariaLabelledBy: HISTORY_TITLE_ID,
        },
      )
      .closed.subscribe(() => fromLink && this.clearOpenParam());
  }

  async remove(routine: RoutineView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${routine.name}”?`,
      message: 'It stops running and its run history is deleted. Updates it already posted stay in your feed.',
      confirmLabel: 'Delete routine',
      danger: true,
    });
    if (!ok) return;
    this.api.delete(routine.id).subscribe({
      next: () => {
        this.toast.success(`“${routine.name}” deleted.`);
        this.routines.update((list) => (list ?? []).filter((r) => r.id !== routine.id));
        this.routines.reload();
      },
      error: () => undefined, // the interceptor shows the server's message
    });
  }

  private clearOpenParam(): void {
    void this.router.navigate([], { queryParams: { open: null }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private patch(id: number, patch: Partial<RoutineView>): void {
    this.routines.update((list) => (list ?? []).map((r) => (r.id === id ? { ...r, ...patch } : r)));
  }

  private replace(saved: RoutineView): void {
    this.routines.update((list) => (list ?? []).map((r) => (r.id === saved.id ? saved : r)));
  }

  private done(set: WritableSignal<ReadonlySet<number>>, id: number): void {
    set.update((s) => {
      const next = new Set(s);
      next.delete(id);
      return next;
    });
  }
}
