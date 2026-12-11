import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { Dashboard, DashboardFilter, DashboardRun, DashboardTile, Dataset, QueryFilter, TileResult, VersionSelector } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { AiPanelService, AskContext } from '@core/ai/ai-panel.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { LineageLinkComponent } from '@features/graph/lineage/lineage-link.component';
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
import { DatasetMetaService } from './dataset-meta.service';
import { TileFullscreenDialogComponent } from './dialogs/tile-fullscreen-dialog.component';
import { VersionsDialogComponent, VersionsDialogData } from './dialogs/versions-dialog.component';
import { stackOrder } from './grid-layout';

/** Debounce between a filter change and the re-run. */
export const FILTER_DEBOUNCE_MS = 400;

interface RunRequest {
  id: number;
  version: VersionSelector;
  filters: DashboardFilter[];
  delay: number;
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
 */
@Component({
  selector: 'eb-dashboard-viewer',
  imports: [
    RouterLink,
    LineageLinkComponent,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    FilterEditorComponent,
    DashboardTileComponent,
    AiSlotComponent,
    AgoPipe,
    DateTimePipe,
  ],
  providers: [DatasetMetaService],
  changeDetection: ChangeDetectionStrategy.OnPush,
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

  readonly dashboardId = input.required<number, unknown>({ transform: numberAttribute });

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
  protected readonly results = computed(() => new Map((this.run()?.tiles ?? []).map((t) => [t.tileId, t])));
  protected readonly tiles = computed(() => stackOrder(this.dashboard.value()?.version.layout.tiles ?? []));
  protected readonly reportsById = computed(() => new Map((this.dashboard.value()?.reports ?? []).map((r) => [r.reportId, r])));
  protected readonly busy = signal<string | null>(null);

  private readonly aiPanel = inject(AiPanelService);
  protected readonly canExplain = inject(AiStatusService).canExplain;
  protected readonly askContext = computed<AskContext | null>(() => {
    const d = this.dashboard.value();
    return d ? { workspaceId: d.workspaceId, myRole: d.myRole } : null;
  });

  private readonly runs = new Subject<RunRequest>();

  constructor() {
    inject(DestroyRef).onDestroy(() => this.aiPanel.release(this));
    this.runs
      .pipe(
        switchMap((req) =>
          timer(req.delay).pipe(
            tap(() => this.running.set(true)),
            switchMap(() =>
              this.api.run(req.id, { filters: req.filters, version: req.version }).pipe(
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
        this.filters.set(d.version.filters.map((f) => ({ ...f, values: [...f.values] })));
        this.meta.load(tileDatasetIds(d.reports)).subscribe((list) => this.datasets.set(list));
        this.execute(0);
      });
    });
  }

  private runVersion(): VersionSelector {
    return this.canEdit() ? this.mode() : 'PUBLISHED';
  }

  private execute(delay: number): void {
    const d = this.dashboard.value();
    if (!d) return;
    this.runs.next({ id: d.id, version: this.runVersion(), filters: runnableFilters(this.filters(), this.fieldUnion()), delay });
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
    const note = this.filters().some((f) => f.values.length) ? 'The explanation covers the saved report, without the dashboard filters.' : null;
    this.aiPanel.openExplain({ kind: 'report', reportId: tile.reportId, title: this.title(tile), note }, this);
  }

  fullscreen(tile: DashboardTile): void {
    const report = this.reportsById().get(tile.reportId ?? -1);
    if (!report?.visual) return;
    this.dialogs.open(
      TileFullscreenDialogComponent,
      { title: this.title(tile), visual: report.visual, result: this.result(tile)?.result ?? null },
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
