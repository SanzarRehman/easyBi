import { ConnectionChipComponent } from '@features/data-sources/connection-chip.component';
import { TitleCasePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  numberAttribute,
  signal,
  untracked,
} from '@angular/core';
import { rxResource, toSignal } from '@angular/core/rxjs-interop';
import { Title } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { ConstraintView, TableDetail } from '@core/api/models';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AuthService } from '@core/auth/auth.service';
import { AI_DESCRIPTION_ADMINS, VIRTUAL_TABLE_READERS } from '@core/auth/roles';
import { DescriptionReviewComponent } from '@features/ai/descriptions/description-review.component';
import { TermChipsComponent } from '@features/glossary/term-chips.component';
import { PROFILERS } from '@core/graph/graph-roles';
import { TableLineageComponent } from '@features/graph/lineage/table-lineage.component';
import { ProfilePanelComponent } from '@features/graph/profile/profile-panel.component';
import { ApiError } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { AgoPipe, BytesPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { catchError, map, of } from 'rxjs';
import { DescriptionComponent } from '../description.component';
import { objectTypeIcon, objectTypeLabel } from '../object-type';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { isVirtualObject } from '@features/virtual-tables/virtual-table-meta';
import { PreviewPanelComponent } from '../preview/preview-panel.component';
import { SchemaCache } from '../schema-cache.service';

export type TableTab = 'columns' | 'keys' | 'relationships' | 'definition' | 'preview' | 'lineage' | 'profile';
const TABS: readonly TableTab[] = ['columns', 'keys', 'relationships', 'definition', 'preview', 'lineage', 'profile'];

const CONSTRAINT_LABELS: Record<string, string> = {
  PRIMARY_KEY: 'Primary key',
  FOREIGN_KEY: 'Foreign key',
  UNIQUE: 'Unique',
  CHECK: 'Check',
};

/** One table or view: columns, keys and indexes, relationships both ways, view definition, governed preview. */
@Component({
  selector: 'eb-table-detail',
  imports: [
    ConnectionChipComponent,
    RouterLink,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    TabsComponent,
    DescriptionComponent,
    PreviewPanelComponent,
    DescriptionReviewComponent,
    TermChipsComponent,
    TableLineageComponent,
    ProfilePanelComponent,
    AgoPipe,
    BytesPipe,
    CountPipe,
    DateTimePipe,
    TitleCasePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './table-detail.component.html',
  styleUrl: './table-detail.component.scss',
})
export class TableDetailComponent {
  private readonly api = inject(CatalogApi);
  private readonly router = inject(Router);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly title = inject(Title);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly auth = inject(AuthService);

  /** Route parameter and query parameters. */
  readonly tableId = input.required<number, unknown>({ transform: numberAttribute });
  readonly tab = input<string | undefined>();
  readonly column = input<string | undefined>();

  protected readonly detail = rxResource({
    request: () => this.tableId(),
    loader: ({ request }) => this.api.table(request),
  });
  private readonly schemaIds = toSignal(
    inject(SchemaCache)
      .schemas()
      .pipe(
        map((list) => new Map(list.map((s) => [s.name, s.id]))),
        catchError(() => of(new Map<string, number>())),
      ),
    { initialValue: new Map<string, number>() },
  );

  protected readonly activeTab = computed<TableTab>(() => {
    const tab = this.tab() as TableTab | undefined;
    const detail = this.detail.value();
    if (tab === 'definition' && detail && !detail.viewDefinition) return 'columns';
    if (tab === 'profile' && (!this.canProfile() || this.isVirtual())) return 'columns';
    return tab && TABS.includes(tab) ? tab : 'columns';
  });

  protected readonly outgoing = computed(() => (this.detail.value()?.constraints ?? []).filter((c) => c.type === 'FOREIGN_KEY'));
  protected readonly keys = computed(() => (this.detail.value()?.constraints ?? []).filter((c) => c.type !== 'FOREIGN_KEY'));
  protected readonly tabs = computed<TabItem[]>(() => {
    const d = this.detail.value();
    const items: TabItem[] = [
      { id: 'columns', label: 'Columns', count: d?.columns.length ?? null },
      { id: 'keys', label: 'Keys & indexes', count: d ? this.keys().length + d.indexes.length : null },
      { id: 'relationships', label: 'Relationships', count: d ? this.outgoing().length + d.referencedBy.length : null },
    ];
    if (d?.viewDefinition) {
      items.push({ id: 'definition', label: 'Definition' });
    }
    items.push({ id: 'preview', label: 'Data preview' });
    items.push({ id: 'lineage', label: 'Lineage' });
    if (this.canProfile() && !this.isVirtual()) items.push({ id: 'profile', label: 'Profile' });
    return items;
  });

  /** A custom SQL table (schema easybi_virtual): no profile, and a link to its SQL for those who may read it. */
  protected readonly isVirtual = computed(() => {
    const t = this.detail.value()?.table;
    return !!t && isVirtualObject(t.objectType, t.schema);
  });
  private readonly virtualTables = inject(VirtualTableApi);
  /** The custom SQL table behind this catalog table (readers of custom SQL only). */
  protected readonly virtualTable = rxResource({
    request: () => {
      const t = this.detail.value()?.table;
      return t && this.isVirtual() && this.auth.hasAnyRole(VIRTUAL_TABLE_READERS) ? { tableId: t.id, connectionId: t.connectionId ?? null } : undefined;
    },
    loader: ({ request }) =>
      this.virtualTables.list(request!.connectionId).pipe(
        map((list) => list.find((v) => v.catalogTableId === request!.tableId) ?? null),
        catchError(() => of(null)),
      ),
  });

  /** Profiles bypass row policies: stewards and admins only (wave 6). */
  protected readonly canProfile = computed(() => this.auth.hasAnyRole(PROFILERS));
  private readonly ai = inject(AiStatusService);
  private readonly isDescriber = computed(() => this.auth.hasAnyRole(AI_DESCRIPTION_ADMINS));
  /** Admins review AI descriptions here, and generate them when the assistant is on. */
  protected readonly showAiAction = computed(() => {
    const d = this.detail.value();
    if (!d || !this.isDescriber()) return false;
    return this.ai.canDescribe() || this.aiPending() || (d.table.aiStatus ?? d.aiStatus) === 'APPROVED';
  });
  private readonly aiPending = computed(() => {
    const d = this.detail.value();
    return (d?.table.aiStatus ?? d?.aiStatus) === 'SUGGESTED' || !!d?.columns.some((c) => c.aiStatus === 'SUGGESTED');
  });
  protected readonly aiActionLabel = computed(() => {
    const d = this.detail.value();
    const status = d?.table.aiStatus ?? d?.aiStatus;
    if (this.aiPending()) return 'Review AI description';
    return status === 'APPROVED' ? 'AI description' : 'Generate description';
  });
  protected readonly showAi = signal(false);

  protected readonly typeLabel = objectTypeLabel;
  protected readonly typeIcon = objectTypeIcon;
  protected readonly constraintLabel = (type: string) => CONSTRAINT_LABELS[type] ?? type;

  constructor() {
    effect(() => {
      const d = this.detail.value();
      const schemaId = this.schemaIds().get(d?.table.schema ?? '');
      untracked(() => {
        if (d) {
          this.breadcrumbs.set([
            { label: 'Data catalog', url: '/catalog' },
            { label: d.table.schema, url: schemaId ? `/catalog/schemas/${schemaId}` : null },
            { label: d.table.name, url: null },
          ]);
          this.title.setTitle(`${d.table.schema}.${d.table.name} · EasyBI`);
        }
      });
    });
    // Coming from a column search hit: scroll the column into view once the table has loaded.
    effect(() => {
      const column = this.column();
      if (column && this.detail.value() && this.activeTab() === 'columns') {
        setTimeout(() => {
          const row = this.host.nativeElement.querySelector<HTMLElement>(`[data-column="${CSS.escape(column)}"]`);
          row?.scrollIntoView({ block: 'center' });
        });
      }
    });
  }

  selectTab(tab: string): void {
    void this.router.navigate([], {
      queryParams: { tab: tab === 'columns' ? null : tab, column: null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }

  protected schemaLink(detail: TableDetail): (string | number)[] | null {
    const id = this.schemaIds().get(detail.table.schema);
    return id ? ['/catalog/schemas', id] : null;
  }

  protected refName(constraint: ConstraintView): string {
    // canonical ids look like "<source>/<schema>/<table>"
    const parts = (constraint.refTableCanonicalId ?? '').split('/');
    return parts.length >= 3 ? `${parts[parts.length - 2]}.${parts[parts.length - 1]}` : constraint.refTableCanonicalId ?? '—';
  }
}
