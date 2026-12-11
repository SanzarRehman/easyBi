import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ProfileApi } from '@core/api/graph-api.service';
import { ColumnProfile, ProfileJob, TableProfile } from '@core/api/graph-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { Subscription, switchMap, takeWhile, timer } from 'rxjs';
import { noteLabel } from '../graph-labels';

export const PROFILE_POLL_MS = 1500;

interface StartProblem {
  title: string;
  message: string;
}

/** The share of a top value among the profiled rows, 0–100. */
export function valueShare(count: number, profile: Pick<TableProfile, 'sampleRows'>, column: Pick<ColumnProfile, 'topValues'>): number {
  const base = profile.sampleRows || Math.max(1, ...(column.topValues ?? []).map((v) => v.count));
  return Math.min(100, Math.round((count / Math.max(1, base)) * 100));
}

/** A friendly message for a failed start: 400 out of scope, 409 already running, the rest as the server says. */
export function startProblem(error: unknown): StartProblem {
  if (error instanceof ApiError && error.status === 400) {
    return {
      title: 'This table is outside the profiling scope',
      message: `Profiling only covers the schemas in the graph scope (in development that is one schema, to keep the load small). ${error.message}`,
    };
  }
  if (error instanceof ApiError && error.isConflict) {
    return { title: 'A profile is already running', message: 'Another profile job is running on this connection. Try again when it has finished.' };
  }
  return { title: 'Could not start the profile', message: errorMessage(error) };
}

/**
 * The "Profile" tab of a catalog table (stewards and admins only): run a profile job, follow its progress, then
 * per-column statistics (nulls, distinct values, min and max, top values as small bars, notes).
 */
@Component({
  selector: 'eb-profile-panel',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, AgoPipe, CountPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './profile-panel.component.html',
  styleUrl: './profile-panel.component.scss',
})
export class ProfilePanelComponent {
  private readonly api = inject(ProfileApi);
  readonly tableId = input.required<number>();

  protected readonly profile = rxResource({ request: () => this.tableId(), loader: ({ request }) => this.api.table(request) });
  protected readonly notProfiled = computed(() => {
    const e = this.profile.error();
    return e instanceof ApiError && e.isNotFound;
  });
  protected readonly job = signal<ProfileJob | null>(null);
  protected readonly starting = signal(false);
  protected readonly problem = signal<StartProblem | null>(null);
  protected readonly running = computed(() => this.starting() || this.job()?.status === 'RUNNING');
  protected readonly progress = computed(() => {
    const j = this.job();
    if (!j?.totalTables) return null;
    return Math.round((100 * (j.processed ?? 0)) / j.totalTables);
  });

  protected readonly note = noteLabel;
  protected readonly share = valueShare;
  private poll: Subscription | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
    // A profile of this table that is still running (started before a reload, or by someone else) is followed.
    effect(() => {
      const id = this.tableId();
      untracked(() => {
        this.poll?.unsubscribe();
        this.job.set(null);
        this.problem.set(null);
        this.api.jobs(5, id).subscribe({
          next: (jobs) => {
            const runningJob = jobs.find((j) => j.tableId === id && j.status === 'RUNNING');
            if (runningJob) this.follow(runningJob.id);
          },
          error: () => undefined,
        });
      });
    });
  }

  run(): void {
    this.starting.set(true);
    this.problem.set(null);
    this.api.start({ tableId: this.tableId() }, { silent: true }).subscribe({
      next: (id) => {
        this.starting.set(false);
        this.follow(id);
      },
      error: (e: unknown) => {
        this.starting.set(false);
        this.problem.set(startProblem(e));
      },
    });
  }

  private follow(id: number): void {
    this.poll?.unsubscribe();
    this.poll = timer(0, PROFILE_POLL_MS)
      .pipe(
        switchMap(() => this.api.job(id)),
        takeWhile((job) => job.status === 'RUNNING', true),
      )
      .subscribe({
        next: (job) => {
          this.job.set(job);
          if (job.status !== 'RUNNING') {
            if (job.status === 'FAILED' || (job.failed ?? 0) > 0) {
              this.problem.set({ title: 'The profile failed', message: job.lastError ?? 'The source database could not be read.' });
            }
            this.profile.reload();
          }
        },
        error: (e: unknown) => {
          this.job.set(null);
          this.problem.set({ title: 'Lost track of the profile job', message: errorMessage(e) });
        },
      });
  }

  protected nullTone(pct: number | null): string {
    if (pct === null) return '';
    return pct >= 50 ? 'high' : pct > 0 ? 'some' : 'none';
  }
}
