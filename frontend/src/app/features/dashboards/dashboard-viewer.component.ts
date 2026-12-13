import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, numberAttribute, signal, untracked, viewChild } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ExportApi } from '@core/api/export-api.service';
import {
  Dashboard,
  DashboardFilter,
  DashboardRun,
  DashboardRunRequest,
  DashboardTile,
  DashboardTileDrill,
  Dataset,
  DrillThroughTarget,
  QueryFilter,
  TileResult,
  VersionSelector,
} from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { AiPanelService, AskContext } from '@core/ai/ai-panel.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { PointClick } from '@shared/charts/chart.component';
import { ChartPoint, PointKey, pointFilters } from '@shared/charts/chart-points';
import { DetailsDialogComponent, DetailsDialogData } from '@shared/charts/details-dialog.component';
import { DrillState, drillDown, drillPointValue, drillRequest, drillUp, drilledVisual, expandLevel, initialDrill } from '@shared/query/drill';
import { DRILL_THROUGH_PARAM, DRILL_THROUGH_VALUE, drillThroughFilters, encodeUrlFilters } from '@shared/query/drill-through';
import { DrillThroughNavService } from '@shared/query/drill-through-nav.service';
import { DrillThroughTargetsService } from '@shared/query/drill-through-targets.service';
import { datasetHierarchies } from '@shared/query/hierarchy-drill';
import { LineageLinkComponent } from '@features/graph/lineage/lineage-link.component';
import { DeliveryMenuComponent } from '@features/delivery/delivery-menu.component';
import { fileName, filterLine } from '@features/delivery/delivery-text';
import { csvFileName, resultToCsv } from '@features/reports/report-draft';
import { normalizeOptions } from '@shared/charts/visual-options';
import { SAVE_FILE } from '@shared/export/save-file';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { FilterEditorComponent } from '@shared/query/filter-editor.component';
import { Subject, catchError, map, of, switchMap, tap, timer } from 'rxjs';
import {
  DashboardFilterField,
  canAdminDashboard,
  canEditDashboard,
  fieldForFilter,
  filterFieldUnion,
  runnableFilters,
  statusLabel,
  tileDatasetIds,
  tileTitle,
  toQueryFilter,
  withQueryFilter,
} from './dashboard-common';
import { DashboardTileComponent } from './dashboard-tile.component';
import {
  TileSelection,
  clearSelection,
  filtersFromOtherTiles,
  selectPoint,
  selectedKeys,
  selectionLabel,
  toCrossFilters,
  unfilteredBy,
} from './cross-filter';
import { DatasetMetaService } from './dataset-meta.service';
import { TileFullscreenDialogComponent } from './dialogs/tile-fullscreen-dialog.component';
import { VersionsDialogComponent, VersionsDialogData } from './dialogs/versions-dialog.component';
import { stackOrder } from './grid-layout';
import { layoutPages, pageOf } from './dashboard-pages';
import { PageTabsComponent } from './page-tabs.component';
import { ShareButtonComponent } from '@features/share/share-button.component';

/** Debounce between a filter change and the re-run. */
export const FILTER_DEBOUNCE_MS = 400;

interface RunRequest {
  id: number;
  request: DashboardRunRequest;
  delay: number;
}

interface SelectionChip {
  tileId: string;
  label: string;
  tileTitle: string;
}

/** What "Back" from a drill-through restores. */
interface ViewerState {
  filters: DashboardFilter[];
  selections: TileSelection[];
  drills: Record<string, DrillState>;
}

interface FilterView {
  filter: DashboardFilter;
  field: DashboardFilterField;
  query: QueryFilter;
  datasetId: number | null;
}

/**
 * Dashboard viewer: runs every report tile at once (POST /api/dashboards/{id}/run) with the filter bar's values,
 * renders the 12-column grid (stacked on narrow screens), and offers publish / versions / duplicate / delete to
 * those allowed. Contributors can switch between the published version and the latest draft.
 *
 * Interactions (not saved): clicking a data point cross-filters the other tiles (a chip per selection; Esc clears
 * all), tiles with a date hierarchy drill down and up per tile, and "Show details" lists the rows behind a point.
 * All of it goes through the same run request (`crossFilters`, `drills`), so security applies as for any run.
 *
 * Pages show as tabs (`?page=` in the URL); only the page shown runs (`pageId`), dashboard filters apply to every
 * page, cross-filters and drills stay on their page. "Drill through → <report>" opens a target report with the
 * clicked values; "Back" there returns here with the filters, selections and drills as they were.
 */
@Component({
  selector: 'eb-dashboard-viewer',
  imports: [
    ShareButtonComponent,
    RouterLink,
    LineageLinkComponent,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    FilterEditorComponent,
    DashboardTileComponent,
    PageTabsComponent,
    AiSlotComponent,
    DeliveryMenuComponent,
    AgoPipe,
    DateTimePipe,
  ],
  providers: [DatasetMetaService, DrillThroughTargetsService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:keydown.escape)': 'onEscape($event)' },
  templateUrl: './dashboard-viewer.component.html',
  styleUrl: './dashboard-viewer.component.scss',
})
export class DashboardViewerComponent {
  private readonly api = inject(DashboardApi);
  private readonly auth = inject(AuthService);
  private readonly meta = inject(DatasetMetaService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly exports = inject(ExportApi);
  private readonly saveFile = inject(SAVE_FILE);
  /** The tiles grid, pictured by PDF and PNG exports. */
  private readonly grid = viewChild<ElementRef<HTMLElement>>('grid');
  protected readonly exportTarget = computed(() => this.grid()?.nativeElement ?? null);
  private readonly drillThroughNav = inject(DrillThroughNavService);
  private readonly drillThroughTargets = inject(DrillThroughTargetsService);

  readonly dashboardId = input.required<number, unknown>({ transform: numberAttribute });
  /** The page shown (query parameter); the first page when absent or unknown. */
  readonly page = input<string | undefined>();

  protected readonly mode = signal<VersionSelector>('LATEST');
  protected readonly dashboard = rxResource({
    request: () => ({ id: this.dashboardId(), version: this.mode() }),
    loader: ({ request }) => this.api.get(request.id, request.version),
  });
  private readonly platformAdmin = computed(() => this.auth.hasAnyRole(['PLATFORM_ADMIN']));
  protected readonly canEdit = computed(() => {
    const d = this.dashboard.value();
    return !!d && canEditDashboard(d.myRole, this.platformAdmin());
  });
  protected readonly canAdmin = computed(() => {
    const d = this.dashboard.value();
    return !!d && canAdminDashboard(d.myRole, this.platformAdmin());
  });
  /** Contributors may look at the published version or the latest draft when they differ. */
  protected readonly showVersionToggle = computed(() => {
    const d = this.dashboard.value();
    return this.canEdit() && !!d && d.publishedVersionNo !== null && d.publishedVersionNo !== d.latestVersionNo;
  });
  protected readonly status = statusLabel;

  protected readonly datasets = signal<Dataset[]>([]);
  protected readonly fieldUnion = computed(() => filterFieldUnion(this.datasets()));
  protected readonly filters = signal<DashboardFilter[]>([]);
  protected readonly filterViews = computed<FilterView[]>(() =>
    this.filters().map((filter) => {
      const found = fieldForFilter(filter, this.fieldUnion());
      const field: DashboardFilterField = found ?? { name: filter.field, label: filter.label || filter.field, dataType: 'TEXT', masked: false, datasetId: -1 };
      return { filter, field, query: toQueryFilter(filter), datasetId: found ? found.datasetId : null };
    }),
  );

  protected readonly run = signal<DashboardRun | null>(null);
  protected readonly running = signal(false);
  protected readonly runError = signal<unknown>(null);
  protected readonly refreshingTile = signal<string | null>(null);
  /** A tile whose result cannot change with the pending run (the source of a new selection): no loading state. */
  protected readonly steadyTile = signal<string | null>(null);
  protected readonly results = computed(() => new Map((this.run()?.tiles ?? []).map((t) => [t.tileId, t])));
  protected readonly pages = computed(() => layoutPages(this.dashboard.value()?.version.layout));
  protected readonly currentPage = computed(() => pageOf(this.pages(), this.page()));
  protected readonly tiles = computed(() => stackOrder(this.currentPage().tiles));
  protected readonly reportsById = computed(() => new Map((this.dashboard.value()?.reports ?? []).map((r) => [r.reportId, r])));
  protected readonly busy = signal<string | null>(null);

  private readonly aiPanel = inject(AiPanelService);
  protected readonly canExplain = inject(AiStatusService).canExplain;
  protected readonly askContext = computed<AskContext | null>(() => {
    const d = this.dashboard.value();
    return d ? { workspaceId: d.workspaceId, myRole: d.myRole } : null;
  });

  /** Cross-filter selections, one per source tile. */
  protected readonly selections = signal<TileSelection[]>([]);
  /** Drill states of the tiles that were drilled (the others are at their report's own level). */
  protected readonly drills = signal<Record<string, DrillState>>({});
  /** Each tile's date hierarchy at the report's own level (null: its visual cannot drill). */
  private readonly drillBase = computed(() => {
    const reports = this.reportsById();
    const hierarchies = new Map(this.datasets().map((ds) => [ds.id, datasetHierarchies(ds)] as const));
    return new Map(this.tiles().map((t) => {
      const r = reports.get(t.reportId ?? -1);
      return [t.id, r?.available && r.visual ? initialDrill(r.visual.type, r.query, hierarchies.get(r.datasetId ?? -1) ?? []) : null] as const;
    }));
  });
  protected readonly selectedByTile = computed(() => {
    const list = this.selections();
    return new Map<string, PointKey[]>(this.tiles().map((t) => [t.id, selectedKeys(list, t.id)]));
  });
  protected readonly chips = computed<SelectionChip[]>(() => {
    const byId = new Map(this.tiles().map((t) => [t.id, t]));
    return this.selections().map((s) => {
      const tile = byId.get(s.tileId);
      return { tileId: s.tileId, label: selectionLabel(s), tileTitle: tile ? this.title(tile) : s.tileId };
    });
  });
  /** Visible field names per dataset, to tell which tiles a selection cannot reach. */
  private readonly fieldsByDataset = computed(
    () => new Map(this.datasets().map((ds) => [ds.id, new Set(ds.fields.filter((f) => f.access !== 'HIDDEN').map((f) => f.name))])),
  );
  protected readonly hints = computed(() => {
    const list = this.selections();
    const reports = this.reportsById();
    const fields = this.fieldsByDataset();
    return new Map(
      this.tiles().map((t) => {
        const datasetId = reports.get(t.reportId ?? -1)?.datasetId;
        const missing = unfilteredBy(list, t.id, datasetId != null ? (fields.get(datasetId) ?? null) : null);
        return [t.id, missing.length ? `Not filtered by ${missing.join('; ')}` : null] as const;
      }),
    );
  });

  /** The filters and selections in effect, in words (the header of PDF and PNG exports). */
  protected readonly filterLines = computed(() => [
    ...this.filterViews()
      .filter((v) => v.query.values.length || v.query.operator === 'IS_NULL' || v.query.operator === 'IS_NOT_NULL')
      .map((v) => filterLine(v.field.label || v.filter.field, v.query.operator, v.query.values, v.field.dataType)),
    ...this.chips().map((c) => `Selection on ${c.tileTitle}: ${c.label}`),
  ]);

  /** What an Excel export of the whole dashboard sends: the same request as the run on screen. */
  protected readonly exportRequest = computed(() => this.currentRequest());

  private readonly runs = new Subject<RunRequest>();

  constructor() {
    inject(DestroyRef).onDestroy(() => this.aiPanel.release(this));
    this.runs
      .pipe(
        switchMap((req) =>
          timer(req.delay).pipe(
            tap(() => this.running.set(true)),
            switchMap(() =>
              this.api.run(req.id, req.request).pipe(
                map((run) => ({ run, error: null as unknown })),
                catchError((error: unknown) => of({ run: null, error })),
              ),
            ),
          ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe(({ run, error }) => {
        this.running.set(false);
        this.refreshingTile.set(null);
        this.steadyTile.set(null);
        this.runError.set(error);
        if (run) this.run.set(run);
      });

    effect(() => {
      const d = this.dashboard.value();
      untracked(() => {
        if (!d) return;
        this.breadcrumbs.set([
          { label: 'Dashboards', url: '/dashboards' },
          { label: d.version.name, url: null },
        ]);
        const restored = this.drillThroughNav.restore<ViewerState>(`dashboard:${d.id}`);
        this.filters.set(restored?.filters ?? d.version.filters.map((f) => ({ ...f, values: [...f.values] })));
        this.selections.set(restored?.selections ?? []);
        this.drills.set(restored?.drills ?? {});
        this.meta.load(tileDatasetIds(d.reports)).subscribe((list) => this.datasets.set(list));
        this.execute(0);
      });
    });

    // Another page: its own selections and drills start empty (the dashboard filters stay) and only it runs.
    let shownPage: string | null = null;
    effect(() => {
      const id = this.currentPage().id;
      untracked(() => {
        const changed = shownPage !== null && shownPage !== id;
        shownPage = id;
        if (!changed || !this.dashboard.value()) return;
        this.selections.set([]);
        this.drills.set({});
        this.run.set(null);
        this.execute(0);
      });
    });

    effect(() => {
      const d = this.dashboard.value();
      const ids = this.tiles().flatMap((t) => (t.reportId !== null && t.type === 'REPORT' ? [t.reportId] : []));
      untracked(() => d && this.drillThroughTargets.load(ids, d.id, this.runVersion()));
    });
  }

  private runVersion(): VersionSelector {
    return this.canEdit() ? this.mode() : 'PUBLISHED';
  }

  private execute(delay: number): void {
    const d = this.dashboard.value();
    if (!d) return;
    this.runs.next({ id: d.id, request: this.currentRequest(), delay });
  }

  /** The run request for what is on screen: filters, selections and drills (exports use it too). */
  protected currentRequest(): DashboardRunRequest {
    const request: DashboardRunRequest = { filters: runnableFilters(this.filters(), this.fieldUnion()), version: this.runVersion(), pageId: this.currentPage().id };
    const crossFilters = toCrossFilters(this.selections());
    if (crossFilters.length) request.crossFilters = crossFilters;
    const drills = Object.entries(this.drills())
      .map(([tileId, state]) => {
        const r = drillRequest(state);
        return r ? ({ tileId, ...r } satisfies DashboardTileDrill) : null;
      })
      .filter((x): x is DashboardTileDrill => x !== null);
    if (drills.length) request.drills = drills;
    return request;
  }

  /** A tile's data: CSV of the rows on screen, or Excel from the server with the same filters and selections. */
  exportTile(tile: DashboardTile, format: 'CSV' | 'XLSX'): void {
    const d = this.dashboard.value();
    if (!d) return;
    const title = this.title(tile);
    if (format === 'CSV') {
      const result = this.result(tile)?.result;
      if (!result) return;
      const options = normalizeOptions(this.reportsById().get(tile.reportId ?? -1)?.visual?.options);
      this.saveFile(new Blob(['\ufeff' + resultToCsv(result, options)], { type: 'text/csv;charset=utf-8' }), csvFileName(title));
      return;
    }
    this.exports.dashboardXlsx(d.id, { ...this.currentRequest(), tileId: tile.id }).subscribe({
      next: (file) => {
        this.saveFile(file.blob, file.fileName || fileName(title, 'xlsx'));
        this.toast.success('Excel file downloaded.');
      },
      error: () => undefined, // the HTTP interceptor shows the error
    });
  }

  /** The tile's date hierarchy as shown (drilled, or at its report's own level). */
  protected drillOf(tile: DashboardTile): DrillState | null {
    return this.drills()[tile.id] ?? this.drillBase().get(tile.id) ?? null;
  }

  protected loadingOf(tile: DashboardTile): boolean {
    return this.running() && (this.refreshingTile() === null || this.refreshingTile() === tile.id) && this.steadyTile() !== tile.id;
  }

  // ---- cross-filtering ----------------------------------------------------------------------------------------

  /** A click on a data point of `tile`: select it (Ctrl/Cmd adds), filtering every other tile. */
  select(tile: DashboardTile, click: PointClick): void {
    this.selections.update((list) => selectPoint(list, tile.id, click.point, click.additive));
    this.steadyTile.set(tile.id);
    this.execute(0);
  }

  clearSelection(tileId: string): void {
    if (!this.selections().some((s) => s.tileId === tileId)) return;
    this.selections.update((list) => clearSelection(list, tileId));
    this.execute(0);
  }

  clearSelections(): void {
    if (!this.selections().length) return;
    this.selections.set([]);
    this.execute(0);
  }

  /** Esc clears every selection, unless it belongs to a dialog, menu or field that handles it. */
  protected onEscape(event: Event): void {
    if (!this.selections().length || event.defaultPrevented) return;
    const target = event.target as HTMLElement | null;
    if (target?.closest?.('.cdk-overlay-container, .point-menu, input, select, textarea')) return;
    this.clearSelections();
  }

  // ---- drill --------------------------------------------------------------------------------------------------

  drillDown(tile: DashboardTile, point: ChartPoint): void {
    const state = this.drillOf(tile);
    if (!state) return;
    const value = drillPointValue(state, point);
    const next = value === null ? null : drillDown(state, value);
    if (next) this.setDrill(tile, next);
  }

  expand(tile: DashboardTile): void {
    const state = this.drillOf(tile);
    const next = state ? expandLevel(state) : null;
    if (next) this.setDrill(tile, next);
  }

  drillUp(tile: DashboardTile): void {
    const state = this.drillOf(tile);
    if (state && state.levels.length > 1) this.setDrill(tile, drillUp(state));
  }

  /** A tile's level changed: its result columns change too, so its own selection is dropped. */
  private setDrill(tile: DashboardTile, state: DrillState): void {
    this.drills.update((all) => ({ ...all, [tile.id]: state }));
    this.selections.update((list) => clearSelection(list, tile.id));
    this.refreshingTile.set(tile.id);
    this.execute(0);
  }

  // ---- details ------------------------------------------------------------------------------------------------

  /** Every filter that shapes the tile: the dashboard's (for its dataset), other tiles' selections, its drill. */
  private tileFilters(tile: DashboardTile, datasetId: number): QueryFilter[] {
    const dashboardFilters = runnableFilters(this.filters(), this.fieldUnion())
      .filter((f) => (f.values.length > 0 || f.operator === 'IS_NULL' || f.operator === 'IS_NOT_NULL') && (!f.appliesTo?.length || f.appliesTo.includes(datasetId)))
      .map(toQueryFilter);
    return [...dashboardFilters, ...filtersFromOtherTiles(this.selections(), tile.id), ...(drillRequest(this.drillOf(tile))?.filters ?? [])];
  }

  /** "Show details": the rows behind a point, with every filter that shapes the tile (dashboard, other tiles, drill). */
  details(tile: DashboardTile, point: ChartPoint): void {
    const report = this.reportsById().get(tile.reportId ?? -1);
    if (!report?.datasetId || tile.reportId === null) return;
    const filters: QueryFilter[] = [...this.tileFilters(tile, report.datasetId), ...pointFilters(point.values)];
    const data: DetailsDialogData = { title: this.title(tile), pointLabel: point.label, reportId: tile.reportId, version: this.runVersion(), filters };
    this.dialogs.open(DetailsDialogComponent, data, { width: '1000px', maxWidth: '94vw' });
  }

  // ---- pages and drill-through ---------------------------------------------------------------------------------

  /** Shows another page (kept in the URL, without a history entry per tab). */
  selectPage(id: string): void {
    if (id === this.currentPage().id) return;
    void this.router.navigate([], { queryParams: { page: id }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  protected targetsOf(tile: DashboardTile): readonly DrillThroughTarget[] {
    return this.drillThroughTargets.of(tile.reportId, this.dashboard.value()?.id ?? null, this.runVersion());
  }

  /** Opens the target report filtered to the clicked point (plus this tile's filters when it keeps them). */
  drillThrough(tile: DashboardTile, event: { target: DrillThroughTarget; point: ChartPoint }): void {
    const d = this.dashboard.value();
    const report = this.reportsById().get(tile.reportId ?? -1);
    if (!d || !report?.datasetId) return;
    const filters = drillThroughFilters(event.target, event.point, this.tileFilters(tile, report.datasetId));
    const state: ViewerState = { filters: this.filters(), selections: this.selections(), drills: this.drills() };
    this.drillThroughNav.push({ key: `dashboard:${d.id}`, url: this.router.url, label: d.version.name, state });
    void this.router.navigate(['/reports', event.target.reportId], {
      queryParams: { filters: encodeUrlFilters(filters), [DRILL_THROUGH_PARAM]: DRILL_THROUGH_VALUE },
    });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }

  protected title(tile: DashboardTile): string {
    return tileTitle(tile, this.reportsById().get(tile.reportId ?? -1));
  }

  protected result(tile: DashboardTile): TileResult | null {
    return this.results().get(tile.id) ?? null;
  }

  setMode(mode: VersionSelector): void {
    this.mode.set(mode);
  }

  /** A filter editor changed: keep the value, re-run after a pause. */
  changeFilter(id: string, query: QueryFilter): void {
    this.filters.update((list) => list.map((f) => (f.id === id ? withQueryFilter(f, query) : f)));
    this.execute(FILTER_DEBOUNCE_MS);
  }

  clearFilter(id: string): void {
    this.filters.update((list) => list.map((f) => (f.id === id ? { ...f, values: [] } : f)));
    this.execute(0);
  }

  resetFilters(): void {
    const d = this.dashboard.value();
    if (!d) return;
    this.filters.set(d.version.filters.map((f) => ({ ...f, values: [...f.values] })));
    this.execute(0);
  }

  refreshTile(tile: DashboardTile): void {
    this.refreshingTile.set(tile.id);
    this.execute(0);
  }

  refreshAll(): void {
    this.execute(0);
  }

  /** Opens the AI side panel with insights about one tile's report (dashboard filters are not applied). */
  explain(tile: DashboardTile): void {
    if (tile.reportId === null) return;
    const filtered = this.filters().some((f) => f.values.length) || this.selections().length > 0 || !!drillRequest(this.drillOf(tile));
    const note = filtered ? 'The explanation covers the saved report, without the dashboard filters, selections or drill.' : null;
    this.aiPanel.openExplain({ kind: 'report', reportId: tile.reportId, title: this.title(tile), note }, this);
  }

  fullscreen(tile: DashboardTile): void {
    const report = this.reportsById().get(tile.reportId ?? -1);
    if (!report?.visual) return;
    this.dialogs.open(
      TileFullscreenDialogComponent,
      { title: this.title(tile), visual: drilledVisual(report.visual, this.drillOf(tile)), result: this.result(tile)?.result ?? null },
      { width: '92vw', maxWidth: '1600px', autoFocus: 'dialog' },
    );
  }

  publish(d: Dashboard): void {
    this.act('publish', this.api.publish(d.id), 'Dashboard published.');
  }

  unpublish(d: Dashboard): void {
    this.act('unpublish', this.api.unpublish(d.id), 'Dashboard unpublished. Viewers no longer see it.');
  }

  versions(d: Dashboard): void {
    const data: VersionsDialogData = { dashboardId: d.id, canRestore: this.canEdit() };
    this.dialogs.open<boolean>(VersionsDialogComponent, data, { width: '560px' }).closed.subscribe((restored) => {
      if (restored) {
        this.mode.set('LATEST');
        this.dashboard.reload();
      }
    });
  }

  duplicate(d: Dashboard): void {
    this.busy.set('duplicate');
    this.api.duplicate(d.id, `${d.version.name} (copy)`).subscribe({
      next: (id) => {
        this.busy.set(null);
        this.toast.success('Dashboard duplicated.');
        void this.router.navigate(['/dashboards', id]);
      },
      error: () => this.busy.set(null),
    });
  }

  async remove(d: Dashboard): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${d.version.name}”?`,
      message: 'The dashboard and all its versions are deleted for everyone. Its reports are kept.',
      confirmLabel: 'Delete dashboard',
      danger: true,
    });
    if (!ok) return;
    this.busy.set('delete');
    this.api.delete(d.id).subscribe({
      next: () => {
        this.toast.success(`“${d.version.name}” deleted.`);
        void this.router.navigate(['/dashboards']);
      },
      error: () => this.busy.set(null),
    });
  }

  private act(kind: string, call: ReturnType<DashboardApi['publish']>, message: string): void {
    this.busy.set(kind);
    call.subscribe({
      next: () => {
        this.busy.set(null);
        this.toast.success(message);
        this.dashboard.reload();
      },
      error: () => this.busy.set(null),
    });
  }
}
