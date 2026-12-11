import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { EmbeddingApi } from '@core/api/ai-admin-api.service';
import { EmbeddingJob } from '@core/api/ai-admin-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { Subscription, firstValueFrom } from 'rxjs';
import { pollJob } from '../descriptions/job-poller';
import { BLOCKING_REASONS, OBJECT_LABELS, REASON_TEXT, isAiOff, percentOf } from './ai-admin-meta';

/**
 * Admin → Search & embeddings (/admin/ai-search): how Ask finds tables (hybrid or keywords only, and why), the
 * embedding model and storage, how much of the catalog is embedded, the retrieval weights; rebuild (changes only or
 * everything) with live progress and cancel, and the job history.
 */
@Component({
  selector: 'eb-embeddings',
  imports: [
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    DurationPipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './embeddings.component.html',
  styleUrl: './embeddings.component.scss',
})
export class EmbeddingsComponent {
  private readonly api = inject(EmbeddingApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  protected readonly status = rxResource({ loader: () => this.api.status() });
  protected readonly jobs = rxResource({ loader: () => this.api.jobs(20) });
  /** The job being followed (started here, or found running). */
  protected readonly job = signal<EmbeddingJob | null>(null);
  protected readonly starting = signal<'incremental' | 'full' | null>(null);
  protected readonly cancelling = signal(false);
  protected readonly rebuildError = signal<string | null>(null);

  protected readonly reasonText = REASON_TEXT;
  protected readonly objectLabels = OBJECT_LABELS;
  protected readonly percent = percentOf;

  protected readonly running = computed(() => this.job()?.status === 'RUNNING');
  /** A rebuild cannot help until the server's settings change. */
  protected readonly blocked = computed(() => {
    const reason = this.status.value()?.reason;
    return !!reason && BLOCKING_REASONS.includes(reason);
  });

  private poll: Subscription | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
    // A job that is already running (started elsewhere) is followed too.
    effect(() => {
      const last = this.status.value()?.lastJob;
      untracked(() => {
        if (last?.status === 'RUNNING' && this.job()?.id !== last.id) this.follow(last);
      });
    });
  }

  async rebuild(full: boolean): Promise<void> {
    if (this.starting() || this.running()) return;
    if (full) {
      const ok = await this.dialogs.confirm({
        title: 'Re-embed everything?',
        message: 'Every table, column, glossary term and dataset is sent to the embedding model again, even when nothing changed. This takes longer and costs more provider requests than a rebuild of the changes.',
        confirmLabel: 'Full rebuild',
      });
      if (!ok) return;
    }
    this.starting.set(full ? 'full' : 'incremental');
    this.rebuildError.set(null);
    try {
      const job = await firstValueFrom(this.api.rebuild(full));
      this.follow(job);
    } catch (e) {
      this.rebuildError.set(isAiOff(e) ? 'The AI assistant is off: configure a provider and an embedding model first.' : errorMessage(e));
    } finally {
      this.starting.set(null);
    }
  }

  async cancel(): Promise<void> {
    const job = this.job();
    if (!job || this.cancelling()) return;
    this.cancelling.set(true);
    try {
      await firstValueFrom(this.api.cancel(job.id, { silent: true }));
      this.job.set({ ...job, cancelRequested: true });
      this.toast.info('The job stops after the current batch.', 'Cancelling');
    } catch (e) {
      this.toast.error(errorMessage(e), 'Could not cancel');
    } finally {
      this.cancelling.set(false);
    }
  }

  private follow(job: EmbeddingJob): void {
    this.poll?.unsubscribe();
    this.job.set(job);
    if (job.status !== 'RUNNING') return;
    this.poll = pollJob((id) => this.api.job(id), job.id).subscribe({
      next: (latest) => {
        this.job.set(latest);
        if (latest.status !== 'RUNNING') {
          this.status.reload();
          this.jobs.reload();
          if (latest.status === 'SUCCEEDED') this.toast.success(`${latest.embedded} embedded, ${latest.unchanged} unchanged, ${latest.removed} removed.`, 'Embeddings rebuilt');
        }
      },
      error: () => undefined, // the history and status still show the outcome after a reload
    });
  }
}
