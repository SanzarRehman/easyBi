import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { RelationshipApi } from '@core/api/graph-api.service';
import { REL_METHODS, REL_STATES, RelMethod, RelState, RelationshipItem, RelationshipQuery } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { RELATIONSHIP_REVIEWERS } from '@core/graph/graph-roles';
import { PendingRelationships } from '@core/graph/pending-relationships.service';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { MetadataIoMenuComponent } from '@features/metadata-io/shortcut/metadata-io-menu.component';
import { Observable, catchError, firstValueFrom, forkJoin, map, of } from 'rxjs';
import {
  CARDINALITY_SHORT,
  CARDINALITY_LABELS,
  METHOD_LABELS,
  STATE_LABELS,
  STATE_TONES,
  confidencePct,
  evidenceLines,
} from '../graph-labels';
import { RelationshipDialogComponent, RelationshipDialogData } from './relationship-dialog.component';
import { ReviewNoteData, ReviewNoteDialogComponent } from './review-note-dialog.component';

const PAGE_SIZE = 50;
export const CONFIDENCE_STEPS: readonly number[] = [0.3, 0.5, 0.75, 0.9];

function optionalNumber(value: unknown): number | null {
  if (value === null || value === undefined || value === '') return null;
  const n = Number(value);
  return Number.isFinite(n) ? n : null;
}

/** `?state=` absent: pending review (what a reviewer opens the page for); `ALL`: every state. */
export function stateFilter(value: string | null | undefined): RelState | null {
  if (!value) return 'PENDING_REVIEW';
  return REL_STATES.includes(value as RelState) ? (value as RelState) : null;
}

export function isUnreviewed(rel: Pick<RelationshipItem, 'state'>): boolean {
  return rel.state === 'PENDING_REVIEW' || rel.state === 'INFERRED';
}

/**
 * Relationship review (/catalog/relationships): filters (state, method, minimum confidence, table), the list with
 * source → target columns, cardinality, method, confidence, state and evidence. Reviewers approve, reject (with a
 * note), edit, create by hand, delete hand-made ones and approve or reject a selection at once.
 */
@Component({
  selector: 'eb-relationships',
  imports: [
    RouterLink,
    TablePickerComponent,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    MetadataIoMenuComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './relationships.component.html',
  styleUrl: './relationships.component.scss',
})
export class RelationshipsComponent {
  private readonly api = inject(RelationshipApi);
  private readonly catalog = inject(CatalogApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly pending = inject(PendingRelationships);

  /** Query parameters. */
  readonly state = input<string | undefined>();
  readonly method = input<string | undefined>();
  readonly tableId = input<number | null, unknown>(null, { transform: optionalNumber });
  /** Search on schema.table and column names (`?q=`). */
  readonly q = input<string | undefined>();
  readonly minConfidence = input<number | null, unknown>(null, { transform: optionalNumber });
  readonly page = input<number, unknown>(0, { transform: (v: unknown) => Math.max(0, optionalNumber(v) ?? 0) });

  protected readonly states = REL_STATES;
  protected readonly methods = REL_METHODS;
  protected readonly confidenceSteps = CONFIDENCE_STEPS;
  protected readonly stateLabels = STATE_LABELS;
  protected readonly stateTones = STATE_TONES;
  protected readonly methodLabels = METHOD_LABELS;
  protected readonly cardShort = CARDINALITY_SHORT;
  protected readonly cardLabels = CARDINALITY_LABELS;
  protected readonly pct = confidencePct;
  protected readonly evidence = evidenceLines;
  protected readonly pendingCount = this.pending.count;

  protected readonly isReviewer = computed(() => this.auth.hasAnyRole(RELATIONSHIP_REVIEWERS));
  protected readonly stateValue = computed(() => stateFilter(this.state()));
  protected readonly methodValue = computed(() => (REL_METHODS.includes(this.method() as RelMethod) ? (this.method() as RelMethod) : null));

  private readonly query = computed<RelationshipQuery>(() => ({
    state: this.stateValue(),
    method: this.methodValue(),
    tableId: this.tableId(),
    q: this.q()?.trim() || null,
    minConfidence: this.minConfidence(),
    page: this.page(),
    size: PAGE_SIZE,
  }));
  protected readonly list = rxResource({ request: () => this.query(), loader: ({ request }) => this.api.list(request) });

  /** The table of the `tableId` filter, for the picker (its name comes from the catalog). */
  private readonly filterTable = rxResource({
    request: () => this.tableId() ?? undefined,
    loader: ({ request }) =>
      this.catalog.table(request).pipe(
        map((d) => ({ id: d.table.id, schema: d.table.schema, name: d.table.name }) as PickedTable),
        catchError(() => of({ id: request, schema: '', name: `table ${request}` } as PickedTable)),
      ),
  });
  protected readonly pickedTable = computed(() => (this.tableId() === null ? null : (this.filterTable.value() ?? null)));

  protected readonly selected = signal<ReadonlySet<number>>(new Set());
  protected readonly busy = signal<ReadonlySet<number>>(new Set());
  protected readonly bulkBusy = signal(false);

  protected readonly items = computed(() => this.list.value()?.items ?? []);
  /** Bulk review is for relationships nobody reviewed yet (pending or inferred). */
  protected readonly selectable = computed(() => this.items().filter((r) => isUnreviewed(r)));
  protected readonly allSelected = computed(() => {
    const ids = this.selectable().map((r) => r.id);
    return ids.length > 0 && ids.every((id) => this.selected().has(id));
  });
  protected readonly selectedItems = computed(() => this.items().filter((r) => this.selected().has(r.id)));
  protected readonly range = computed(() => {
    const page = this.list.value();
    if (!page || !page.total) return null;
    const from = page.page * page.size + 1;
    return { from, to: Math.min(page.total, from + page.items.length - 1), total: page.total, last: (page.page + 1) * page.size >= page.total };
  });

  constructor() {
    this.pending.ensureLoaded();
    // A new page or filter starts with nothing selected.
    effect(() => {
      this.list.value();
      untracked(() => this.selected.set(new Set()));
    });
  }

  // ---- Filters (kept in the URL) --------------------------------------------------------------------------------

  setFilter(patch: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: { ...patch, page: null }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  setPage(page: number): void {
    void this.router.navigate([], { queryParams: { page: page || null }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private searchTimer: ReturnType<typeof setTimeout> | null = null;

  /** Typing in the search box: the URL (and the list) follow 300 ms after the last key. */
  search(text: string): void {
    if (this.searchTimer) clearTimeout(this.searchTimer);
    this.searchTimer = setTimeout(() => {
      this.searchTimer = null;
      this.setFilter({ q: text.trim() || null });
    }, 300);
  }

  pickTable(table: PickedTable | null): void {
    this.setFilter({ tableId: table?.id ?? null });
  }

  clearFilters(): void {
    void this.router.navigate([], { queryParams: { state: 'ALL' }, replaceUrl: true });
  }

  // ---- Selection ----------------------------------------------------------------------------------------------

  toggle(id: number, on: boolean): void {
    this.selected.update((s) => {
      const next = new Set(s);
      if (on) next.add(id);
      else next.delete(id);
      return next;
    });
  }

  toggleAll(on: boolean): void {
    this.selected.set(on ? new Set(this.selectable().map((r) => r.id)) : new Set());
  }

  protected isBusy(id: number): boolean {
    return this.busy().has(id);
  }

  private setBusy(id: number, on: boolean): void {
    this.busy.update((s) => {
      const next = new Set(s);
      if (on) next.add(id);
      else next.delete(id);
      return next;
    });
  }

  // ---- Review actions -----------------------------------------------------------------------------------------

  approve(rel: RelationshipItem): void {
    this.run(rel, this.api.approve(rel.id), 'Relationship approved.');
  }

  async reject(rel: RelationshipItem): Promise<void> {
    const note = await this.askNote({
      title: 'Reject this relationship?',
      message: `${this.label(rel)} will not be suggested again, also after later scans.`,
      confirmLabel: 'Reject',
      danger: true,
      placeholder: 'Why is this join wrong? (helps the next reviewer)',
    });
    if (note === undefined) return;
    this.run(rel, this.api.reject(rel.id, note || null), 'Relationship rejected.');
  }

  async remove(rel: RelationshipItem): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Delete this relationship?',
      message: `${this.label(rel)} was defined by hand. Join paths stop using it.`,
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    this.run(rel, this.api.delete(rel.id), 'Relationship deleted.');
  }

  async edit(rel: RelationshipItem): Promise<void> {
    const saved = await this.openDialog({ relationship: rel });
    if (saved) this.changed('Relationship saved.');
  }

  async create(): Promise<void> {
    const saved = await this.openDialog({ source: this.pickedTable() });
    if (saved) this.changed('Relationship created.');
  }

  async bulk(action: 'approve' | 'reject'): Promise<void> {
    const items = this.selectedItems();
    if (!items.length) return;
    const n = items.length;
    const note = await this.askNote({
      title: `${action === 'approve' ? 'Approve' : 'Reject'} ${n} relationship${n === 1 ? '' : 's'}?`,
      message:
        action === 'approve'
          ? 'They become verified: join paths and dataset publishing trust them.'
          : 'They will not be suggested again, also after later scans.',
      confirmLabel: action === 'approve' ? `Approve ${n}` : `Reject ${n}`,
      danger: action === 'reject',
    });
    if (note === undefined) return;
    this.bulkBusy.set(true);
    const calls = items.map((r) =>
      (action === 'approve' ? this.api.approve(r.id, note || null, { silent: true }) : this.api.reject(r.id, note || null, { silent: true })).pipe(
        map(() => true),
        catchError(() => of(false)),
      ),
    );
    const results = await firstValueFrom(forkJoin(calls));
    this.bulkBusy.set(false);
    const ok = results.filter(Boolean).length;
    const failed = results.length - ok;
    const verb = action === 'approve' ? 'approved' : 'rejected';
    if (failed) {
      this.toast.error(`${ok} ${verb}, ${failed} could not be changed (they may have changed meanwhile).`, 'Some reviews failed');
    } else {
      this.toast.success(`${ok} relationship${ok === 1 ? '' : 's'} ${verb}.`);
    }
    this.selected.set(new Set());
    this.reloadAll();
  }

  private run(rel: RelationshipItem, call: Observable<unknown>, message: string): void {
    this.setBusy(rel.id, true);
    call.subscribe({
      next: () => {
        this.setBusy(rel.id, false);
        this.changed(message);
      },
      // The interceptor shows the server's message as a toast.
      error: () => this.setBusy(rel.id, false),
    });
  }

  private changed(message: string): void {
    this.toast.success(message);
    this.reloadAll();
  }

  private reloadAll(): void {
    this.list.reload();
    this.pending.refresh();
  }

  private async askNote(data: ReviewNoteData): Promise<string | undefined> {
    const ref = this.dialogs.open<string | undefined, ReviewNoteData, ReviewNoteDialogComponent>(ReviewNoteDialogComponent, data, { width: '460px' });
    return firstValueFrom(ref.closed);
  }

  private async openDialog(data: RelationshipDialogData): Promise<RelationshipItem | undefined> {
    const ref = this.dialogs.open<RelationshipItem, RelationshipDialogData, RelationshipDialogComponent>(RelationshipDialogComponent, data, {
      width: '620px',
    });
    return firstValueFrom(ref.closed);
  }

  protected label(rel: RelationshipItem): string {
    return `${rel.source.table}(${rel.source.columns.join(', ')}) → ${rel.target.table}(${rel.target.columns.join(', ')})`;
  }

  protected canApprove(rel: RelationshipItem): boolean {
    return rel.state !== 'VERIFIED';
  }

  protected canReject(rel: RelationshipItem): boolean {
    return rel.state !== 'REJECTED';
  }

  protected readonly unreviewed = isUnreviewed;

  protected canDelete(rel: RelationshipItem): boolean {
    return rel.method === 'HUMAN_DEFINED';
  }

  protected errorText(e: unknown): string {
    return errorMessage(e);
  }
}
