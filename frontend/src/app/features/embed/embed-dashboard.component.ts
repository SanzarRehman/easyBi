import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DashboardFilter, DashboardRun, DashboardRunRequest, DashboardTile, DashboardTileDrill, QueryFilter, TileResult } from '@core/api/models';
import { ShareApi } from '@core/api/share-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PointClick } from '@shared/charts/chart.component';
import { ChartPoint } from '@shared/charts/chart-points';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { FilterEditorComponent } from '@shared/query/filter-editor.component';
import { DrillState, drillDown, drillPointValue, drillRequest, drillUp, drilledVisual, expandLevel, initialDrill } from '@shared/query/drill';
import { DashboardFilterField, fieldForFilter, runnableFilters, tileDatasetIds, tileTitle, toQueryFilter, withQueryFilter } from '@features/dashboards/dashboard-common';
import { DashboardTileComponent } from '@features/dashboards/dashboard-tile.component';
import { TileSelection, clearSelection, selectPoint, selectedKeys, selectionLabel, toCrossFilters } from '@features/dashboards/cross-filter';
import { DatasetMetaService } from '@features/dashboards/dataset-meta.service';
import { TileFullscreenDialogComponent } from '@features/dashboards/dialogs/tile-fullscreen-dialog.component';
import { stackOrder } from '@features/dashboards/grid-layout';
import { pageOf } from '@features/dashboards/dashboard-pages';
import { PageTabsComponent } from '@features/dashboards/page-tabs.component';
import { Observable, Subject, catchError, map, of, switchMap, tap, timer } from 'rxjs';
import { EmbedBrowser } from './embed-browser';
import { EmbedSignInComponent } from './embed-sign-in.component';
import { EmbedView, appUrl, fromDashboard, fromPublicDashboard } from './embed-view';

export const EMBED_FILTER_DEBOUNCE_MS = 400;

interface FilterView {
  filter: DashboardFilter;
  field: DashboardFilterField;
  query: QueryFilter;
  datasetId: number | null;
}

/**
 * A dashboard inside another site (`/embed/dashboards/:id`, no rail or header), always the published version.
 * SECURE (no token): the viewer signs in and sees their own data through the usual APIs. PUBLIC (`?token=`): anonymous,
 * through the token endpoints, with the token's creator's data access. Filters, cross-filters and drill work in both;
 * there are no links into the app, no "Show details" and no drill-through. Pages show as tabs (`?page=` opens one).
 */
@Component({
  selector: 'eb-embed-dashboard',
  imports: [IconComponent, EmptyStateComponent, SkeletonComponent, FilterEditorComponent, DashboardTileComponent, EmbedSignInComponent, PageTabsComponent],
  providers: [DatasetMetaService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(document:keydown.escape)': 'clearSelections()' },
  templateUrl: './embed-dashboard.component.html',
  styleUrls: ['../dashboards/dashboard-viewer.component.scss', './embed.scss'],
})
export class EmbedDashboardComponent {
  private readonly dashboards = inject(DashboardApi);
  private readonly shares = inject(ShareApi);
  private readonly meta = inject(DatasetMetaService);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);

  readonly dashboardId = input.required<number, unknown>({ transform: numberAttribute });
  /** A public embed token (query parameter); none for a SECURE embed. */
  readonly token = input<string | undefined>();
  /** The page to open first (query parameter); the first page when absent or unknown. */
  readonly page = input<string | undefined>();

  protected readonly needsSignIn = computed(() => !this.token() && !this.auth.isAuthenticated());
  protected readonly signInBlocked = inject(EmbedBrowser).consumeSignInAttempt() && !this.auth.isAuthenticated();
  protected readonly openUrl = computed(() => appUrl('dashboards', this.dashboardId()));

  protected readonly view = rxResource({
    request: () => (this.needsSignIn() ? null : { id: this.dashboardId(), token: this.token() ?? null }),
    loader: ({ request }) => (request ? this.load(request.id, request.token) : of(null)),
  });
  protected readonly filters = signal<DashboardFilter[]>([]);
  protected readonly filterViews = computed<FilterView[]>(() => {
    const v = this.view.value();
    return this.filters().map((filter) => {
      const found = fieldForFilter(filter, v?.fields ?? []);
      const field: DashboardFilterField = found ?? { name: filter.field, label: filter.label || filter.field, dataType: 'TEXT', masked: false, datasetId: -1 };
      return { filter, field, query: toQueryFilter(filter), datasetId: found && v?.lookups ? found.datasetId : null };
    });
  });
  protected readonly pages = computed(() => this.view.value()?.pages ?? []);
  protected readonly pageId = signal<string | null>(null);
  protected readonly currentPage = computed(() => (this.pages().length ? pageOf(this.pages(), this.pageId()) : null));
  protected readonly tiles = computed(() => stackOrder(this.currentPage()?.tiles ?? []));
  protected readonly reportsById = computed(() => new Map((this.view.value()?.reports ?? []).map((r) => [r.reportId, r])));
  protected readonly run = signal<DashboardRun | null>(null);
  protected readonly running = signal(false);
  protected readonly runFailed = signal(false);
  protected readonly results = computed(() => new Map((this.run()?.tiles ?? []).map((t) => [t.tileId, t])));
  protected readonly selections = signal<TileSelection[]>([]);
  protected readonly drills = signal<Record<string, DrillState>>({});
  private readonly drillBase = computed(() => {
    const reports = this.reportsById();
    return new Map(this.tiles().map((t) => {
      const r = reports.get(t.reportId ?? -1);
      const hierarchies = (r && this.view.value()?.hierarchies.get(r.datasetId ?? -1)) ?? [];
      return [t.id, r?.available && r.visual ? initialDrill(r.visual.type, r.query, hierarchies) : null] as const;
    }));
  });
  protected readonly chips = computed(() => {
    const byId = new Map(this.tiles().map((t) => [t.id, t]));
    return this.selections().map((s) => {
      const tile = byId.get(s.tileId);
      return { tileId: s.tileId, label: selectionLabel(s), tileTitle: tile ? this.title(tile) : s.tileId };
    });
  });

  private readonly runs = new Subject<{ request: DashboardRunRequest; delay: number }>();

  constructor() {
    this.runs
      .pipe(
        switchMap(({ request, delay }) =>
          timer(delay).pipe(
            tap(() => this.running.set(true)),
            switchMap(() => this.runRequest(request).pipe(catchError(() => of(null)))),
          ),
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((run) => {
        this.running.set(false);
        this.runFailed.set(run === null);
        if (run) this.run.set(run);
      });

    effect(() => {
      const v = this.view.value();
      untracked(() => {
        if (!v) return;
        this.filters.set(v.filters.map((f) => ({ ...f, values: [...f.values] })));
        this.pageId.set(pageOf(v.pages, this.page()).id);
        this.selections.set([]);
        this.drills.set({});
        this.execute(0);
      });
    });
  }

  private load(id: number, token: string | null): Observable<EmbedView> {
    if (token) return this.shares.publicDashboard(id, token).pipe(map(fromPublicDashboard));
    return this.dashboards.get(id, 'PUBLISHED').pipe(
      switchMap((d) => this.meta.load(tileDatasetIds(d.reports)).pipe(map((datasets) => fromDashboard(d, datasets)))),
    );
  }

  private runRequest(request: DashboardRunRequest): Observable<DashboardRun> {
    const token = this.token();
    return token ? this.shares.runPublicDashboard(this.dashboardId(), token, request) : this.dashboards.run(this.dashboardId(), request);
  }

  private execute(delay: number): void {
    const v = this.view.value();
    if (!v) return;
    const request: DashboardRunRequest = { filters: runnableFilters(this.filters(), v.fields), version: 'PUBLISHED' };
    const page = this.currentPage();
    if (page) request.pageId = page.id;
    const crossFilters = toCrossFilters(this.selections());
    if (crossFilters.length) request.crossFilters = crossFilters;
    const drills = Object.entries(this.drills())
      .map(([tileId, state]) => {
        const r = drillRequest(state);
        return r ? ({ tileId, ...r } satisfies DashboardTileDrill) : null;
      })
      .filter((x): x is DashboardTileDrill => x !== null);
    if (drills.length) request.drills = drills;
    this.runs.next({ request, delay });
  }

  protected title(tile: DashboardTile): string {
    return tileTitle(tile, this.reportsById().get(tile.reportId ?? -1));
  }

  protected result(tile: DashboardTile): TileResult | null {
    return this.results().get(tile.id) ?? null;
  }

  protected selected(tile: DashboardTile) {
    return selectedKeys(this.selections(), tile.id);
  }

  protected drillOf(tile: DashboardTile): DrillState | null {
    return this.drills()[tile.id] ?? this.drillBase().get(tile.id) ?? null;
  }

  protected notAvailable(): string {
    return this.token()
      ? 'This embed link is not valid any more: it may have expired or been revoked.'
      : 'It may not be published, or you do not have access to it.';
  }

  /** Shows another page: its own cross-filters and drills start empty; the dashboard filters stay. */
  selectPage(id: string): void {
    if (id === this.currentPage()?.id) return;
    this.pageId.set(id);
    this.selections.set([]);
    this.drills.set({});
    this.run.set(null);
    this.execute(0);
  }

  changeFilter(id: string | null, query: QueryFilter): void {
    this.filters.update((list) => list.map((f) => (f.id === id ? withQueryFilter(f, query) : f)));
    this.execute(EMBED_FILTER_DEBOUNCE_MS);
  }

  clearFilter(id: string | null): void {
    this.filters.update((list) => list.map((f) => (f.id === id ? { ...f, values: [] } : f)));
    this.execute(0);
  }

  select(tile: DashboardTile, click: PointClick): void {
    this.selections.update((list) => selectPoint(list, tile.id, click.point, click.additive));
    this.execute(0);
  }

  clearSelection(tileId: string): void {
    this.selections.update((list) => clearSelection(list, tileId));
    this.execute(0);
  }

  clearSelections(): void {
    if (!this.selections().length) return;
    this.selections.set([]);
    this.execute(0);
  }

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

  private setDrill(tile: DashboardTile, state: DrillState): void {
    this.drills.update((all) => ({ ...all, [tile.id]: state }));
    this.selections.update((list) => clearSelection(list, tile.id));
    this.execute(0);
  }

  refresh(): void {
    this.execute(0);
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
}
