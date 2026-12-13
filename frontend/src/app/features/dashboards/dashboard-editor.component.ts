import { CdkDrag, CdkDragEnd, CdkDragHandle, CdkDragMove } from '@angular/cdk/drag-drop';
import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, ElementRef, HostListener, computed, effect, inject, input, numberAttribute, signal, untracked, viewChild } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { DashboardFilter, DashboardPage, DashboardReportRef, DashboardRequest, DashboardTile, Dataset, QueryFilter, Report, ReportListItem, TileResult } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { AskContext } from '@core/ai/ai-panel.service';
import { ApiError, errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { FilterEditorComponent } from '@shared/query/filter-editor.component';
import { defaultOperator } from '@shared/query/filter-rules';
import { Observable, firstValueFrom, map, of, switchMap } from 'rxjs';
import { canAdminDashboard, canEditDashboard, filterFieldUnion, tileDatasetIds, tileTitle, toQueryFilter, withQueryFilter } from './dashboard-common';
import { DashboardTileComponent } from './dashboard-tile.component';
import { DatasetMetaService } from './dataset-meta.service';
import { NoteDialogComponent, NoteDialogData } from './dialogs/note-dialog.component';
import { ReportPickerData, ReportPickerDialogComponent } from './dialogs/report-picker-dialog.component';
import { TileDialogComponent, TileDialogData, TileDialogResult } from './dialogs/tile-dialog.component';
import { GRID_COLUMNS, Rect, clampRect, compact, dropTarget, firstFreeSlot, layoutProblems, moveTile, newId, nudge, pixelsToCells, resizeTile } from './grid-layout';
import { ShareButtonComponent } from '@features/share/share-button.component';
import { MAX_PAGE_NAME, addPage, deletePage, duplicatePage, layoutPages, movePage, moveTileToPage, pageOf, renamePage } from './dashboard-pages';
import { PageAction, PageTabsComponent } from './page-tabs.component';

export const NEW_REPORT_TILE = { w: 6, h: 6 };
export const NEW_TEXT_TILE = { w: 6, h: 3 };

interface Draft {
  name: string;
  description: string;
  pages: DashboardPage[];
  filters: DashboardFilter[];
}

/**
 * Dashboard editor: 12-column grid where tiles move (drag the grip) and resize (drag the corner), snapping to
 * cells; arrow keys move a focused tile and Shift + arrows resize it. All geometry comes from grid-layout.ts, so
 * the layout always satisfies the backend's rules (x + w ≤ 12, h 1–100, no overlaps).
 *
 * Previews: on load the saved tiles run together (POST /api/dashboards/{id}/run, version LATEST); a report tile
 * added in this session runs on its own (POST /api/reports/{id}/run) until the dashboard is saved.
 *
 * Pages: tabs above the grid add, rename, reorder, duplicate and delete pages; a tile moves to another page from its
 * controls. `tiles` is the page being edited; `pages` holds the others (tile ids stay unique across pages).
 */
@Component({
  selector: 'eb-dashboard-editor',
  imports: [
    ShareButtonComponent,
    RouterLink,
    CdkDrag,
    CdkDragHandle,
    CdkMenu,
    CdkMenuItem,
    CdkMenuTrigger,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    FilterEditorComponent,
    DashboardTileComponent,
    PageTabsComponent,
    AiSlotComponent,
  ],
  providers: [DatasetMetaService],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard-editor.component.html',
  styleUrl: './dashboard-editor.component.scss',
})
export class DashboardEditorComponent {
  private readonly api = inject(DashboardApi);
  private readonly reportApi = inject(ReportApi);
  private readonly auth = inject(AuthService);
  private readonly meta = inject(DatasetMetaService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);

  readonly dashboardId = input.required<number, unknown>({ transform: numberAttribute });
  /** The page to edit first (query parameter, e.g. from the viewer). */
  readonly page = input<string | undefined>();

  protected readonly source = rxResource({
    request: () => this.dashboardId(),
    loader: ({ request }) => this.api.get(request, 'LATEST'),
  });
  private readonly platformAdmin = computed(() => this.auth.hasAnyRole(['PLATFORM_ADMIN']));
  protected readonly canEdit = computed(() => {
    const d = this.source.value();
    return !!d && canEditDashboard(d.myRole, this.platformAdmin());
  });
  protected readonly canAdmin = computed(() => {
    const d = this.source.value();
    return !!d && canAdminDashboard(d.myRole, this.platformAdmin());
  });

  protected readonly name = signal('');
  protected readonly description = signal('');
  /** The tiles of the page being edited. */
  protected readonly tiles = signal<DashboardTile[]>([]);
  /** Every page; the edited page's tiles there are stale until `allPages` folds `tiles` back in. */
  private readonly pages = signal<DashboardPage[]>([]);
  protected readonly pageId = signal('');
  protected readonly allPages = computed(() => this.pages().map((p) => (p.id === this.pageId() ? { ...p, tiles: this.tiles() } : p)));
  protected readonly otherPages = computed(() => this.allPages().filter((p) => p.id !== this.pageId()));
  protected readonly filters = signal<DashboardFilter[]>([]);
  private readonly saved = signal('');
  protected readonly dirty = computed(() => this.saved() !== '' && this.saved() !== JSON.stringify(this.draft()));
  protected readonly versionNo = signal<number | null>(null);
  protected readonly saving = signal(false);

  protected readonly reports = signal<ReadonlyMap<number, DashboardReportRef>>(new Map());
  protected readonly results = signal<ReadonlyMap<string, TileResult>>(new Map());
  protected readonly loadingTiles = signal<ReadonlySet<string>>(new Set());
  protected readonly datasets = signal<Dataset[]>([]);
  protected readonly fieldUnion = computed(() => filterFieldUnion(this.datasets()));
  protected readonly filterViews = computed(() =>
    this.filters().map((filter) => ({
      filter,
      query: toQueryFilter(filter),
      datasetId: this.fieldUnion().find((f) => f.name === filter.field)?.datasetId ?? null,
    })),
  );
  protected readonly showFilters = signal(false);
  /** Ask AI from the editor: answers can be saved as reports and put on this dashboard. */
  protected readonly askContext = computed<AskContext | null>(() => {
    const d = this.source.value();
    return d && this.canEdit() ? { workspaceId: d.workspaceId, myRole: d.myRole, addToDashboard: (id: number) => this.addReportById(id) } : null;
  });
  protected readonly problems = computed(() => {
    const pages = this.allPages();
    return pages.flatMap((p) => layoutProblems(p.tiles).map((m) => (pages.length > 1 ? `${p.name}: ${m}` : m)));
  });

  /** Snapped drop target while dragging / resizing. */
  protected readonly ghost = signal<Rect | null>(null);
  /** Raw snapped drop cell (before collisions / compaction). */
  private readonly dropAt = signal<Rect | null>(null);
  protected readonly announcement = signal('');
  private readonly grid = viewChild<ElementRef<HTMLElement>>('grid');

  constructor() {
    effect(() => {
      const d = this.source.value();
      untracked(() => {
        if (!d) return;
        this.breadcrumbs.set([
          { label: 'Dashboards', url: '/dashboards' },
          { label: d.version.name, url: `/dashboards/${d.id}` },
          { label: 'Edit', url: null },
        ]);
        this.name.set(d.version.name);
        this.description.set(d.version.description ?? '');
        const pages = layoutPages(d.version.layout).map((p) => ({ ...p, tiles: compact(p.tiles.map((t) => clampRect(t))) }));
        const first = pageOf(pages, untracked(() => this.page()));
        this.pages.set(pages);
        this.pageId.set(first.id);
        this.tiles.set(first.tiles);
        this.filters.set(d.version.filters.map((f) => ({ ...f, values: [...f.values] })));
        this.versionNo.set(d.latestVersionNo);
        this.reports.set(new Map(d.reports.map((r) => [r.reportId, r])));
        this.markSaved();
        this.loadDatasets();
        this.previewSaved(d.id);
      });
    });
  }

  private draft(): Draft {
    return { name: this.name(), description: this.description(), pages: this.allPages(), filters: this.filters() };
  }

  private markSaved(): void {
    this.saved.set(JSON.stringify(this.draft()));
  }

  private loadDatasets(): void {
    this.meta.load(tileDatasetIds([...this.reports().values()])).subscribe((list) => this.datasets.set(list));
  }

  private previewSaved(id: number): void {
    const ids = this.tiles().filter((t) => t.type === 'REPORT').map((t) => t.id);
    if (!ids.length) return;
    this.setLoading(ids, true);
    this.api.run(id, { version: 'LATEST', pageId: this.pageId() }).subscribe({
      next: (run) => {
        this.results.update((m) => new Map([...m, ...run.tiles.map((t) => [t.tileId, t] as const)]));
        this.setLoading(ids, false);
      },
      error: (e: unknown) => {
        const status = e instanceof ApiError ? e.status : null;
        this.results.update((m) => new Map([...m, ...ids.map((tileId) => [tileId, failed(tileId, 0, e, status)] as const)]));
        this.setLoading(ids, false);
      },
    });
  }

  private previewTile(tile: DashboardTile): void {
    if (tile.type !== 'REPORT' || tile.reportId === null) return;
    const reportId = tile.reportId;
    this.setLoading([tile.id], true);
    this.reportApi.run(reportId, { version: 'LATEST' }).subscribe({
      next: (result) => {
        this.results.update((m) => new Map(m).set(tile.id, { tileId: tile.id, reportId, result, errorStatus: null, error: null }));
        this.setLoading([tile.id], false);
      },
      error: (e: unknown) => {
        this.results.update((m) => new Map(m).set(tile.id, failed(tile.id, reportId, e, e instanceof ApiError ? e.status : null)));
        this.setLoading([tile.id], false);
      },
    });
  }

  private setLoading(ids: string[], on: boolean): void {
    this.loadingTiles.update((s) => {
      const next = new Set(s);
      ids.forEach((id) => (on ? next.add(id) : next.delete(id)));
      return next;
    });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }

  protected title(tile: DashboardTile): string {
    return tileTitle(tile, this.reports().get(tile.reportId ?? -1));
  }

  protected tileLabel(tile: DashboardTile): string {
    return `${this.title(tile)}: column ${tile.x + 1}, row ${tile.y + 1}, ${tile.w} columns wide, ${tile.h} rows high. Arrow keys move, Shift and arrow keys resize.`;
  }

  // ---- Tiles ------------------------------------------------------------------------------------------------------

  addReport(): void {
    const d = this.source.value();
    if (!d) return;
    const data: ReportPickerData = { workspaceId: d.workspaceId };
    this.dialogs
      .open<ReportListItem>(ReportPickerDialogComponent, data, { width: '520px' })
      .closed.pipe(switchMap((picked) => (picked ? this.reportRef(picked) : of(null))))
      .subscribe((ref) => ref && this.placeReport(ref));
  }

  /** Adds a report (e.g. one just saved from an AI answer) as a new tile; the dashboard stays unsaved. */
  addReportById(reportId: number): void {
    this.reportApi.get(reportId, 'LATEST').subscribe({
      next: (r) => this.placeReport(refOf(r)),
      error: () => this.toast.warning('The report was saved but could not be added to the dashboard.'),
    });
  }

  private placeReport(ref: DashboardReportRef): void {
    this.reports.update((m) => new Map(m).set(ref.reportId, ref));
    const slot = firstFreeSlot(this.tiles(), NEW_REPORT_TILE.w, NEW_REPORT_TILE.h);
    const tile: DashboardTile = { id: newId(), type: 'REPORT', reportId: ref.reportId, ...slot, ...NEW_REPORT_TILE, titleOverride: null, markdown: null };
    this.tiles.update((list) => [...list, tile]);
    this.announce(`${this.title(tile)} added at column ${tile.x + 1}, row ${tile.y + 1}.`);
    this.loadDatasets();
    this.previewTile(tile);
  }

  /** The report as a dashboard reference (latest version, so drafts preview too). */
  private reportRef(item: ReportListItem): Observable<DashboardReportRef> {
    const known = this.reports().get(item.id);
    if (known?.visual) return of(known);
    return this.reportApi.get(item.id, 'LATEST').pipe(map(refOf));
  }

  addText(): void {
    const data: TileDialogData = { type: 'TEXT', titleOverride: null, markdown: '' };
    this.dialogs.open<TileDialogResult>(TileDialogComponent, data, { width: '760px' }).closed.subscribe((r) => {
      if (!r) return;
      const slot = firstFreeSlot(this.tiles(), NEW_TEXT_TILE.w, NEW_TEXT_TILE.h);
      const tile: DashboardTile = { id: newId(), type: 'TEXT', reportId: null, ...slot, ...NEW_TEXT_TILE, titleOverride: r.titleOverride, markdown: r.markdown };
      this.tiles.update((list) => [...list, tile]);
      this.announce(`Text tile added at column ${tile.x + 1}, row ${tile.y + 1}.`);
    });
  }

  editTile(tile: DashboardTile): void {
    const report = this.reports().get(tile.reportId ?? -1);
    const data: TileDialogData = { type: tile.type, titleOverride: tile.titleOverride, markdown: tile.markdown, defaultTitle: report?.name ?? undefined };
    this.dialogs.open<TileDialogResult>(TileDialogComponent, data, { width: tile.type === 'TEXT' ? '760px' : '440px' }).closed.subscribe((r) => {
      if (!r) return;
      this.tiles.update((list) => list.map((t) => (t.id === tile.id ? { ...t, titleOverride: r.titleOverride, markdown: tile.type === 'TEXT' ? r.markdown : null } : t)));
    });
  }

  removeTile(tile: DashboardTile): void {
    this.tiles.update((list) => compact(list.filter((t) => t.id !== tile.id)));
    this.announce(`${this.title(tile)} removed.`);
  }

  // ---- Pages ------------------------------------------------------------------------------------------------------

  /** Edits another page; tiles without a preview yet run on their own. */
  selectPage(id: string): void {
    if (id === this.pageId()) return;
    const pages = this.allPages();
    const page = pages.find((p) => p.id === id);
    if (!page) return;
    this.pages.set(pages);
    this.pageId.set(id);
    this.tiles.set(page.tiles);
    this.ghost.set(null);
    page.tiles.filter((t) => !this.results().has(t.id) && !this.loadingTiles().has(t.id)).forEach((t) => this.previewTile(t));
    this.announce(`Editing page ${page.name}.`);
  }

  addPage(): void {
    const pages = addPage(this.allPages());
    this.pages.set(pages);
    this.selectPage(pages[pages.length - 1].id);
  }

  async pageAction(event: { id: string; action: PageAction }): Promise<void> {
    const pages = this.allPages();
    const page = pages.find((p) => p.id === event.id);
    if (!page) return;
    switch (event.action) {
      case 'rename': {
        const data: NoteDialogData = { title: 'Rename page', confirmLabel: 'Rename', label: 'Page name', value: page.name, maxLength: MAX_PAGE_NAME, required: true };
        const name = await firstValueFrom(this.dialogs.open<string>(NoteDialogComponent, data, { width: '400px' }).closed);
        if (name) this.pages.set(renamePage(this.allPages(), page.id, name));
        break;
      }
      case 'left':
      case 'right':
        this.pages.set(movePage(pages, page.id, event.action === 'left' ? -1 : 1));
        break;
      case 'duplicate': {
        const next = duplicatePage(pages, page.id);
        this.pages.set(next);
        this.selectPage(next[next.findIndex((p) => p.id === page.id) + 1].id);
        break;
      }
      case 'delete': {
        if (pages.length <= 1) return;
        const ok =
          !page.tiles.length ||
          (await this.dialogs.confirm({
            title: `Delete page “${page.name}”?`,
            message: `Its ${page.tiles.length === 1 ? 'tile is' : page.tiles.length + ' tiles are'} removed from the dashboard. Reports are kept.`,
            confirmLabel: 'Delete page',
            danger: true,
          }));
        if (!ok) return;
        const index = pages.findIndex((p) => p.id === page.id);
        const next = deletePage(this.allPages(), page.id);
        const show = next[Math.min(index, next.length - 1)];
        this.pages.set(next);
        this.pageId.set(show.id);
        this.tiles.set(show.tiles);
        show.tiles.filter((t) => !this.results().has(t.id)).forEach((t) => this.previewTile(t));
        break;
      }
    }
  }

  /** Moves a tile to another page (at the first free place there); the edited page stays. */
  moveTileTo(tile: DashboardTile, pageId: string): void {
    const next = moveTileToPage(this.allPages(), tile.id, pageId);
    this.pages.set(next);
    this.tiles.set(compact(next.find((p) => p.id === this.pageId())?.tiles ?? []));
    this.announce(`${this.title(tile)} moved to page ${next.find((p) => p.id === pageId)?.name ?? ''}.`);
  }

  // ---- Drag, resize, keyboard -----------------------------------------------------------------------------------

  private metrics(): { cell: number; row: number; gap: number } {
    const el = this.grid()?.nativeElement;
    if (!el) return { cell: 0, row: 0, gap: 0 };
    const style = getComputedStyle(el);
    const gap = parseFloat(style.columnGap) || 0;
    const row = parseFloat(style.gridAutoRows) || 0;
    const width = el.getBoundingClientRect().width;
    return { cell: (width - gap * (GRID_COLUMNS - 1)) / GRID_COLUMNS, row, gap };
  }

  onMove(tile: DashboardTile, event: CdkDragMove): void {
    const m = this.metrics();
    const d = pixelsToCells(event.distance.x, event.distance.y, m.cell, m.row, m.gap);
    const target = clampRect({ id: tile.id, x: tile.x + d.dx, y: tile.y + d.dy, w: tile.w, h: tile.h });
    this.dropAt.set(target);
    this.ghost.set(dropTarget(this.tiles(), tile.id, target.x, target.y, tile.w, tile.h));
  }

  onMoveEnd(tile: DashboardTile, event: CdkDragEnd): void {
    const target = this.dropAt();
    event.source.reset();
    this.ghost.set(null);
    this.dropAt.set(null);
    if (!target || (target.x === tile.x && target.y === tile.y)) return;
    this.tiles.update((list) => moveTile(list, tile.id, target.x, target.y));
    const placed = this.tiles().find((t) => t.id === tile.id)!;
    this.announce(`${this.title(tile)} moved to column ${placed.x + 1}, row ${placed.y + 1}.`);
  }

  onResize(tile: DashboardTile, event: CdkDragMove): void {
    const m = this.metrics();
    const d = pixelsToCells(event.distance.x, event.distance.y, m.cell, m.row, m.gap);
    const w = Math.min(Math.max(1, tile.w + d.dx), GRID_COLUMNS - tile.x);
    this.ghost.set(clampRect({ id: tile.id, x: tile.x, y: tile.y, w, h: tile.h + d.dy }));
  }

  onResizeEnd(tile: DashboardTile, event: CdkDragEnd): void {
    const target = this.ghost();
    event.source.reset();
    this.ghost.set(null);
    if (!target || (target.w === tile.w && target.h === tile.h)) return;
    this.tiles.update((list) => resizeTile(list, tile.id, target.w, target.h));
    this.announce(`${this.title(tile)} resized to ${target.w} columns by ${target.h} rows.`);
  }

  onKey(tile: DashboardTile, event: KeyboardEvent): void {
    if (event.target !== event.currentTarget) return;
    const next = nudge(this.tiles(), tile.id, event.key, event.shiftKey);
    if (!next) return;
    event.preventDefault();
    this.tiles.set(next);
    const t = next.find((x) => x.id === tile.id)!;
    this.announce(
      event.shiftKey
        ? `${this.title(t)}: ${t.w} columns by ${t.h} rows.`
        : `${this.title(t)}: column ${t.x + 1}, row ${t.y + 1}.`,
    );
  }

  private announce(text: string): void {
    this.announcement.set(text);
  }

  // ---- Filters ----------------------------------------------------------------------------------------------------

  addFilter(): void {
    const field = this.fieldUnion()[0];
    if (!field) return;
    const filter: DashboardFilter = {
      id: newId('f'),
      label: field.label,
      field: field.name,
      operator: defaultOperator(field.dataType, field.masked),
      values: [],
      appliesTo: null,
    };
    this.filters.update((list) => [...list, filter]);
    this.showFilters.set(true);
  }

  changeFilter(id: string, query: QueryFilter): void {
    this.filters.update((list) =>
      list.map((f) => {
        if (f.id !== id) return f;
        const next = withQueryFilter(f, query);
        // A new field brings its own label unless the user typed one.
        const oldField = this.fieldUnion().find((u) => u.name === f.field);
        if (query.field !== f.field && (!f.label || f.label === oldField?.label)) {
          next.label = this.fieldUnion().find((u) => u.name === query.field)?.label ?? query.field;
        }
        return next;
      }),
    );
  }

  setFilterLabel(id: string, label: string): void {
    this.filters.update((list) => list.map((f) => (f.id === id ? { ...f, label: label.trim() || null } : f)));
  }

  toggleApplies(id: string, datasetId: number, on: boolean): void {
    this.filters.update((list) =>
      list.map((f) => {
        if (f.id !== id) return f;
        const current = new Set(f.appliesTo ?? []);
        if (on) current.add(datasetId);
        else current.delete(datasetId);
        return { ...f, appliesTo: current.size ? [...current] : null };
      }),
    );
  }

  removeFilter(id: string): void {
    this.filters.update((list) => list.filter((f) => f.id !== id));
  }

  // ---- Save / publish / leave -------------------------------------------------------------------------------------

  private request(note: string | null): DashboardRequest | null {
    const d = this.source.value();
    if (!d) return null;
    return {
      workspaceId: d.workspaceId,
      name: this.name().trim(),
      description: this.description().trim() || null,
      layout: {
        pages: this.allPages().map((p) => ({
          id: p.id,
          name: p.name,
          tiles: p.tiles.map((t) => ({ ...t, markdown: t.type === 'TEXT' ? (t.markdown ?? '') : null, reportId: t.type === 'REPORT' ? t.reportId : null })),
        })),
      },
      filters: this.filters().map((f) => ({ ...f, values: [...f.values] })),
      note,
    };
  }

  /** Asks for a note and saves a new version; resolves true when saved. */
  async save(): Promise<boolean> {
    if (!this.name().trim()) {
      this.toast.warning('Give the dashboard a name before saving.');
      return false;
    }
    if (this.problems().length) {
      this.toast.warning(this.problems()[0]);
      return false;
    }
    const data: NoteDialogData = { title: 'Save a new version', confirmLabel: 'Save' };
    const note = await firstValueFrom(this.dialogs.open<string>(NoteDialogComponent, data, { width: '440px' }).closed);
    if (note === undefined) return false;
    const request = this.request(note || null);
    if (!request) return false;
    this.saving.set(true);
    try {
      const versionNo = await firstValueFrom(this.api.save(this.dashboardId(), request));
      this.versionNo.set(versionNo);
      this.markSaved();
      this.toast.success(`Saved as version ${versionNo}.`);
      return true;
    } catch {
      return false;
    } finally {
      this.saving.set(false);
    }
  }

  async publish(): Promise<void> {
    if (this.dirty() && !(await this.save())) return;
    this.saving.set(true);
    this.api.publish(this.dashboardId()).subscribe({
      next: () => {
        this.saving.set(false);
        this.toast.success('Dashboard published.');
      },
      error: () => this.saving.set(false),
    });
  }

  done(): void {
    if (this.allPages().length > 1) void this.router.navigate(['/dashboards', this.dashboardId()], { queryParams: { page: this.pageId() } });
    else void this.router.navigate(['/dashboards', this.dashboardId()]);
  }

  /** Route guard: confirm before dropping unsaved changes. */
  async canLeave(): Promise<boolean> {
    if (!this.dirty()) return true;
    return this.dialogs.confirm({
      title: 'Leave without saving?',
      message: 'Your changes to this dashboard are not saved and will be lost.',
      confirmLabel: 'Leave',
      danger: true,
    });
  }

  @HostListener('window:beforeunload', ['$event'])
  protected beforeUnload(event: BeforeUnloadEvent): void {
    if (this.dirty()) event.preventDefault();
  }
}

function refOf(r: Report): DashboardReportRef {
  return {
    reportId: r.id,
    available: true,
    unavailableReason: null,
    name: r.version.name,
    description: r.version.description,
    datasetId: r.version.datasetId,
    versionNo: r.version.versionNo,
    visual: r.version.visual,
    query: r.version.query,
  };
}

function failed(tileId: string, reportId: number, error: unknown, status: number | null): TileResult {
  return { tileId, reportId, result: null, errorStatus: status, error: errorMessage(error) };
}
