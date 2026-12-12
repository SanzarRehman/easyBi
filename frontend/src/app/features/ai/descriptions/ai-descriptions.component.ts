import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { aiErrorMessage } from '@core/ai/ai-errors';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AiDescriptionsApi } from '@core/api/ai-descriptions-api.service';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DescriptionJob, DescriptionView } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { Subscription, catchError, of } from 'rxjs';
import { DescriptionReviewComponent } from './description-review.component';
import { jobPercent, pollJob } from './job-poller';

export const QUEUE_PAGE_SIZE = 25;

/** The server settings that turn the assistant on (names from backend/README.md). */
export const AI_ENV_VARS: readonly { name: string; text: string }[] = [
  { name: 'EASYBI_AI_ENABLED', text: 'true to turn the assistant on' },
  { name: 'EASYBI_AI_PROVIDER', text: 'OPENAI, GEMINI or OPENAI_COMPATIBLE' },
  { name: 'EASYBI_AI_MODEL', text: 'the model name (required, no default)' },
  { name: 'EASYBI_AI_API_KEY', text: 'the provider key (OPENAI and GEMINI; optional for OPENAI_COMPATIBLE)' },
  { name: 'EASYBI_AI_BASE_URL', text: 'the server URL (required for OPENAI_COMPATIBLE)' },
  {
    name: 'EASYBI_AI_METADATA_ENABLED',
    text: 'true to run descriptions, glossary drafts and embeddings on their own model (EASYBI_AI_METADATA_* settings, e.g. a local model); false turns them off',
  },
];

/**
 * /admin/ai-descriptions (PLATFORM_ADMIN, DATA_ADMIN): background jobs that ask the AI to describe catalog tables
 * (whole catalog or one schema, optionally only tables without a database comment), live progress and cancel,
 * job history, and the review queue of suggestions. When the assistant is off, explains how to turn it on;
 * reviewing earlier suggestions still works.
 */
@Component({
  selector: 'eb-ai-descriptions',
  imports: [
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    DescriptionReviewComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    DurationPipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './ai-descriptions.component.html',
  styleUrl: './ai-descriptions.component.scss',
})
export class AiDescriptionsComponent {
  private readonly api = inject(AiDescriptionsApi);
  private readonly catalog = inject(CatalogApi);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);
  protected readonly ai = inject(AiStatusService);

  protected readonly envVars = AI_ENV_VARS;
  protected readonly percent = jobPercent;
  protected readonly schemas = rxResource({ loader: () => this.catalog.schemas().pipe(catchError(() => of([]))) });

  // ---- Jobs -------------------------------------------------------------------------------------------------------
  protected readonly scope = signal<number | null>(null);
  protected readonly onlyWithoutComment = signal(true);
  /** Also redo AI drafts nobody reviewed yet (approved and rejected ones are kept). */
  protected readonly refreshDrafts = signal(false);
  protected readonly profileFirst = signal(true);
  /** Thousands of tokens; empty means no limit. */
  protected readonly budgetK = signal<number | null>(null);
  protected readonly starting = signal(false);
  protected readonly startError = signal<string | null>(null);
  protected readonly jobs = rxResource({ loader: () => this.api.jobs(20) });
  /** The job being watched (started here, or found running on load). */
  protected readonly live = signal<DescriptionJob | null>(null);
  protected readonly running = computed(() => {
    const live = this.live();
    if (live?.status === 'RUNNING') return live;
    return (this.jobs.value() ?? []).find((j) => j.status === 'RUNNING') ?? null;
  });
  /** Cancel was asked for this job (until it stops). */
  protected readonly cancelling = signal<number | null>(null);
  private poll: Subscription | null = null;
  private watching: number | null = null;

  // ---- Review queue -----------------------------------------------------------------------------------------------
  protected readonly queueSchema = signal<number | null>(null);
  protected readonly page = signal(0);
  protected readonly queue = rxResource({
    request: () => ({ schemaId: this.queueSchema(), page: this.page() }),
    loader: ({ request }) => this.api.queue({ status: 'SUGGESTED', schemaId: request.schemaId, page: request.page, size: QUEUE_PAGE_SIZE }),
  });
  protected readonly open = signal<number | null>(null);
  protected readonly pages = computed(() => {
    const q = this.queue.value();
    return q ? Math.max(1, Math.ceil(q.total / QUEUE_PAGE_SIZE)) : 1;
  });

  constructor() {
    // Follow a job that is already running when the page opens (or that someone else started).
    effect(() => {
      const running = (this.jobs.value() ?? []).find((j) => j.status === 'RUNNING');
      untracked(() => running && this.watch(running.id));
    });
    this.destroyRef.onDestroy(() => this.poll?.unsubscribe());
  }

  start(): void {
    if (this.starting() || this.running()) return;
    this.starting.set(true);
    this.startError.set(null);
    const budget = this.budgetK();
    const request = {
      schemaId: this.scope(),
      onlyWithoutComment: this.onlyWithoutComment(),
      mode: this.refreshDrafts() ? ('REFRESH_DRAFTS' as const) : ('MISSING' as const),
      profileFirst: this.profileFirst(),
      tokenBudget: budget && budget > 0 ? Math.round(budget * 1000) : null,
    };
    this.api.startJob(request, { silent: true }).subscribe({
      next: (id) => {
        this.starting.set(false);
        this.toast.success('Description job started.');
        this.watch(id);
      },
      error: (e: unknown) => {
        this.starting.set(false);
        const conflict = e instanceof ApiError && e.isConflict;
        this.startError.set(conflict ? 'A description job is already running. Wait for it to finish or cancel it.' : aiErrorMessage(e).message);
        if (conflict) this.jobs.reload();
      },
    });
  }

  cancel(job: DescriptionJob): void {
    this.api.cancelJob(job.id).subscribe({
      next: () => {
        this.toast.info('Cancelling the job after the current table…');
        this.cancelling.set(job.id);
        this.watch(job.id);
      },
      error: () => this.jobs.reload(),
    });
  }

  private watch(id: number): void {
    if (this.watching === id && this.poll && !this.poll.closed) return;
    this.poll?.unsubscribe();
    this.watching = id;
    this.poll = pollJob((x) => this.api.job(x), id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (job) => {
          this.live.set(job);
          if (job.status !== 'RUNNING') this.finished(job);
        },
        error: () => (this.watching = null),
      });
  }

  private finished(job: DescriptionJob): void {
    this.watching = null;
    this.cancelling.set(null);
    const text = `${job.described} described, ${job.failed} failed`;
    if (job.status === 'SUCCEEDED') this.toast.success(`Description job finished: ${text}.`);
    else if (job.status === 'CANCELLED') this.toast.info(`Description job cancelled: ${text}.`);
    else if (job.status === 'BUDGET_REACHED') this.toast.info(`Description job stopped at its token budget: ${text}.`);
    else this.toast.warning(`Description job failed: ${job.lastError ?? text}.`);
    this.jobs.reload();
    this.queue.reload();
  }

  protected setBudget(text: string): void {
    const value = Number(text);
    this.budgetK.set(text.trim() && Number.isFinite(value) && value > 0 ? value : null);
  }

  /** "12.3k tokens", or nothing when unknown. */
  protected tokens(job: DescriptionJob): string {
    if (!job.tokensUsed) return '';
    const used = job.tokensUsed >= 1000 ? `${(job.tokensUsed / 1000).toFixed(1)}k` : `${job.tokensUsed}`;
    return job.tokenBudget ? `${used} of ${Math.round(job.tokenBudget / 1000)}k tokens` : `${used} tokens`;
  }

  protected scopeLabel(job: DescriptionJob): string {
    return job.schema ? `Schema ${job.schema}` : 'Whole catalog';
  }

  // ---- Queue ----------------------------------------------------------------------------------------------------

  toggle(tableId: number): void {
    this.open.set(this.open() === tableId ? null : tableId);
  }

  setQueueSchema(value: string): void {
    this.queueSchema.set(value ? Number(value) : null);
    this.page.set(0);
    this.open.set(null);
  }

  goTo(page: number): void {
    this.page.set(Math.max(0, Math.min(this.pages() - 1, page)));
    this.open.set(null);
  }

  reviewed(view: DescriptionView): void {
    const done = view.aiStatus !== 'SUGGESTED' && !view.columns.some((c) => c.aiStatus === 'SUGGESTED');
    if (done) {
      this.open.set(null);
      this.queue.reload();
    }
  }
}
