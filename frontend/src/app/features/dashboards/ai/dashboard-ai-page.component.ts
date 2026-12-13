import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { aiErrorMessage } from '@core/ai/ai-errors';
import { DashboardAiApi } from '@core/api/dashboard-ai-api.service';
import { BuildChart, CHART_SIZES, ChartSize, DashboardBuild, PlannedChart } from '@core/api/dashboard-ai-models';
import { VISUAL_TYPES, VisualType } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { pollJob } from '@features/ai/descriptions/job-poller';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { VISUAL_LABELS } from '@shared/charts/visual-options';
import { AgoPipe, CountPipe } from '@shared/pipes/format.pipes';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { Subscription } from 'rxjs';
import { canEditDashboard } from '../dashboard-common';
import { DashboardBuildTracker } from './build-tracker.service';

/** The server plans 4–8 charts by default; the editor lets the user go up to this many (the server checks too). */
export const MAX_PLAN_CHARTS = 8;
export const MAX_REQUEST = 2000;

export const SIZE_LABELS: Record<ChartSize, string> = { SMALL: 'Small', MEDIUM: 'Half row', LARGE: 'Full row' };

const STOP_REASONS: Record<string, string> = {
  TOKEN_BUDGET: 'The build stopped at its token budget.',
  TIME_LIMIT: 'The build stopped at its time limit.',
  PROVIDER_ERROR: 'The build stopped because the AI provider failed.',
  CANCELLED: 'The build was cancelled.',
};

type Step = 'request' | 'plan' | 'build';

/**
 * "Create with AI" (/dashboards/ai): describe a dashboard in one request, review the planned charts (rename,
 * reorder, remove, add, change the visual or size), then follow the build chart by chart and open the result.
 * Query parameters: `workspaceId` and `request` prefill the first step (Home sends them); `build` follows a build.
 * The first step also lists the user's recent builds, so a build left running can be found again.
 */
@Component({
  selector: 'eb-dashboard-ai-page',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, StatusPillComponent, AgoPipe, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard-ai-page.component.html',
  styleUrl: './dashboard-ai-page.component.scss',
})
export class DashboardAiPageComponent {
  private readonly api = inject(DashboardAiApi);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);
  private readonly context = inject(WorkspaceContext);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);
  /** The user's recent builds (shown on the first step); told which build this page follows. */
  protected readonly tracker = inject(DashboardBuildTracker);
  protected readonly recent = computed(() => this.tracker.builds().slice(0, 5));

  protected readonly visualTypes = VISUAL_TYPES;
  protected readonly visualLabels = VISUAL_LABELS;
  protected readonly sizes = CHART_SIZES;
  protected readonly sizeLabels = SIZE_LABELS;
  protected readonly maxRequest = MAX_REQUEST;

  protected readonly workspaces = rxResource({ loader: () => this.workspaceApi.list() });
  /** Workspaces where the user may create dashboards (and so reports). */
  protected readonly editable = computed(() => {
    const admin = this.auth.hasAnyRole(['PLATFORM_ADMIN']);
    return (this.workspaces.value() ?? []).filter((w) => canEditDashboard(w.myRole, admin));
  });

  protected readonly step = signal<Step>('request');
  protected readonly workspaceId = signal<number | null>(null);
  protected readonly request = signal('');
  protected readonly planning = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly name = signal('');
  protected readonly description = signal('');
  protected readonly charts = signal<PlannedChart[]>([]);
  protected readonly warnings = signal<string[]>([]);
  protected readonly maxCharts = computed(() => Math.max(MAX_PLAN_CHARTS, this.planSize()));
  private readonly planSize = signal(0);

  protected readonly build = signal<DashboardBuild | null>(null);
  protected readonly starting = signal(false);
  protected readonly cancelling = signal(false);
  protected readonly retrying = signal<number | null>(null);
  protected readonly running = computed(() => this.build()?.status === 'RUNNING');
  protected readonly percent = computed(() => {
    const b = this.build();
    return b && b.total ? Math.round((Math.min(b.processed, b.total) / b.total) * 100) : 0;
  });
  protected readonly canBuild = computed(
    () => !!this.name().trim() && this.charts().length > 0 && this.charts().every((c) => !!c.question.trim()) && this.workspaceId() !== null && !this.starting(),
  );

  private poll: Subscription | null = null;
  /** The build this page follows. */
  private watching: number | null = null;
  private sawRunning = false;

  constructor() {
    const params = this.route.snapshot.queryParamMap;
    const ws = Number(params.get('workspaceId'));
    if (Number.isFinite(ws) && ws > 0) this.workspaceId.set(ws);
    this.request.set((params.get('request') ?? '').slice(0, MAX_REQUEST));
    // `build` may change while the page is open (a "Review the build" link, a recent build): follow it.
    this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe((query) => {
      const buildId = Number(query.get('build'));
      if (Number.isFinite(buildId) && buildId > 0 && buildId !== this.watching) {
        this.step.set('build');
        this.watch(buildId);
      }
    });
    this.destroyRef.onDestroy(() => this.tracker.watch(null));
    // Start in a workspace the user may edit: the asked-for one, else the one in use, else the first.
    effect(() => {
      const list = this.editable();
      untracked(() => {
        if (!list.length) return;
        const current = this.workspaceId();
        if (current !== null && list.some((w) => w.id === current)) return;
        const used = this.context.current();
        this.workspaceId.set(list.some((w) => w.id === used) ? used : list[0].id);
      });
    });
  }

  chooseWorkspace(value: string): void {
    const id = Number(value);
    this.workspaceId.set(Number.isFinite(id) && id > 0 ? id : null);
  }

  makePlan(): void {
    const workspaceId = this.workspaceId();
    const request = this.request().trim();
    if (workspaceId === null || !request || this.planning()) return;
    this.planning.set(true);
    this.error.set(null);
    this.api.plan({ workspaceId, request }).subscribe({
      next: (plan) => {
        this.planning.set(false);
        this.name.set(plan.title ?? '');
        this.description.set(plan.description ?? '');
        this.charts.set((plan.charts ?? []).map((c) => ({ ...c })));
        this.planSize.set(plan.charts?.length ?? 0);
        this.warnings.set(plan.warnings ?? []);
        this.step.set('plan');
      },
      error: (e) => {
        this.planning.set(false);
        this.error.set(aiErrorMessage(e).message);
      },
    });
  }

  backToRequest(): void {
    this.error.set(null);
    this.step.set('request');
  }

  setQuestion(index: number, question: string): void {
    this.patch(index, { question });
  }

  setVisual(index: number, visual: string): void {
    this.patch(index, { visual: visual as VisualType });
  }

  setSize(index: number, size: string): void {
    this.patch(index, { size: size as ChartSize });
  }

  move(index: number, delta: number): void {
    const list = [...this.charts()];
    const to = index + delta;
    if (to < 0 || to >= list.length) return;
    [list[index], list[to]] = [list[to], list[index]];
    this.charts.set(list);
  }

  remove(index: number): void {
    this.charts.set(this.charts().filter((_, i) => i !== index));
  }

  addChart(): void {
    if (this.charts().length >= this.maxCharts()) return;
    this.charts.set([...this.charts(), { question: '', visual: 'COLUMN', size: 'MEDIUM' }]);
  }

  startBuild(): void {
    const workspaceId = this.workspaceId();
    if (!this.canBuild() || workspaceId === null) return;
    this.starting.set(true);
    this.error.set(null);
    const charts = this.charts().map((c) => ({ ...c, question: c.question.trim() }));
    this.api
      .start({ workspaceId, name: this.name().trim(), description: this.description().trim() || null, request: this.request().trim() || null, charts })
      .subscribe({
        next: (build) => {
          this.starting.set(false);
          this.sawRunning = true;
          this.build.set(build);
          this.step.set('build');
          void this.router.navigate([], { relativeTo: this.route, queryParams: { build: build.id }, replaceUrl: true });
          this.watch(build.id);
        },
        error: (e) => {
          this.starting.set(false);
          this.error.set(aiErrorMessage(e).message);
        },
      });
  }

  cancel(): void {
    const build = this.build();
    if (!build || this.cancelling()) return;
    this.cancelling.set(true);
    this.api.cancel(build.id).subscribe({
      next: (b) => {
        this.build.set(b);
        this.toast.info('Cancelling the build after the current chart…');
      },
      error: (e) => {
        this.cancelling.set(false);
        this.error.set(aiErrorMessage(e).message);
      },
    });
  }

  retry(chart: BuildChart): void {
    const build = this.build();
    if (!build || this.running() || this.retrying() !== null) return;
    this.retrying.set(chart.ordinal);
    this.error.set(null);
    this.api.retry(build.id, chart.ordinal).subscribe({
      next: (b) => {
        this.retrying.set(null);
        this.sawRunning = true;
        this.build.set(b);
        this.watch(b.id);
      },
      error: (e) => {
        this.retrying.set(null);
        this.error.set(aiErrorMessage(e).message);
      },
    });
  }

  /** Back to the first step (keeps the workspace and request) for another dashboard. */
  /** Follows one of the recent builds. */
  open(id: number): void {
    this.error.set(null);
    if (this.build()?.id !== id) this.build.set(null);
    this.step.set('build');
    this.watch(id);
    void this.router.navigate([], { relativeTo: this.route, queryParams: { build: id }, replaceUrl: true });
  }

  startOver(): void {
    this.poll?.unsubscribe();
    this.watching = null;
    this.tracker.watch(null);
    this.tracker.refresh();
    this.build.set(null);
    this.error.set(null);
    this.step.set('request');
    void this.router.navigate([], { relativeTo: this.route, queryParams: {}, replaceUrl: true });
  }

  /** A failed, skipped or cancelled chart can be built again once the build has stopped. */
  canRetry(chart: BuildChart): boolean {
    return !this.running() && (chart.status === 'FAILED' || chart.status === 'SKIPPED' || chart.status === 'CANCELLED');
  }

  stopReason(build: DashboardBuild): string | null {
    return build.stopReason ? (STOP_REASONS[build.stopReason] ?? null) : null;
  }

  done(build: DashboardBuild): number {
    return build.charts.filter((c) => c.status === 'DONE').length;
  }

  private patch(index: number, patch: Partial<PlannedChart>): void {
    this.charts.set(this.charts().map((c, i) => (i === index ? { ...c, ...patch } : c)));
  }

  private watch(id: number): void {
    this.poll?.unsubscribe();
    this.watching = id;
    this.tracker.watch(id);
    this.poll = pollJob((x) => this.api.get(x), id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (build) => {
          this.build.set(build);
          this.tracker.update(build);
          if (build.status === 'RUNNING') {
            this.sawRunning = true;
          } else {
            this.cancelling.set(false);
            // A build opened after it finished (from the link) is not announced again.
            if (this.sawRunning) this.finished(build);
            this.sawRunning = false;
          }
        },
        error: (e) => this.error.set(aiErrorMessage(e).message),
      });
  }

  private finished(build: DashboardBuild): void {
    const done = this.done(build);
    if (build.status === 'SUCCEEDED') this.toast.success(`Dashboard "${build.name}" is ready with ${done} charts.`);
    else if (build.status === 'PARTIAL') this.toast.info(`Dashboard "${build.name}" was created with ${done} of ${build.total} charts.`);
    else if (build.status === 'CANCELLED') this.toast.info('The build was cancelled.');
    else this.toast.warning(`No chart could be built${build.lastError ? ': ' + build.lastError : '.'}`);
  }
}
