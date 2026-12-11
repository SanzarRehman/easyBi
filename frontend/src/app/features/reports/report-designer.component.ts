import { CdkDragDrop, CdkDropListGroup } from '@angular/cdk/drag-drop';
import { ChangeDetectionStrategy, Component, DestroyRef, HostListener, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dataset, QueryDefinition, QueryFilter, QueryResult, QuerySort, Report, VISUAL_TYPES, VisualType } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { AskContext, ExplainTarget } from '@core/ai/ai-panel.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ThemeService } from '@core/theme/theme.service';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { AiSlotComponent } from '@shared/ai/ai-slot.component';
import { ChartComponent } from '@shared/charts/chart.component';
import { seriesNames } from '@shared/charts/chart-options';
import { chartPalette } from '@shared/charts/chart-theme';
import { VISUAL_LABELS, VisualOptions, WELL_SPECS, WellId, WellItem, WellKind, missingWells } from '@shared/charts/visual-options';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { FilterEditorComponent, FilterField } from '@shared/query/filter-editor.component';
import { defaultOperator } from '@shared/query/filter-rules';
import { DEFAULT_LIMIT, MAX_LIMIT, autoWellFor, defaultAggregation, wellItemFor, wellItemLabel } from '@shared/query/query-builder';
import { Subject, catchError, debounceTime, distinctUntilChanged, map, of, startWith, switchMap } from 'rxjs';
import { FieldListComponent, FieldPick } from './designer/field-list.component';
import { FormatPanelComponent } from './designer/format-panel.component';
import { DragPayload, ItemChange, WellComponent } from './designer/well.component';
import { ReportVersionsDialogComponent, ReportVersionsData } from './dialogs/versions-dialog.component';
import { SaveDialogComponent, SaveDialogData, SaveDialogResult } from './dialogs/save-dialog.component';
import {
  ReportDraft,
  addToWell,
  canAdminReport,
  canEditReport,
  changeType,
  draftFromReport,
  draftQuery,
  invalidItems,
  moveBetweenWells,
  moveWithinWell,
  newDraft,
  removeFromWell,
  signature,
  sortChoices,
  toRequest,
  updateWellItem,
} from './report-draft';
import { ResultNotesComponent } from './result-notes.component';
import { VISUAL_ICONS } from './visual-icons';


const optionalNumber = (v: unknown): number | null => (v === null || v === undefined || v === '' ? null : Number.isFinite(Number(v)) ? Number(v) : null);

interface RunState {
  result: QueryResult | null;
  error: unknown;
  running: boolean;
}

/**
 * Power BI–style report designer: fields (left) → wells (right, Build tab) → live chart (centre). Every change
 * rebuilds the QueryDefinition and runs it (debounced) with POST /api/query. Format options live in
 * `visual.options` (v1, see shared/charts/visual-options.ts). Saving creates a new version; admins publish.
 */
@Component({
  selector: 'eb-report-designer',
  imports: [
    RouterLink,
    CdkDropListGroup,
    IconComponent,
    ChartComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    TabsComponent,
    FilterEditorComponent,
    AiSlotComponent,
    FieldListComponent,
    WellComponent,
    FormatPanelComponent,
    ResultNotesComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './report-designer.component.html',
  styleUrl: './report-designer.component.scss',
})
export class ReportDesignerComponent {
  private readonly reportApi = inject(ReportApi);
  private readonly datasetApi = inject(DatasetApi);
  private readonly queryApi = inject(QueryApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly themeService = inject(ThemeService);

  /** Route param (edit) and query param (new). */
  readonly reportId = input<number | null, unknown>(null, { transform: optionalNumber });
  readonly datasetId = input<number | null, unknown>(null, { transform: optionalNumber });
  /** Query param: token of an AI answer handed over by the AI panel ("Open in designer"). */
  readonly aiDraft = input<string | null>(null);
  private readonly handoff = inject(AiDraftHandoff);
  /** The draft came from an AI answer and has not been saved yet. */
  protected readonly fromAi = signal(false);

  protected readonly visualTypes = VISUAL_TYPES;
  protected readonly visualLabels = VISUAL_LABELS;
  protected readonly visualIcons = VISUAL_ICONS;
  protected readonly maxLimit = MAX_LIMIT;
  protected readonly defaultLimit = DEFAULT_LIMIT;
  protected readonly tabs: TabItem[] = [
    { id: 'build', label: 'Build' },
    { id: 'format', label: 'Format' },
  ];
  protected readonly tab = signal('build');

  protected readonly report = rxResource({
    request: () => this.reportId(),
    loader: ({ request }) => (request ? this.reportApi.get(request, 'LATEST') : of(null)),
  });
  private readonly effectiveDatasetId = computed(() => {
    if (this.reportId()) return this.report.value()?.version.datasetId ?? null;
    return this.datasetId();
  });
  protected readonly dataset = rxResource({
    request: () => this.effectiveDatasetId(),
    loader: ({ request }) => (request ? this.datasetApi.get(request) : of(null)),
  });

  protected readonly draft = signal<ReportDraft | null>(null);
  private readonly baseline = signal<string | null>(null);
  private initializedFor: string | null = null;
  protected readonly saving = signal(false);

  protected readonly fields = computed(() => this.dataset.value()?.fields ?? []);
  protected readonly filterFields = computed<FilterField[]>(() =>
    this.fields()
      .filter((f) => f.access !== 'HIDDEN')
      .map((f) => ({ name: f.name, label: f.label, dataType: f.dataType, masked: f.access === 'MASKED' })),
  );
  protected readonly specs = computed(() => WELL_SPECS[this.draft()?.type ?? 'COLUMN']);
  protected readonly dirty = computed(() => {
    const d = this.draft();
    return !!d && signature(d) !== this.baseline();
  });
  protected readonly myRole = computed(() => this.report.value()?.myRole ?? this.dataset.value()?.myRole ?? null);
  protected readonly canEdit = computed(() => canEditReport(this.myRole(), this.auth.roles()));
  protected readonly canAdmin = computed(() => canAdminReport(this.myRole(), this.auth.roles()));
  protected readonly missing = computed(() => {
    const d = this.draft();
    return d ? missingWells(d.type, d.options.wells) : null;
  });
  protected readonly placeholder = computed(() => this.missing() ?? this.problems().at(0) ?? 'Add fields to see the visual.');
  protected readonly problems = computed(() => {
    const d = this.draft();
    return d ? invalidItems(d, this.fields()) : [];
  });
  protected readonly query = computed<QueryDefinition | null>(() => {
    const d = this.draft();
    if (!d || !this.dataset.value() || this.missing() || this.problems().length) return null;
    return draftQuery(d, this.fields());
  });
  protected readonly visual = computed(() => {
    const d = this.draft();
    return { type: d?.type ?? 'COLUMN', options: (d?.options ?? {}) as unknown as Record<string, unknown> };
  });
  protected readonly chartTitle = computed(() => {
    const d = this.draft();
    return d && d.options.title.show ? d.options.title.text || d.name : null;
  });
  protected readonly sortChoices = computed(() => {
    const d = this.draft();
    return d ? sortChoices(d, (item, kind) => this.itemLabel(item, kind)) : [];
  });
  protected readonly palette = computed(() => {
    this.themeService.theme();
    return chartPalette();
  });

  /** The AI panel's view of the designer: ask over this dataset, explain the current query. */
  protected readonly askContext = computed<AskContext | null>(() => {
    const d = this.draft();
    const ds = this.dataset.value();
    return d && ds ? { workspaceId: d.workspaceId, myRole: this.myRole(), datasetId: ds.id, datasetName: ds.name } : null;
  });
  protected readonly explainTarget = computed<ExplainTarget | null>(() => {
    const q = this.query();
    const hasResult = !!this.run().result;
    return q && hasResult ? { kind: 'query', query: q, title: this.draft()?.name || 'This report' } : null;
  });

  private readonly runs = new Subject<QueryDefinition | null>();
  protected readonly run = signal<RunState>({ result: null, error: null, running: false });
  protected readonly series = computed(() => {
    const d = this.draft();
    const r = this.run().result;
    return d && r ? seriesNames(d.type, d.options, r) : [];
  });

  constructor() {
    this.runs
      .pipe(
        map((q) => (q ? JSON.stringify(q) : null)),
        distinctUntilChanged(),
        debounceTime(350),
        switchMap((json) => {
          if (!json) return of<RunState>({ result: null, error: null, running: false });
          return this.queryApi.run(JSON.parse(json) as QueryDefinition).pipe(
            map((result) => ({ result, error: null, running: false })),
            catchError((error) => of({ result: null, error, running: false })),
            startWith({ result: this.run().result, error: null, running: true }),
          );
        }),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((state) => this.run.set(state));

    effect(() => {
      const q = this.query();
      untracked(() => this.runs.next(q));
    });

    // Build the draft once the report (edit) or dataset (new) has loaded.
    effect(() => {
      const report = this.report.value();
      const dataset = this.dataset.value();
      untracked(() => this.initDraft(report ?? null, dataset ?? null));
    });

    effect(() => {
      const name = this.draft()?.name;
      const id = this.reportId();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Reports', url: '/reports' },
          ...(id ? [{ label: name || 'Report', url: `/reports/${id}` }, { label: 'Edit', url: null }] : [{ label: name ? `New: ${name}` : 'New report', url: null }]),
        ]),
      );
    });
  }

  private initDraft(report: Report | null, dataset: Dataset | null): void {
    if (!dataset) return;
    if (this.reportId() && !report) return;
    const key = report ? `r${report.id}` : `d${dataset.id}`;
    if (this.initializedFor === key) return;
    this.initializedFor = key;
    const blank = report ? draftFromReport(report) : newDraft(dataset);
    const ai = report ? null : this.handoff.take(this.aiDraft());
    const draft: ReportDraft = ai && ai.datasetId === dataset.id ? { ...ai, workspaceId: dataset.workspaceId } : blank;
    this.draft.set(draft);
    // An AI draft starts as unsaved changes, so leaving asks first.
    this.baseline.set(signature(blank));
    this.fromAi.set(draft !== blank);
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && (error.isNotFound || error.isForbidden);
  }

  /** Unsaved changes (route guard and beforeunload). */
  hasUnsavedChanges(): boolean {
    return this.dirty() && !this.saving();
  }

  @HostListener('window:beforeunload', ['$event'])
  protected beforeUnload(event: BeforeUnloadEvent): void {
    if (this.hasUnsavedChanges()) event.preventDefault();
  }

  // ---- Edits -------------------------------------------------------------------------------------------------

  private update(fn: (d: ReportDraft) => ReportDraft): void {
    const d = this.draft();
    if (d && this.canEdit()) this.draft.set(fn(d));
  }

  protected itemLabel(item: WellItem, kind: WellKind): string {
    const byName = new Map(this.fields().map((f) => [f.name, f.label]));
    return wellItemLabel(item, kind, (n) => byName.get(n) ?? n);
  }

  setName(name: string): void {
    this.update((d) => ({ ...d, name }));
  }

  setType(type: VisualType): void {
    this.update((d) => changeType(d, type));
  }

  setOptions(options: VisualOptions): void {
    this.update((d) => ({ ...d, options }));
  }

  pickField(pick: FieldPick): void {
    const d = this.draft();
    if (!d) return;
    const well = pick.well ?? autoWellFor(pick.field, d.type, d.options.wells);
    const spec = this.specs().find((s) => s.id === well);
    if (!well || !spec) {
      this.toast.info('Every well of this visual is full. Remove a field first.');
      return;
    }
    if (!pick.field && spec.kind === 'dimension') {
      this.toast.info('Row count can only be a value.');
      return;
    }
    this.update((x) => addToWell(x, well, wellItemFor(pick.field, spec.kind, x.type)));
  }

  drop(event: CdkDragDrop<WellId, unknown, DragPayload>): void {
    const target = event.container.data;
    const spec = this.specs().find((s) => s.id === target);
    const payload = event.item.data;
    if (!spec || !payload) return;
    if (payload.kind === 'field') {
      if (!payload.field && spec.kind === 'dimension') return;
      this.update((d) => addToWell(d, target, wellItemFor(payload.field, spec.kind, d.type), event.currentIndex));
    } else if (payload.well === target) {
      this.update((d) => moveWithinWell(d, target, payload.index, Math.min(event.currentIndex, d.options.wells[target].length - 1)));
    } else {
      this.update((d) => moveBetweenWells(d, payload.well, payload.index, target, event.currentIndex, (item) => this.convert(item, spec.kind)));
    }
  }

  /** A chip moved to a well of the other kind: dimensions get an aggregation, measures lose it. */
  private convert(item: WellItem, kind: WellKind): WellItem {
    const field = item.field ? this.fields().find((f) => f.name === item.field) : null;
    if (kind === 'measure') {
      return { field: item.field, aggregation: field ? defaultAggregation(field) : 'COUNT', timeGrain: null };
    }
    return field ? wellItemFor(field, 'dimension', this.draft()?.type ?? 'TABLE') : item;
  }

  changeItem(well: WellId, change: ItemChange): void {
    this.update((d) => updateWellItem(d, well, change.index, change.patch));
  }

  removeItem(well: WellId, index: number): void {
    this.update((d) => removeFromWell(d, well, index));
  }

  moveItem(well: WellId, move: { from: number; to: number }): void {
    this.update((d) => moveWithinWell(d, well, move.from, move.to));
  }

  addFilter(name: string): void {
    const f = this.filterFields().find((x) => x.name === name);
    if (!f) return;
    this.update((d) => ({ ...d, filters: [...d.filters, { field: f.name, operator: defaultOperator(f.dataType, f.masked), values: [] }] }));
  }

  setFilter(index: number, filter: QueryFilter): void {
    this.update((d) => ({ ...d, filters: d.filters.map((f, i) => (i === index ? filter : f)) }));
  }

  removeFilter(index: number): void {
    this.update((d) => ({ ...d, filters: d.filters.filter((_, i) => i !== index) }));
  }

  addSort(): void {
    const first = this.sortChoices().find((c) => !this.draft()?.sort.some((s) => s.field === c.value));
    if (first) this.update((d) => ({ ...d, sort: [...d.sort, { field: first.value, direction: 'DESC' }] }));
  }

  setSort(index: number, patch: Partial<QuerySort>): void {
    this.update((d) => ({ ...d, sort: d.sort.map((s, i) => (i === index ? { ...s, ...patch } : s)) }));
  }

  removeSort(index: number): void {
    this.update((d) => ({ ...d, sort: d.sort.filter((_, i) => i !== index) }));
  }

  setLimit(value: string): void {
    const n = Number(value);
    this.update((d) => ({ ...d, limit: value === '' || !Number.isFinite(n) ? null : Math.max(1, Math.min(MAX_LIMIT, Math.round(n))) }));
  }

  // ---- Save, publish, versions ---------------------------------------------------------------------------------

  async save(publishAfter = false): Promise<void> {
    const d = this.draft();
    if (!d || this.saving()) return;
    const id = this.reportId();
    const ref = this.dialogs.open<SaveDialogResult, SaveDialogData>(SaveDialogComponent, { name: d.name, isNew: !id, publishAfter });
    const answer = await new Promise<SaveDialogResult | undefined>((resolve) => ref.closed.subscribe(resolve));
    if (!answer) return;
    const draft = { ...d, name: answer.name };
    this.draft.set(draft);
    const request = toRequest(draft, this.fields(), answer.note);
    this.saving.set(true);
    if (!id) {
      this.reportApi.create(request).subscribe({
        next: (newId) => {
          this.baseline.set(signature(draft));
          this.fromAi.set(false);
          this.toast.success(`“${draft.name}” saved.`);
          const after = () => {
            this.saving.set(false);
            void this.router.navigate(['/reports', newId, 'edit'], { replaceUrl: true });
          };
          if (publishAfter) this.reportApi.publish(newId).subscribe({ next: after, error: after });
          else after();
        },
        error: () => this.saving.set(false),
      });
      return;
    }
    this.reportApi.save(id, request).subscribe({
      next: (versionNo) => {
        this.baseline.set(signature(draft));
        if (publishAfter) {
          this.reportApi.publish(id).subscribe({
            next: () => this.afterSave(`Saved and published version ${versionNo}.`),
            error: () => this.afterSave(null),
          });
        } else {
          this.afterSave(`Saved as version ${versionNo}.`);
        }
      },
      error: () => this.saving.set(false),
    });
  }

  private afterSave(message: string | null): void {
    this.saving.set(false);
    if (message) this.toast.success(message);
    this.report.reload();
  }

  publish(): void {
    const id = this.reportId();
    if (!id || this.dirty()) {
      void this.save(true);
      return;
    }
    this.saving.set(true);
    this.reportApi.publish(id).subscribe({
      next: () => this.afterSave('Latest version published.'),
      error: () => this.saving.set(false),
    });
  }

  versions(): void {
    const id = this.reportId();
    if (!id) return;
    this.dialogs
      .open<boolean, ReportVersionsData>(ReportVersionsDialogComponent, { reportId: id, canRestore: this.canEdit(), canPublish: this.canAdmin() }, { width: '560px' })
      .closed.subscribe((changed) => {
        if (changed) {
          this.initializedFor = null; // a restore changes the latest version: load it into the designer
          this.report.reload();
        }
      });
  }

  duplicate(): void {
    const id = this.reportId();
    if (!id) return;
    this.reportApi.duplicate(id, `${this.draft()?.name ?? 'Report'} (copy)`).subscribe({
      next: (newId) => {
        this.toast.success('Report duplicated.');
        void this.router.navigate(['/reports', newId, 'edit']);
      },
      error: () => undefined, // toasted by the HTTP error interceptor
    });
  }
}
