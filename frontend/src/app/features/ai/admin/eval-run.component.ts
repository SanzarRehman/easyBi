import { Overlay } from '@angular/cdk/overlay';
import { TitleCasePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { EVAL_COMPONENTS, EvalComponentName, EvalOutcome, EvalResult, EvalRun } from '@core/api/ai-admin-models';
import { errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { Subscription, firstValueFrom } from 'rxjs';
import { pollJob } from '../descriptions/job-poller';
import { METRIC_TILES, OUTCOME_META, pct, percentOf } from './ai-admin-meta';
import { BREAKDOWN_SERIES, EvalBreakdownChartComponent, breakdownRows } from './eval-breakdown-chart.component';
import { COMPONENT_LABELS, EvalResultDrawerComponent } from './eval-result-drawer.component';

export const RUN_POLL_MS = 3000;

/** Results that match the outcome and difficulty filters ('' = all). */
export function filterResults(results: readonly EvalResult[], outcome: EvalOutcome | '', difficulty: string): EvalResult[] {
  return results.filter((r) => (!outcome || r.outcome === outcome) && (!difficulty || r.difficulty === difficulty));
}

/**
 * Admin → Accuracy → a run (/admin/ai-accuracy/runs/:id): headline scores, scores by difficulty and by category, and
 * every question with its outcome and scores; a question opens a drawer with the drafted query. A running run is
 * followed and can be cancelled.
 */
@Component({
  selector: 'eb-eval-run',
  imports: [
    TitleCasePipe,
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    EvalBreakdownChartComponent,
    CountPipe,
    DateTimePipe,
    DurationPipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './eval-run.component.html',
  styleUrl: './eval-run.component.scss',
})
export class EvalRunComponent {
  private readonly api = inject(EvalApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly overlay = inject(Overlay);
  private readonly breadcrumbs = inject(BreadcrumbService);

  readonly id = input.required({ transform: numberAttribute });

  protected readonly run = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.run(request) });
  protected readonly outcome = signal<EvalOutcome | ''>('');
  protected readonly difficulty = signal('');
  protected readonly cancelling = signal(false);

  protected readonly tiles = METRIC_TILES;
  protected readonly series = BREAKDOWN_SERIES;
  protected readonly outcomes = OUTCOME_META;
  protected readonly outcomeKeys = Object.keys(OUTCOME_META) as EvalOutcome[];
  protected readonly parts = EVAL_COMPONENTS;
  protected readonly partLabels = COMPONENT_LABELS;
  protected readonly pct = pct;
  protected readonly percent = percentOf;

  protected readonly metrics = computed(() => this.run.value()?.metrics ?? null);
  protected readonly byDifficulty = computed(() => breakdownRows(this.metrics()?.byDifficulty, 'difficulty'));
  protected readonly byCategory = computed(() => breakdownRows(this.metrics()?.byCategory, 'category'));
  protected readonly results = computed(() => this.run.value()?.results ?? []);
  protected readonly difficulties = computed(() => [...new Set(this.results().map((r) => r.difficulty))].sort());
  protected readonly shown = computed(() => filterResults(this.results(), this.outcome(), this.difficulty()));
  protected readonly running = computed(() => this.run.value()?.status === 'RUNNING');
  protected readonly retrieval = computed(() => {
    const mode = this.run.value()?.retrievalConfig?.mode;
    return mode === 'HYBRID' ? 'Hybrid (keywords and meaning)' : mode === 'KEYWORD_ONLY' ? 'Keywords only' : '—';
  });

  private poll: Subscription | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
    effect(() => {
      const run = this.run.value();
      untracked(() => {
        if (!run) return;
        this.breadcrumbs.set([
          { label: 'Accuracy', url: '/admin/ai-accuracy' },
          { label: `Run #${run.id}`, url: null },
        ]);
        if (run.status === 'RUNNING' && !this.poll) this.follow(run.id);
      });
    });
  }

  protected setOutcome(value: string): void {
    this.outcome.set(value as EvalOutcome | '');
  }

  protected component(r: EvalResult, name: EvalComponentName): string {
    return pct(r.components?.[name]?.f1);
  }

  protected execution(r: EvalResult): string {
    if (!r.executed) return 'Not run';
    return r.executionOk ? 'OK' : 'Failed';
  }

  open(result: EvalResult): void {
    this.dialogs.open<void, EvalResult>(EvalResultDrawerComponent, result, {
      width: '640px',
      maxWidth: '100vw',
      height: '100%',
      positionStrategy: this.overlay.position().global().top('0').right('0'),
      panelClass: 'eb-drawer-panel',
      ariaLabelledBy: 'eval-result-title',
    });
  }

  async cancel(): Promise<void> {
    const run = this.run.value();
    if (!run || run.status !== 'RUNNING' || this.cancelling()) return;
    this.cancelling.set(true);
    try {
      await firstValueFrom(this.api.cancel(run.id, { silent: true }));
      this.toast.info('The run stops after the current question.', 'Cancelling');
    } catch (e) {
      this.toast.error(errorMessage(e), 'Could not cancel');
    } finally {
      this.cancelling.set(false);
    }
  }

  private follow(id: number): void {
    this.poll = pollJob<EvalRun>((x) => this.api.run(x), id, RUN_POLL_MS).subscribe({
      next: (latest) => {
        this.run.set(latest);
        if (latest.status !== 'RUNNING') this.poll = null;
      },
      error: () => (this.poll = null),
    });
  }
}
