import { TitleCasePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { EvalRun } from '@core/api/ai-admin-models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { ApiError, errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { Subscription, catchError, firstValueFrom, of, switchMap, takeWhile, timer } from 'rxjs';
import { isAiOff, pct } from './ai-admin-meta';

export const RUNS_POLL_MS = 3000;
export const DEFAULT_K = 10;
export const MAX_K = 80;

/** Entries of a count map, largest first (ties by name). */
export function mix(counts: Record<string, number> | null | undefined): { name: string; count: number }[] {
  return Object.entries(counts ?? {})
    .map(([name, count]) => ({ name, count }))
    .sort((a, b) => b.count - a.count || a.name.localeCompare(b.name));
}

/** Why the run settings cannot be used, or null. */
export function runFormError(form: { goldSetId: string; workspaceId: number | null; limit: number | null; k: number | null }): string | null {
  if (!form.goldSetId) return 'Choose a gold set.';
  if (!form.workspaceId) return 'Choose the space the questions are asked in.';
  if (form.limit !== null && (!Number.isInteger(form.limit) || form.limit < 1)) return 'The question limit must be a whole number of 1 or more.';
  if (form.k === null || !Number.isInteger(form.k) || form.k < 1 || form.k > MAX_K) return `k must be a whole number from 1 to ${MAX_K}.`;
  return null;
}

/**
 * Admin → Accuracy (/admin/ai-accuracy): the gold sets (questions with the expected answer), starting a run of Ask
 * against one, and the runs with their model, prompt version, retrieval mode and headline scores. Two runs can be
 * compared. When AI is off, starting explains that a provider must be configured first.
 */
@Component({
  selector: 'eb-accuracy',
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
    AgoPipe,
    CountPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './accuracy.component.html',
  styleUrl: './accuracy.component.scss',
})
export class AccuracyComponent {
  private readonly api = inject(EvalApi);
  private readonly router = inject(Router);
  private readonly workspaceApi = inject(WorkspaceApi);

  protected readonly goldSets = rxResource({ loader: () => this.api.goldSets() });
  protected readonly runs = rxResource({ loader: () => this.api.runs(null, 50) });
  protected readonly workspaces = rxResource({ loader: () => this.workspaceApi.list().pipe(catchError(() => of([]))) });

  protected readonly goldSetId = signal('');
  protected readonly workspaceId = signal<number | null>(null);
  protected readonly limit = signal<number | null>(null);
  protected readonly k = signal<number | null>(DEFAULT_K);
  protected readonly execute = signal(true);
  protected readonly strictSchema = signal(false);
  protected readonly starting = signal(false);
  protected readonly startError = signal<{ message: string; aiOff: boolean } | null>(null);
  protected readonly compare = signal<number[]>([]);

  protected readonly mix = mix;
  protected readonly pct = pct;
  protected readonly formError = computed(() =>
    runFormError({ goldSetId: this.goldSetId(), workspaceId: this.workspaceId(), limit: this.limit(), k: this.k() }),
  );
  protected readonly anyRunning = computed(() => (this.runs.value() ?? []).some((r) => r.status === 'RUNNING'));
  protected readonly goldSetNames = computed(() => new Map((this.goldSets.value() ?? []).map((g) => [g.id, g.name])));

  private poll: Subscription | null = null;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
    // The first gold set and space are chosen for a quick start.
    effect(() => {
      const sets = this.goldSets.value();
      untracked(() => {
        if (sets?.length && !this.goldSetId()) this.goldSetId.set(sets[0].id);
      });
    });
    effect(() => {
      const list = this.workspaces.value();
      untracked(() => {
        if (list?.length && this.workspaceId() === null) this.workspaceId.set(list[0].id);
      });
    });
    // While a run is going, the list follows it.
    effect(() => {
      const running = this.anyRunning();
      untracked(() => {
        this.poll?.unsubscribe();
        this.poll = null;
        if (!running) return;
        this.poll = timer(RUNS_POLL_MS, RUNS_POLL_MS)
          .pipe(
            switchMap(() => this.api.runs(null, 50).pipe(catchError(() => of(null)))),
            takeWhile((list) => !list || list.some((r) => r.status === 'RUNNING'), true),
          )
          .subscribe((list) => {
            if (list) this.runs.set(list);
          });
      });
    });
  }

  protected setNumber(target: 'limit' | 'k', value: string): void {
    const n = value === '' ? null : Number(value);
    (target === 'limit' ? this.limit : this.k).set(n);
  }

  async start(): Promise<void> {
    if (this.formError() || this.starting()) return;
    this.starting.set(true);
    this.startError.set(null);
    try {
      const run = await firstValueFrom(
        this.api.start({
          goldSetId: this.goldSetId(),
          workspaceId: this.workspaceId()!,
          limit: this.limit(),
          k: this.k(),
          execute: this.execute(),
          strictSchema: this.strictSchema(),
        }),
      );
      void this.router.navigate(['/admin/ai-accuracy/runs', run.id]);
    } catch (e) {
      if (isAiOff(e)) {
        this.startError.set({ message: 'The AI assistant is off, so there is nothing to measure yet.', aiOff: true });
      } else if (e instanceof ApiError && e.status === 409) {
        this.startError.set({ message: e.problem?.detail || 'A run is already going. Wait for it to finish or cancel it.', aiOff: false });
      } else {
        this.startError.set({ message: errorMessage(e), aiOff: false });
      }
    } finally {
      this.starting.set(false);
    }
  }

  toggleCompare(id: number, on: boolean): void {
    this.compare.update((ids) => (on ? [...ids.filter((x) => x !== id), id].slice(-2) : ids.filter((x) => x !== id)));
  }

  openCompare(): void {
    const [a, b] = this.compare();
    if (a && b) void this.router.navigate(['/admin/ai-accuracy/compare'], { queryParams: { a, b } });
  }

  protected goldSetName(run: EvalRun): string {
    return this.goldSetNames().get(run.goldSetId) ?? run.goldSetId;
  }

  protected retrievalMode(run: EvalRun): string {
    const mode = run.retrievalConfig?.mode;
    return mode === 'HYBRID' ? 'Hybrid' : mode === 'KEYWORD_ONLY' ? 'Keywords only' : '—';
  }
}
