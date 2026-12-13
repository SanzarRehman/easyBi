import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, numberAttribute, signal, untracked, viewChild } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { FeedApi } from '@core/api/feed-api.service';
import { DrillThroughTarget, QueryFilter, QueryResult, ReportRunRequest, VersionSelector } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { AskContext, ExplainTarget } from '@core/ai/ai-panel.service';
import { ApiError } from '@core/http/api-error';
import { FEATURES } from '@core/features';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { LineageLinkComponent } from '@features/graph/lineage/lineage-link.component';
import { ChartComponent, PointClick, PointMenuChoice, PointMenuItem } from '@shared/charts/chart.component';
import { ChartPoint, filterablePoint, pointFilters } from '@shared/charts/chart-points';
import { DetailsDialogComponent, DetailsDialogData } from '@shared/charts/details-dialog.component';
import { PointsDialogComponent, PointsDialogData } from '@shared/charts/points-dialog.component';
import {
  DrillState,
  canDrillDown,
  canDrillUp,
  drillDown,
  drillPointValue,
  drillRequest,
  drillTrail,
  drillUp,
  drilledVisual,
  expandLevel,
  initialDrill,
  isHierarchyDrill,
  reportDrill,
} from '@shared/query/drill';
import {
  DRILL_THROUGH_PARAM,
  DRILL_THROUGH_VALUE,
  drillThroughFilters,
  drillThroughItems,
  encodeUrlFilters,
  parseUrlFilters,
  targetOfChoice,
} from '@shared/query/drill-through';
import { DrillThroughNavService } from '@shared/query/drill-through-nav.service';
import { DrillThroughTargetsService } from '@shared/query/drill-through-targets.service';
import { datasetHierarchies } from '@shared/query/hierarchy-drill';
import { VISUAL_LABELS, normalizeOptions } from '@shared/charts/visual-options';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { FilterEditorComponent, FilterField } from '@shared/query/filter-editor.component';
import { defaultOperator, describeFilter, isFilterComplete } from '@shared/query/filter-rules';
import { DeliveryMenuComponent } from '@features/delivery/delivery-menu.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { Subject, catchError, debounceTime, map, of, startWith, switchMap } from 'rxjs';
import { ReportVersionsData, ReportVersionsDialogComponent } from './dialogs/versions-dialog.component';
import { canAdminReport, canEditReport, csvFileName, resultToCsv } from './report-draft';
import { ResultNotesComponent } from './result-notes.component';
import { ShareButtonComponent } from '@features/share/share-button.component';

interface RunState {
  result: QueryResult | null;
  error: unknown;
  running: boolean;
}

/**
 * Report viewer: the published version (contributors can switch to the latest draft), with extra filters the
 * viewer adds on top of the report's own (AND-ed by POST /api/reports/{id}/run). Exports the current result
 * to CSV in the browser. A visual grouped by a date with a time grain drills down and up (toolbar, drill mode, or a
 * point's menu), and so does a dimension that is a level of a dataset hierarchy; any point's menu offers "Show
 * details" (the rows behind it) and "Drill through → <report>" for the targets of this report.
 *
 * Opened by a drill-through (`?filters=` JSON, `?from=drillthrough`), the URL's filters become the viewer's filters
 * (well-formed ones on fields of this report's dataset; the server checks them like any filter) and "Back" returns
 * to the source with its state.
 */
@Component({
  selector: 'eb-report-viewer',
  imports: [
    ShareButtonComponent,
    RouterLink,
    LineageLinkComponent,
    IconComponent,
    ChartComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    FilterEditorComponent,
    AiSlotComponent,
    DeliveryMenuComponent,
    ResultNotesComponent,
    AgoPipe,
    DateTimePipe,
  ],
  providers: [DrillThroughTargetsService],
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
  private readonly drillThroughNav = inject(DrillThroughNavService);
  private readonly drillThroughTargets = inject(DrillThroughTargetsService);

  readonly reportId = input.required<number, unknown>({ transform: numberAttribute });
  /** Filters handed over by a drill-through (query parameter `filters`, JSON). */
  readonly urlFilters = input<string | undefined>(undefined, { alias: 'filters' });
  /** `drillthrough` when opened by a drill-through (query parameter `from`). */
  readonly arrivedBy = input<string | undefined>(undefined, { alias: 'from' });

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
  /** Why some drill-through filters were not applied. */
  protected readonly urlNote = signal<string | null>(null);
  private appliedUrl: string | null = null;
  /** The view to go back to after a drill-through. */
  protected readonly origin = computed(() => (this.arrivedBy() === DRILL_THROUGH_VALUE ? this.drillThroughNav.origin() : null));
  protected readonly targets = computed<readonly DrillThroughTarget[]>(() =>
    this.report.value() ? this.drillThroughTargets.of(this.reportId(), null, this.version()) : [],
  );

  /** The date hierarchy at the report's own level (null: the visual cannot drill). */
  private readonly drillBase = computed(() => {
    const r = this.report.value();
    return r ? initialDrill(r.version.visual.type, r.version.query, datasetHierarchies(this.dataset.value())) : null;
  });
  private readonly drillState = signal<DrillState | null>(null);
  /** The level shown: drilled, or the report's own. */
  protected readonly drill = computed(() => this.drillState() ?? this.drillBase());
  protected readonly drillMode = signal(false);
  protected readonly canUp = computed(() => canDrillUp(this.drill()));
  protected readonly canDown = computed(() => canDrillDown(this.drill()));
  protected readonly trail = computed(() => drillTrail(this.drill()));
  protected readonly trailIcon = computed(() => (isHierarchyDrill(this.drill()) ? 'layers' : 'calendar'));
  protected readonly chartVisual = computed(() => drilledVisual(this.visual(), this.drill()));
  protected readonly hasPoints = computed(() => this.visual().type !== 'KPI' && this.visual().type !== 'GAUGE' && !!this.run().result?.rows.length);
  /** The actions for one point: drill down into it, show the rows behind it. */
  protected readonly menuFor = (p: ChartPoint): PointMenuItem[] => {
    const items: PointMenuItem[] = [];
    if (this.drillValue(p) !== null) items.push({ id: 'drill', label: 'Drill down', icon: 'arrow-down' });
    if (filterablePoint(p, this.report.value()?.version.query)) items.push({ id: 'details', label: 'Show details', icon: 'table' });
    items.push(...drillThroughItems(this.targets(), p));
    return items;
  };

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
  /** The run request for what is on screen (the added filters and the drill); the Excel export sends the same. */
  protected readonly runRequest = computed<ReportRunRequest>(() => {
    const fields = this.filterFields();
    const filters = this.filters().filter((f) => isFilterComplete(f, fields.find((x) => x.name === f.field)?.dataType ?? 'TEXT'));
    const request: ReportRunRequest = { filters, version: this.version() };
    const drill = drillRequest(this.drill());
    if (drill) {
      request.filters = [...filters, ...drill.filters];
      request.drill = reportDrill(drill);
    }
    return request;
  });
  /** The visual card, pictured by PDF and PNG exports. */
  private readonly visualCard = viewChild<ElementRef<HTMLElement>>('visualCard');
  protected readonly exportTarget = computed(() => this.visualCard()?.nativeElement ?? null);
  /** The saved filters, the added ones and the drill, in words (the header of PDF and PNG exports). */
  protected readonly exportFilters = computed(() => {
    const fields = this.filterFields();
    const added = (this.runRequest().filters ?? []).map((f) => {
      const field = fields.find((x) => x.name === f.field);
      return describeFilter(f, field?.label ?? f.field, field?.dataType ?? 'TEXT');
    });
    return [...this.savedFilters(), ...added];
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
          return this.api.run(r.id, this.runRequest()).pipe(
            map((result) => ({ result, error: null, running: false })),
            catchError((error) => of({ result: null, error, running: false })),
            startWith({ result: this.run().result, error: null, running: true }),
          );
        }),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((state) => this.run.set(state));

    effect(() => {
      const r = this.report.value();
      untracked(() => {
        const restored = r ? this.drillThroughNav.restore<{ drill: DrillState | null }>(`report:${r.id}`) : null;
        this.drillState.set(restored?.drill ?? null);
        if (r) this.drillThroughTargets.load([r.id], null, this.version());
      });
    });

    // Another report in the same viewer (drill-through, Back): the filters added here belong to the previous one.
    effect(() => {
      this.reportId();
      untracked(() => {
        this.filters.set([]);
        this.urlNote.set(null);
      });
    });

    // Drill-through filters from the URL, once this report's dataset tells which fields it may filter on.
    effect(() => {
      const text = this.urlFilters();
      const r = this.report.value();
      const dataset = this.dataset.value();
      untracked(() => {
        if (!r || r.id !== this.reportId() || dataset === undefined || (dataset && dataset.id !== r.version.datasetId)) return;
        const key = `${r.id}:${text ?? ''}`;
        if (key === this.appliedUrl) return;
        this.appliedUrl = key;
        if (!text) return;
        const usable = new Set(this.filterFields().map((f) => f.name));
        const parsed = parseUrlFilters(text);
        const kept = parsed.filter((f) => usable.has(f.field));
        this.filters.set(kept);
        const dropped = parsed.length - kept.length;
        this.urlNote.set(dropped ? `${dropped === 1 ? 'One filter' : dropped + ' filters'} from the previous view did not apply: this report's data has no such field.` : null);
      });
    });

    effect(() => {
      this.report.value();
      this.filters();
      this.drill();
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

  // ---- drill and details ----------------------------------------------------------------------------------------

  protected onPointClick(click: PointClick): void {
    if (this.drillMode()) this.drillInto(click.point);
  }

  protected onPointMenu(choice: PointMenuChoice): void {
    if (choice.action === 'drill') this.drillInto(choice.point);
    else if (choice.action === 'details') this.details(choice.point);
    else {
      const target = targetOfChoice(this.targets(), choice.action);
      if (target) this.drillThrough(target, choice.point);
    }
  }

  /** Opens a target report filtered to the point (plus the filters here when the target keeps them). */
  drillThrough(target: DrillThroughTarget, point: ChartPoint): void {
    const r = this.report.value();
    if (!r) return;
    const fields = this.filterFields();
    const extra = this.filters().filter((f) => isFilterComplete(f, fields.find((x) => x.name === f.field)?.dataType ?? 'TEXT'));
    const filters = drillThroughFilters(target, point, [...extra, ...(drillRequest(this.drill())?.filters ?? [])]);
    this.drillThroughNav.push({ key: `report:${r.id}`, url: this.router.url, label: r.version.name, state: { drill: this.drillState() } });
    void this.router.navigate(['/reports', target.reportId], {
      queryParams: { filters: encodeUrlFilters(filters), [DRILL_THROUGH_PARAM]: DRILL_THROUGH_VALUE },
    });
  }

  /** "Back": to the view the drill-through started from, as it was. */
  goBack(): void {
    const origin = this.drillThroughNav.back();
    if (origin) void this.router.navigateByUrl(origin.url);
  }

  drillInto(point: ChartPoint): void {
    const state = this.drill();
    const value = this.drillValue(point);
    const next = state && value !== null ? drillDown(state, value) : null;
    if (next) this.drillState.set(next);
  }

  expandDrill(): void {
    const state = this.drill();
    const next = state ? expandLevel(state) : null;
    if (next) this.drillState.set(next);
  }

  drillBack(): void {
    const state = this.drill();
    if (state && state.levels.length > 1) this.drillState.set(drillUp(state));
  }

  toggleDrillMode(): void {
    this.drillMode.update((on) => !on);
  }

  /** "Show details": the rows behind a point, with the filters added here and the drilled period. */
  details(point: ChartPoint): void {
    const r = this.report.value();
    const usable = filterablePoint(point, r?.version.query);
    if (!r || !usable) return;
    const fields = this.filterFields();
    const extra = this.filters().filter((f) => isFilterComplete(f, fields.find((x) => x.name === f.field)?.dataType ?? 'TEXT'));
    const data: DetailsDialogData = {
      title: r.version.name,
      pointLabel: usable.label,
      reportId: r.id,
      version: this.version(),
      filters: [...extra, ...(drillRequest(this.drill())?.filters ?? []), ...pointFilters(usable.values)],
    };
    this.dialogs.open(DetailsDialogComponent, data, { width: '1000px', maxWidth: '94vw' });
  }

  /** The keyboard way to the point actions: the result as a table whose values open the point menu. */
  openPoints(): void {
    const r = this.report.value();
    const result = this.run().result;
    if (!r || !result) return;
    const data: PointsDialogData = { title: r.version.name, result, items: this.menuFor };
    this.dialogs
      .open<PointMenuChoice, PointsDialogData>(PointsDialogComponent, data, { width: '760px', maxWidth: '94vw' })
      .closed.subscribe((choice) => choice && this.onPointMenu(choice));
  }

  /** The point's value of the drilled column the visual can drill into, or null. */
  private drillValue(p: ChartPoint): string | number | boolean | null {
    return drillPointValue(this.drill(), p);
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
