import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import {
  AGGREGATIONS,
  Aggregation,
  ApiFieldError,
  DatasetRequest,
  DatasetSuggestion,
  FIELD_FORMATS,
  FIELD_ROLES,
  FieldFormat,
  FieldRole,
  JoinType,
  SuggestedJoin,
} from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { CATALOG_READERS } from '@core/auth/roles';
import { ApiError, apiFieldErrors, errorMessage } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { FormulaDraft, calcIndex, datasetFormulaChecker } from '@shared/formula/formula-checks';
import { FormulaDialogComponent, FormulaDialogData } from '@shared/formula/formula-dialog.component';
import { Subject, catchError, debounceTime, distinctUntilChanged, map, of, switchMap, tap } from 'rxjs';
import {
  Draft,
  DraftField,
  DraftFormula,
  DraftTable,
  FieldPatch,
  ManualJoin,
  addManualJoin,
  addSuggestedJoin,
  applyValidation,
  buildRequest,
  cardinalityLabel,
  draftFromDataset,
  emptyDraft,
  fieldKey,
  formulaRequest,
  joinColumnsText,
  joinText,
  joinTypeChoices,
  joinTypeLabel,
  openSuggestions,
  removeFormula,
  putFormula,
  removeTable,
  requestKey,
  setTableIncluded,
  tableTree,
  updateField,
  updateTable,
  withAvailableColumns,
  withBaseTable,
} from './dataset-draft';
import { canBuildDatasets, isContributor, isWorkspaceAdmin, readOnlyReason } from './dataset-permissions';
import { TermChipsComponent } from '@features/glossary/term-chips.component';
import { DatasetStatusComponent } from './dataset-status.component';
import { ManualJoinData, ManualJoinDialogComponent } from './manual-join-dialog.component';
import { HierarchyEditorComponent } from './hierarchy-editor.component';
import { DatasetWithJoins } from '@core/api/graph-models';
import { LineageLinkComponent } from '@features/graph/lineage/lineage-link.component';
import { DatasetPublisher } from '@features/graph/publish/dataset-publisher.service';
import { UnverifiedJoinsComponent } from '@features/graph/publish/unverified-joins.component';

type ValidationState = 'idle' | 'checking' | 'ok' | 'invalid';

interface Validation {
  state: ValidationState;
  warnings: string[];
  error: string | null;
  /** The validation error, by the calculated field it is about. */
  formulaErrors?: Record<string, ApiFieldError>;
}

const KIND_LABELS: Record<string, string> = { ROW: 'Row', AGGREGATE: 'Aggregate' };

interface FieldGroup {
  table: DraftTable;
  depth: number;
  fields: DraftField[];
  included: number;
  total: number;
}

function optionalNumber(value: unknown): number | null {
  const n = Number(value);
  return value === null || value === undefined || value === '' || !Number.isInteger(n) || n <= 0 ? null : n;
}

/**
 * Dataset builder (/datasets/new, /datasets/:id): base table, join tree with suggested (foreign key) and manual
 * joins, field list (include, label, role, aggregation, format), live validation, save / publish / delete.
 */
@Component({
  selector: 'eb-dataset-builder',
  imports: [
    RouterLink,
    TablePickerComponent,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    DatasetStatusComponent,
    TermChipsComponent,
    LineageLinkComponent,
    UnverifiedJoinsComponent,
    HierarchyEditorComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dataset-builder.component.html',
  styleUrl: './dataset-builder.component.scss',
})
export class DatasetBuilderComponent {
  private readonly api = inject(DatasetApi);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly context = inject(WorkspaceContext);
  private readonly publisher = inject(DatasetPublisher);

  /** Route param (absent on /datasets/new). */
  readonly datasetId = input<number | null, unknown>(null, { transform: optionalNumber });
  /** Query param on /datasets/new. */
  readonly workspaceId = input<number | null, unknown>(null, { transform: optionalNumber });

  protected readonly roles = FIELD_ROLES;
  protected readonly aggregations = AGGREGATIONS;
  protected readonly formats = FIELD_FORMATS;
  protected readonly cardLabel = cardinalityLabel;
  protected readonly columnsText = joinColumnsText;
  protected readonly joinLabel = joinTypeLabel;
  protected readonly joinChoices = joinTypeChoices;
  protected readonly onText = joinText;
  protected readonly key = fieldKey;
  protected readonly kindLabels = KIND_LABELS;

  protected readonly existing = rxResource({
    request: () => this.datasetId() ?? undefined,
    loader: ({ request }) => this.api.get(request),
  });
  protected readonly workspaces = rxResource({ loader: () => this.workspaceApi.list() });
  protected readonly unverifiedJoins = computed(() => (this.existing.value() as DatasetWithJoins | undefined)?.unverifiedJoins ?? []);

  protected readonly draft = signal<Draft | null>(null);
  private readonly savedKey = signal<string | null>(null);
  protected readonly suggestions = signal<Record<number, DatasetSuggestion>>({});
  protected readonly suggestionErrors = signal<Record<number, string>>({});
  protected readonly baseLoading = signal(false);
  protected readonly validation = signal<Validation>({ state: 'idle', warnings: [], error: null });
  protected readonly pending = signal<'save' | 'publish' | 'unpublish' | 'delete' | null>(null);
  protected readonly actionError = signal<string | null>(null);
  protected readonly fieldQuery = signal('');
  /** Tables whose suggestion list was toggled (the base starts open, joined tables start closed). */
  protected readonly toggled = signal<ReadonlySet<string>>(new Set());

  protected readonly isNew = computed(() => this.datasetId() === null);
  protected readonly isCatalogReader = computed(() => this.auth.hasAnyRole(CATALOG_READERS));
  protected readonly writableWorkspaces = computed(() =>
    (this.workspaces.value() ?? []).filter((w) => canBuildDatasets(w.myRole, this.auth.roles())),
  );
  protected readonly myRole = computed(() => {
    if (this.isNew()) {
      const id = this.draft()?.workspaceId;
      return (this.workspaces.value() ?? []).find((w) => w.id === id)?.myRole ?? null;
    }
    return this.existing.value()?.myRole ?? null;
  });
  protected readonly readOnly = computed<string | null>(() => {
    const roles = this.auth.roles();
    if (this.isNew()) {
      const loaded = this.workspaces.value();
      if (!loaded) return null;
      return this.writableWorkspaces().length ? null : 'Creating a dataset needs catalog access and the Contributor or Admin role in a workspace.';
    }
    const ds = this.existing.value();
    return ds ? readOnlyReason(ds.myRole, roles, ds.status) : null;
  });
  protected readonly canEdit = computed(() => this.readOnly() === null);
  protected readonly canAdmin = computed(() => !this.isNew() && isWorkspaceAdmin(this.myRole(), this.auth.roles()));
  protected readonly canReport = computed(() => !this.isNew() && isContributor(this.myRole(), this.auth.roles()));

  protected readonly tree = computed(() => tableTree(this.draft()?.tables ?? []));
  protected readonly request = computed<DatasetRequest | null>(() => {
    const d = this.draft();
    return d ? buildRequest(d) : null;
  });
  protected readonly dirty = computed(() => {
    const r = this.request();
    return !!r && requestKey(r) !== this.savedKey();
  });
  protected readonly saveProblem = computed<string | null>(() => {
    const d = this.draft();
    if (!d || !d.tables.length) return 'Choose a base table';
    if (!d.workspaceId) return 'Choose a workspace';
    if (!d.name.trim()) return 'Give the dataset a name';
    if (!d.fields.some((f) => f.included)) return 'Include at least one field';
    const v = this.validation();
    if (v.state === 'invalid') return 'Fix the problem shown above';
    if (v.state === 'checking') return 'Checking…';
    return null;
  });
  protected readonly canSave = computed(() => this.canEdit() && this.dirty() && !this.saveProblem() && this.pending() === null);

  protected readonly fieldGroups = computed<FieldGroup[]>(() => {
    const d = this.draft();
    if (!d) return [];
    const q = this.fieldQuery().trim().toLowerCase();
    return this.tree().map(({ table, depth }) => {
      const all = d.fields.filter((f) => f.tableAlias === table.alias);
      const shown = q ? all.filter((f) => `${f.name} ${f.label} ${f.column}`.toLowerCase().includes(q)) : all;
      return { table, depth, fields: shown, included: all.filter((f) => f.included).length, total: all.length };
    });
  });
  protected readonly includedCount = computed(() => this.draft()?.fields.filter((f) => f.included).length ?? 0);

  private readonly validations = new Subject<DatasetRequest | null>();

  constructor() {
    const destroyRef = inject(DestroyRef);
    this.draft.set(emptyDraft(null));

    // An existing dataset: start from the saved state, offer the other columns of its tables.
    effect(() => {
      const ds = this.existing.value();
      if (!ds) return;
      untracked(() => {
        let draft = draftFromDataset(ds);
        const cache = this.suggestions();
        for (const t of draft.tables) {
          const s = cache[t.tableId];
          if (s) draft = withAvailableColumns(draft, t.tableId, s.fields);
        }
        this.draft.set(draft);
        this.savedKey.set(requestKey(buildRequest(draft)));
        this.validation.set({ state: 'idle', warnings: ds.warnings, error: null });
        if (this.isCatalogReader()) {
          for (const id of new Set(draft.tables.map((t) => t.tableId))) this.ensureSuggestion(id);
        }
      });
    });

    // A new dataset: default the workspace (query param, else the remembered one, else the first writable).
    effect(() => {
      const writable = this.writableWorkspaces();
      if (!this.isNew() || !writable.length) return;
      untracked(() => {
        const d = this.draft();
        if (!d || d.workspaceId) return;
        const wanted = [this.workspaceId(), this.context.current()].find((id) => writable.some((w) => w.id === id));
        this.draft.set({ ...d, workspaceId: wanted ?? writable[0].id });
      });
    });

    effect(() => {
      const name = this.existing.value()?.name;
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Datasets', url: '/datasets' },
          { label: this.isNew() ? 'New dataset' : (name ?? 'Dataset'), url: null },
        ]),
      );
    });

    // Live validation of every change (tables, joins, fields), debounced.
    this.validations
      .pipe(
        map((r) => (r ? { r, key: requestKey(r) } : null)),
        distinctUntilChanged((a, b) => a?.key === b?.key),
        tap((x) => {
          if (x) this.validation.update((v) => ({ ...v, state: 'checking' }));
        }),
        debounceTime(500),
        switchMap((x) =>
          !x
            ? of(null)
            : this.api.validate({ ...x.r, name: x.r.name || 'Untitled' }).pipe(
                map((result) => ({ ok: true as const, result })),
                catchError((e: unknown) => of({ ok: false as const, error: errorMessage(e), formulaErrors: this.formulaErrorsOf(e, x.r.calculatedFields ?? []) })),
              ),
        ),
        takeUntilDestroyed(destroyRef),
      )
      .subscribe((outcome) => {
        if (!outcome) {
          this.validation.set({ state: 'idle', warnings: [], error: null });
        } else if (outcome.ok) {
          this.validation.set({ state: 'ok', warnings: outcome.result.warnings, error: null });
          this.draft.update((d) => (d ? applyValidation(d, outcome.result) : d));
        } else {
          this.validation.set({ state: 'invalid', warnings: [], error: outcome.error, formulaErrors: outcome.formulaErrors });
        }
      });
    effect(() => {
      const r = this.request();
      const editable = this.canEdit();
      untracked(() => this.validations.next(editable && r && r.tables.length && r.workspaceId ? r : null));
    });
  }

  // ---- Suggestions -------------------------------------------------------------------------------------------

  private ensureSuggestion(tableId: number, then?: (s: DatasetSuggestion) => void): void {
    const cached = this.suggestions()[tableId];
    if (cached) {
      then?.(cached);
      return;
    }
    this.api.suggest(tableId).subscribe({
      next: (s) => {
        this.suggestions.update((all) => ({ ...all, [tableId]: s }));
        this.draft.update((d) => (d ? withAvailableColumns(d, tableId, s.fields) : d));
        then?.(s);
      },
      error: (e: unknown) => {
        this.suggestionErrors.update((all) => ({ ...all, [tableId]: errorMessage(e) }));
        this.baseLoading.set(false);
      },
    });
  }

  protected suggestionsFor(table: DraftTable): SuggestedJoin[] {
    const s = this.suggestions()[table.tableId];
    const d = this.draft();
    return s && d ? openSuggestions(d, table.alias, s.joins) : [];
  }

  protected isCollapsed(table: DraftTable): boolean {
    return (table.parentAlias === null) === this.toggled().has(table.alias);
  }

  protected toggleSuggestions(alias: string): void {
    this.toggled.update((set) => {
      const next = new Set(set);
      if (next.has(alias)) next.delete(alias);
      else next.add(alias);
      return next;
    });
  }

  // ---- Editing -----------------------------------------------------------------------------------------------

  private edit(change: (d: Draft) => Draft): void {
    this.actionError.set(null);
    this.draft.update((d) => (d ? change(d) : d));
  }

  protected setName(name: string): void {
    this.edit((d) => ({ ...d, name }));
  }

  protected setDescription(description: string): void {
    this.edit((d) => ({ ...d, description }));
  }

  protected setWorkspace(value: string): void {
    const id = Number(value);
    this.edit((d) => ({ ...d, workspaceId: id }));
    this.context.set(id);
  }

  pickBase(table: PickedTable | null): void {
    if (!table) return;
    this.baseLoading.set(true);
    this.ensureSuggestion(table.id, (s) => {
      this.baseLoading.set(false);
      this.edit((d) => withAvailableColumns(withBaseTable(d, s), s.tableId, s.fields));
    });
  }

  addJoin(parentAlias: string, join: SuggestedJoin): void {
    this.edit((d) => addSuggestedJoin(d, parentAlias, join));
    this.ensureSuggestion(join.tableId);
  }

  removeJoin(alias: string): void {
    this.edit((d) => removeTable(d, alias));
  }

  protected setJoinType(alias: string, joinType: JoinType): void {
    this.edit((d) => updateTable(d, alias, { joinType }));
  }

  openManualJoin(parentAlias: string): void {
    const d = this.draft();
    if (!d) return;
    const data: ManualJoinData = {
      parentAlias,
      // No table can be joined below a FULL OUTER joined one.
      parents: d.tables.filter((t) => t.joinType !== 'FULL').map((t) => ({
        alias: t.alias,
        label: `${t.alias} (${t.schema}.${t.table})`,
        columns: d.fields.filter((f) => f.tableAlias === t.alias).map((f) => f.column),
      })),
    };
    this.dialogs
      .open<ManualJoin, ManualJoinData, ManualJoinDialogComponent>(ManualJoinDialogComponent, data, { width: '560px' })
      .closed.subscribe((join) => {
        if (!join) return;
        this.suggestions.update((all) => ({ ...all, [join.child.tableId]: all[join.child.tableId] ?? join.child }));
        this.edit((x) => addManualJoin(x, join));
      });
  }

  setField(field: DraftField, patch: FieldPatch): void {
    this.edit((d) => updateField(d, fieldKey(field), patch));
  }

  protected setRole(field: DraftField, role: string): void {
    const r = role as FieldRole;
    // A measure needs an aggregation; a dimension has none.
    const aggregation: Aggregation =
      r === 'MEASURE' ? (field.aggregation !== 'NONE' ? field.aggregation : field.dataType === 'NUMBER' ? 'SUM' : 'COUNT') : 'NONE';
    this.setField(field, { role: r, aggregation });
  }

  protected setAggregation(field: DraftField, value: string): void {
    this.setField(field, { aggregation: value as Aggregation });
  }

  protected setFormat(field: DraftField, value: string): void {
    this.setField(field, { format: value as FieldFormat });
  }

  setGroupIncluded(alias: string, included: boolean): void {
    this.edit((d) => setTableIncluded(d, alias, included));
  }

  // ---- Calculated fields -------------------------------------------------------------------------------------

  /** Validation errors that point at a calculated field (`calculatedFields[i]…`), by its name. */
  private formulaErrorsOf(error: unknown, sent: readonly { name: string }[]): Record<string, ApiFieldError> {
    const out: Record<string, ApiFieldError> = {};
    for (const e of apiFieldErrors(error)) {
      const i = calcIndex(e.path);
      const name = i !== null ? sent[i]?.name : null;
      if (name && !out[name]) out[name] = e;
    }
    return out;
  }

  /** The error to show on a formula: from the live validation, else the one the server stored. */
  protected formulaError(c: DraftFormula): ApiFieldError | null {
    return this.validation().formulaErrors?.[c.name] ?? c.error;
  }

  /** Add (null) or edit a calculated field in the formula dialog; it is saved with the dataset. */
  editCalc(name: string | null): void {
    const d = this.draft();
    if (!d || !this.canEdit()) return;
    const list = d.calculatedFields;
    const index = name === null ? list.length : list.findIndex((c) => c.name === name);
    const existing = name === null ? null : list[index];
    if (name !== null && !existing) return;
    const others = list.filter((c) => c.name !== name);
    const included = d.fields.filter((f) => f.included);
    const request = buildRequest(d);
    const data: FormulaDialogData = {
      mode: 'dataset',
      formula: existing
        ? { name: existing.name, label: existing.label, description: existing.description, expression: existing.expression, role: existing.role, aggregation: existing.aggregation, format: existing.format }
        : null,
      takenNames: [...included.map((f) => f.name), ...others.map((c) => c.name)],
      fields: [
        ...included.filter((f) => f.access !== 'HIDDEN').map((f) => ({ name: f.name, label: f.label, dataType: f.dataType })),
        ...others.map((c) => ({ name: c.name, label: c.label, dataType: c.dataType, calculated: true })),
      ],
      check: datasetFormulaChecker((r) => this.api.validate(r), request, others.map(formulaRequest), index),
    };
    this.dialogs
      .open<FormulaDraft, FormulaDialogData>(FormulaDialogComponent, data, { width: '680px' })
      .closed.subscribe((result) => {
        if (result) this.edit((x) => putFormula(x, name, result));
      });
  }

  removeCalc(name: string): void {
    this.edit((d) => removeFormula(d, name));
  }

  // ---- Actions -----------------------------------------------------------------------------------------------

  save(): void {
    const request = this.request();
    if (!request || !this.canSave()) return;
    this.pending.set('save');
    const id = this.datasetId();
    if (id === null) {
      this.api.create(request).subscribe({
        next: (newId) => {
          this.pending.set(null);
          this.savedKey.set(requestKey(request));
          this.toast.success(`Dataset “${request.name}” created.`);
          void this.router.navigate(['/datasets', newId], { replaceUrl: true });
        },
        error: () => this.pending.set(null),
      });
    } else {
      this.api.update(id, request).subscribe({
        next: () => {
          this.pending.set(null);
          this.savedKey.set(requestKey(request));
          this.toast.success('Dataset saved.');
          this.existing.reload();
        },
        error: () => this.pending.set(null),
      });
    }
  }

  publish(publish: boolean): void {
    const id = this.datasetId();
    if (id === null) return;
    this.pending.set(publish ? 'publish' : 'unpublish');
    if (publish) {
      // Unverified joins: the publisher asks for an acknowledgement (409) before publishing.
      void this.publisher.publish(id, this.existing.value()?.name ?? 'Dataset').then((ok) => {
        this.pending.set(null);
        if (ok) this.toast.success('Dataset published: viewers can now build on it.');
        this.existing.reload();
      });
      return;
    }
    this.api.unpublish(id).subscribe({
      next: () => {
        this.pending.set(null);
        this.toast.success('Dataset is a draft again.');
        this.existing.reload();
      },
      error: () => this.pending.set(null),
    });
  }

  async remove(): Promise<void> {
    const ds = this.existing.value();
    if (!ds) return;
    const ok = await this.dialogs.confirm({
      title: `Delete “${ds.name}”?`,
      message: 'The dataset is deleted for everyone. Reports that use it must be deleted or moved first.',
      confirmLabel: 'Delete dataset',
      danger: true,
    });
    if (!ok) return;
    this.pending.set('delete');
    this.actionError.set(null);
    this.api.delete(ds.id, { silent: true }).subscribe({
      next: () => {
        this.toast.success(`“${ds.name}” deleted.`);
        void this.router.navigate(['/datasets']);
      },
      error: (e: unknown) => {
        this.pending.set(null);
        const message = errorMessage(e);
        this.actionError.set(message);
        this.toast.error(message, 'Could not delete the dataset');
      },
    });
  }

  protected workspaceName(id: number | null): string {
    return (this.workspaces.value() ?? []).find((w) => w.id === id)?.name ?? (id ? `Workspace ${id}` : '');
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && (error.isNotFound || error.isForbidden);
  }
}
