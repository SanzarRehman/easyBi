import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { SubscriptionRun, SubscriptionView } from '@core/api/delivery-models';
import { MailApi } from '@core/api/mail-api.service';
import { SubscriptionApi } from '@core/api/subscription-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { catchError, map, of } from 'rxjs';
import { describeSubscriptionSchedule, recipientSummary } from './delivery-text';
import { SubscribeDialogComponent, SubscribeDialogData } from './subscribe-dialog.component';

/** The words for a run's outcome. */
export function runSummary(run: SubscriptionRun): string {
  if (run.status === 'SUCCESS') return `Sent to ${run.sent} of ${run.recipients}`;
  if (run.status === 'PARTIAL') return `Sent to ${run.sent} of ${run.recipients}; the others were skipped`;
  return run.error || 'Nobody got the email';
}

/**
 * "My subscriptions" (a tab of the Routines page): the subscriptions the user owns, and those they receive. Owners
 * pause, resume, edit, send now, see the history and delete; recipients can unsubscribe.
 */
@Component({
  selector: 'eb-my-subscriptions',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './my-subscriptions.component.html',
  styleUrl: './my-subscriptions.component.scss',
})
export class MySubscriptionsComponent {
  private readonly api = inject(SubscriptionApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly auth = inject(AuthService);
  private readonly mailApi = inject(MailApi);

  protected readonly subscriptions = rxResource({ loader: () => this.api.list() });
  protected readonly list = computed(() => this.subscriptions.value() ?? []);
  protected readonly mailOff = rxResource({
    loader: () => this.mailApi.status().pipe(map((s) => !s.enabled), catchError(() => of(false))),
  });
  protected readonly busy = signal<ReadonlySet<number>>(new Set());
  /** The subscription whose run history is open, and its runs. */
  protected readonly openRuns = signal<number | null>(null);
  protected readonly runs = rxResource({
    request: () => this.openRuns() ?? undefined,
    loader: ({ request }) => this.api.runs(request),
  });

  protected readonly schedule = describeSubscriptionSchedule;
  protected readonly runSummary = runSummary;
  protected recipients(s: SubscriptionView): string {
    return recipientSummary(s, this.auth.user()?.id ?? null);
  }
  protected missingEmail(s: SubscriptionView): number {
    return s.recipients.filter((r) => !r.hasEmail).length;
  }
  protected link(s: SubscriptionView): unknown[] {
    return [s.itemType === 'DASHBOARD' ? '/dashboards' : '/reports', s.itemId];
  }

  private mark(id: number, on: boolean): void {
    this.busy.update((set) => {
      const next = new Set(set);
      if (on) next.add(id);
      else next.delete(id);
      return next;
    });
  }

  private replace(saved: SubscriptionView): void {
    this.subscriptions.update((list) => (list ?? []).map((s) => (s.id === saved.id ? saved : s)));
  }

  toggle(s: SubscriptionView): void {
    this.mark(s.id, true);
    this.api.setEnabled(s.id, !s.enabled).subscribe({
      next: (saved) => {
        this.mark(s.id, false);
        this.replace(saved);
        this.toast.success(saved.enabled ? `“${saved.name}” resumed.` : `“${saved.name}” paused.`);
      },
      error: () => this.mark(s.id, false),
    });
  }

  sendNow(s: SubscriptionView): void {
    this.mark(s.id, true);
    this.api.sendNow(s.id).subscribe({
      next: (run) => {
        this.mark(s.id, false);
        const text = runSummary(run);
        if (run.status === 'SUCCESS') this.toast.success(text, s.name);
        else if (run.status === 'PARTIAL') this.toast.warning(text, s.name);
        else this.toast.error(text, s.name);
        this.subscriptions.reload();
        if (this.openRuns() === s.id) this.runs.reload();
      },
      error: () => this.mark(s.id, false),
    });
  }

  edit(s: SubscriptionView): void {
    const data: SubscribeDialogData = { itemType: s.itemType, itemId: s.itemId, itemName: s.itemName, subscription: s };
    this.dialogs
      .open<SubscriptionView, SubscribeDialogData>(SubscribeDialogComponent, data, { width: '560px', maxWidth: '94vw' })
      .closed.subscribe((saved) => {
        if (!saved) return;
        this.replace(saved);
        this.toast.success(`“${saved.name}” saved.`);
      });
  }

  toggleRuns(s: SubscriptionView): void {
    this.openRuns.update((id) => (id === s.id ? null : s.id));
  }

  async remove(s: SubscriptionView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${s.name}”?`,
      message: 'Nobody receives it any more, and its history is deleted.',
      confirmLabel: 'Delete subscription',
      danger: true,
    });
    if (!ok) return;
    this.api.delete(s.id).subscribe({
      next: () => {
        this.toast.success(`“${s.name}” deleted.`);
        this.subscriptions.update((list) => (list ?? []).filter((x) => x.id !== s.id));
      },
      error: () => undefined,
    });
  }

  async unsubscribe(s: SubscriptionView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Unsubscribe from “${s.name}”?`,
      message: `You will stop getting it. ${s.ownerName} manages this subscription.`,
      confirmLabel: 'Unsubscribe',
    });
    if (!ok) return;
    this.api.unsubscribe(s.id).subscribe({
      next: () => {
        this.toast.success(`You no longer get “${s.name}”.`);
        this.subscriptions.update((list) => (list ?? []).filter((x) => x.id !== s.id));
      },
      error: () => undefined,
    });
  }
}
