import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { FeedApi } from '@core/api/feed-api.service';
import { QueryFilter, QueryResult, VersionSelector } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { AskContext, ExplainTarget } from '@core/ai/ai-panel.service';
import { ApiError } from '@core/http/api-error';
import { FEATURES } from '@core/features';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { LineageLinkComponent } from '@features/graph/lineage/lineage-link.component';
import { ChartComponent } from '@shared/charts/chart.component';
import { VISUAL_LABELS, normalizeOptions } from '@shared/charts/visual-options';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { FilterEditorComponent, FilterField } from '@shared/query/filter-editor.component';
import { defaultOperator, describeFilter, isFilterComplete } from '@shared/query/filter-rules';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { Subject, catchError, debounceTime, map, of, startWith, switchMap } from 'rxjs';
import { ReportVersionsData, ReportVersionsDialogComponent } from './dialogs/versions-dialog.component';
import { canAdminReport, canEditReport, csvFileName, resultToCsv } from './report-draft';
import { ResultNotesComponent } from './result-notes.component';

interface RunState {
  result: QueryResult | null;
  error: unknown;
  running: boolean;
}

/**
 * Report viewer: the published version (contributors can switch to the latest draft), with extra filters the
 * viewer adds on top of the report's own (AND-ed by POST /api/reports/{id}/run). Exports the current result
 * to CSV in the browser.
 */
@Component({
  selector: 'eb-report-viewer',
  imports: [
    RouterLink,
    LineageLinkComponent,
    IconComponent,
    ChartComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    FilterEditorComponent,
    AiSlotComponent,
    ResultNotesComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './report-viewer.component.html',
  styleUrl: './report-viewer.component.scss',
})
export class ReportViewerComponent {
  private readonly api = inject(ReportApi);
  private readonly datasetApi = inject(DatasetApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly feedApi = inject(FeedApi);

  readonly reportId = input.required<number, unknown>({ transform: numberAttribute });

  protected readonly visualLabels = VISUAL_LABELS;
  protected readonly version = signal<VersionSelector>('LATEST');
  protected readonly report = rxResource({
    request: () => ({ id: this.reportId(), version: this.version() }),
    loader: ({ request }) => this.api.get(request.id, request.version),
  });
  protected readonly dataset = rxResource({
    request: () => this.report.value()?.version.datasetId ?? null,
    loader: ({ request }) => (request ? this.datasetApi.get(request).pipe(catchError(() => of(null))) : of(null)),
  });

  protected readonly canEdit = computed(() => canEditReport(this.report.value()?.myRole, this.auth.roles()));
  protected readonly canAdmin = computed(() => canAdminReport(this.report.value()?.myRole, this.auth.roles()));
  protected readonly showsDraftToggle = computed(() => {
    const r = this.report.value();
    return this.canEdit() && !!r?.publishedVersionNo && r.publishedVersionNo !== r.latestVersionNo;
  });
  protected readonly visual = computed(() => {
    const v = this.report.value()?.version.visual;
    return v ?? { type: 'TABLE' as const, options: {} };
  });
  protected readonly title = computed(() => {
    const r = this.report.value();
    if (!r) return null;
    const o = normalizeOptions(r.version.visual.options);
    return o.title.show ? o.title.text || null : null;
  });
  protected readonly filterFields = computed<FilterField[]>(() =>
    (this.dataset.value()?.fields ?? [])
      .filter((f) => f.access !== 'HIDDEN')
      .map((f) => ({ name: f.name, label: f.label, dataType: f.dataType, masked: f.access === 'MASKED' })),
  );
  protected readonly savedFilters = computed(() => {
    const r = this.report.value();
    const fields = this.filterFields();
    return (r?.version.query.filters ?? []).map((f) => {
      const field = fields.find((x) => x.name === f.field);
      return describeFilter(f, field?.label ?? f.field, field?.dataType ?? 'TEXT');
    });
  });

  protected readonly filters = signal<QueryFilter[]>([]);

  /** Follow state from GET /api/follows; hidden when the feed is off or the list cannot be loaded. */
  protected readonly showFollow = FEATURES.feed !== 'off';
  private readonly follows = rxResource({
    request: () => (this.showFollow ? this.reportId() : null),
    loader: ({ request }) =>
      request ? this.feedApi.follows().pipe(map((list) => list.some((f) => f.reportId === request)), catchError(() => of(null))) : of(null),
  });
  protected readonly following = computed(() => this.follows.value() ?? false);
  protected readonly followKnown = computed(() => this.follows.value() !== null && this.follows.value() !== undefined);
  protected readonly followBusy = signal(false);

  protected readonly askContext = computed<AskContext | null>(() => {
    const r = this.report.value();
    return r ? { workspaceId: r.workspaceId, myRole: r.myRole, datasetId: r.version.datasetId, datasetName: this.dataset.value()?.name ?? null } : null;
  });
  protected readonly explainTarget = computed<ExplainTarget | null>(() => {
    const r = this.report.value();
    if (!r) return null;
    const note = this.filters().length ? 'The explanation covers the saved report, without the filters you added here.' : null;
    return { kind: 'report', reportId: r.id, title: r.version.name, note };
  });
  private readonly runs = new Subject<void>();
  protected readonly run = signal<RunState>({ result: null, error: null, running: false });

  constructor() {
    this.runs
      .pipe(
        debounceTime(300),
        switchMap(() => {
          const r = this.report.value();
          if (!r) return of<RunState>({ result: null, error: null, running: false });
          const fields = this.filterFields();
          const filters = this.filters().filter((f) => isFilterComplete(f, fields.find((x) => x.name === f.field)?.dataType ?? 'TEXT'));
          return this.api.run(r.id, { filters, version: this.version() }).pipe(
            map((result) => ({ result, error: null, running: false })),
            catchError((error) => of({ result: null, error, running: false })),
            startWith({ result: this.run().result, error: null, running: true }),
          );
        }),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((state) => this.run.set(state));

    effect(() => {
      this.report.value();
      this.filters();
      untracked(() => this.runs.next());
    });

    effect(() => {
      const r = this.report.value();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Reports', url: '/reports' },
          { label: r?.version.name ?? 'Report', url: null },
        ]),
      );
    });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && (error.isNotFound || error.isForbidden);
  }

  setVersion(value: VersionSelector): void {
    this.version.set(value);
  }

  refresh(): void {
    this.runs.next();
  }

  addFilter(name: string): void {
    const f = this.filterFields().find((x) => x.name === name);
    if (f) this.filters.update((list) => [...list, { field: f.name, operator: defaultOperator(f.dataType, f.masked), values: [] }]);
  }

  setFilter(index: number, filter: QueryFilter): void {
    this.filters.update((list) => list.map((f, i) => (i === index ? filter : f)));
  }

  removeFilter(index: number): void {
    this.filters.update((list) => list.filter((_, i) => i !== index));
  }

  /** Follows or unfollows the report (optimistic; a refusal such as the follow limit is toasted by the interceptor). */
  toggleFollow(): void {
    if (this.followBusy() || !this.followKnown()) return;
    const follow = !this.following();
    this.followBusy.set(true);
    this.follows.set(follow);
    this.feedApi.setFollow(this.reportId(), follow).subscribe({
      next: () => {
        this.followBusy.set(false);
        this.toast.success(follow ? "You'll see changes to this report in your feed." : 'Unfollowed');
      },
      error: () => {
        this.followBusy.set(false);
        this.follows.set(!follow);
      },
    });
  }

  exportCsv(): void {
    const r = this.report.value();
    const result = this.run().result;
    if (!r || !result) return;
    const csv = resultToCsv(result, normalizeOptions(r.version.visual.options));
    const url = URL.createObjectURL(new Blob(['﻿' + csv], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = csvFileName(r.version.name);
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 0);
  }

  publish(): void {
    const id = this.reportId();
    this.api.publish(id).subscribe({
      next: () => {
        this.toast.success('Latest version published.');
        this.report.reload();
      },
      error: shownByInterceptor,
    });
  }

  unpublish(): void {
    this.api.unpublish(this.reportId()).subscribe({
      next: () => {
        this.toast.success('Report unpublished. Viewers no longer see it.');
        this.report.reload();
      },
      error: shownByInterceptor,
    });
  }

  versions(): void {
    this.dialogs
      .open<boolean, ReportVersionsData>(
        ReportVersionsDialogComponent,
        { reportId: this.reportId(), canRestore: this.canEdit(), canPublish: this.canAdmin() },
        { width: '560px' },
      )
      .closed.subscribe((changed) => changed && this.report.reload());
  }

  duplicate(): void {
    const name = this.report.value()?.version.name ?? 'Report';
    this.api.duplicate(this.reportId(), `${name} (copy)`).subscribe({
      next: (id) => {
        this.toast.success('Report duplicated.');
        void this.router.navigate(['/reports', id, 'edit']);
      },
      error: shownByInterceptor,
    });
  }

  async remove(): Promise<void> {
    const name = this.report.value()?.version.name ?? 'this report';
    const ok = await this.dialogs.confirm({
      title: `Delete “${name}”?`,
      message: 'The report and all its versions are deleted. Dashboards that use it must drop it first.',
      confirmLabel: 'Delete report',
      danger: true,
    });
    if (!ok) return;
    this.api.delete(this.reportId()).subscribe({
      next: () => {
        this.toast.success(`“${name}” deleted.`);
        void this.router.navigate(['/reports']);
      },
      error: shownByInterceptor,
    });
  }
}

/** Write errors are already toasted by the HTTP error interceptor; nothing more to do here. */
function shownByInterceptor(): void {
  // handled globally
}
