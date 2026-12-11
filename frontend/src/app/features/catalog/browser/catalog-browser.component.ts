import { ScrollingModule } from '@angular/cdk/scrolling';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  numberAttribute,
  signal,
  untracked,
} from '@angular/core';
import { rxResource, takeUntilDestroyed, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink, RouterLinkActive } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SchemaView, TableSummary } from '@core/api/models';
import { ConnectionChipComponent } from '@features/data-sources/connection-chip.component';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { Subscription, debounceTime } from 'rxjs';
import { DescriptionComponent } from '../description.component';
import { objectTypeIcon, objectTypeLabel } from '../object-type';
import { isVirtualSchema } from '@features/virtual-tables/virtual-table-meta';
import { SchemaCache } from '../schema-cache.service';

const PAGE_SIZE = 200;

export interface SchemaGroup {
  connectionId: number | null;
  connectionName: string | null;
  connectionType: string | null;
  schemas: SchemaView[];
}

/** Schemas grouped by their data connection, in first-seen order. */
export function groupByConnection(schemas: readonly SchemaView[]): SchemaGroup[] {
  const groups: SchemaGroup[] = [];
  for (const s of schemas) {
    const id = s.connectionId ?? null;
    let group = groups.find((g) => g.connectionId === id);
    if (!group) {
      group = { connectionId: id, connectionName: s.connectionName ?? null, connectionType: s.connectionType ?? null, schemas: [] };
      groups.push(group);
    }
    group.schemas.push(s);
  }
  return groups;
}

function optionalNumber(v: unknown): number | undefined {
  return v === undefined || v === null || v === '' || Number.isNaN(Number(v)) ? undefined : Number(v);
}
const ROW_HEIGHT = 36;

/**
 * Schema list on the left, the selected schema's tables on the right. Tables are virtualised and fetched page by
 * page as the user scrolls; the name filter runs on the server.
 */
@Component({
  selector: 'eb-catalog-browser',
  imports: [
    ScrollingModule,
    RouterLink,
    RouterLinkActive,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    DescriptionComponent,
    CountPipe,
    ConnectionChipComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './catalog-browser.component.html',
  styleUrl: './catalog-browser.component.scss',
})
export class CatalogBrowserComponent {
  private readonly api = inject(CatalogApi);
  private readonly schemaCache = inject(SchemaCache);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly router = inject(Router);

  /** Route parameter; absent on /catalog. */
  readonly schemaId = input<number | undefined, unknown>(undefined, {
    transform: (v: unknown) => (v === undefined || v === null || v === '' ? undefined : numberAttribute(v)),
  });

  /** Query parameter ?connectionId=: only that connection's schemas. */
  readonly connectionId = input<number | undefined, unknown>(undefined, { transform: optionalNumber });

  protected readonly rowHeight = ROW_HEIGHT;
  protected readonly schemas = rxResource({ loader: () => this.schemaCache.schemas() });
  protected readonly schemaFilter = signal('');
  /** The connections that own schemas (for the filter), when there is more than one. */
  protected readonly connections = computed(() => {
    const groups = groupByConnection(this.schemas.value() ?? []).filter((g) => g.connectionId !== null);
    return groups.length > 1 || this.connectionId() !== undefined ? groups : [];
  });
  protected readonly visibleSchemas = computed(() => {
    const q = this.schemaFilter().trim().toLowerCase();
    const connection = this.connectionId();
    const list = (this.schemas.value() ?? []).filter((s) => connection === undefined || s.connectionId === connection);
    return q ? list.filter((s) => s.name.toLowerCase().includes(q)) : list;
  });
  protected readonly schemaGroups = computed(() => groupByConnection(this.visibleSchemas()));
  protected readonly selected = computed(() => (this.schemas.value() ?? []).find((s) => s.id === this.schemaId()) ?? null);
  protected readonly totals = computed(() =>
    (this.schemas.value() ?? []).reduce((acc, s) => ({ tables: acc.tables + s.tables, views: acc.views + s.views }), {
      tables: 0,
      views: 0,
    }),
  );

  protected readonly tableFilter = signal('');
  private readonly debouncedFilter = toSignal(toObservable(this.tableFilter).pipe(debounceTime(250)), {
    initialValue: '',
  });
  protected readonly rows = signal<TableSummary[]>([]);
  protected readonly total = signal<number | null>(null);
  protected readonly loading = signal(false);
  protected readonly loadError = signal<unknown>(null);
  private nextPage = 0;
  private request: Subscription | null = null;
  private current: { id: number | undefined; filter: string } = { id: undefined, filter: '' };

  protected readonly typeLabel = objectTypeLabel;
  protected readonly isVirtualSchema = isVirtualSchema;
  protected readonly typeIcon = objectTypeIcon;

  constructor() {
    effect(() => {
      const id = this.schemaId();
      const filter = this.debouncedFilter();
      untracked(() => this.reset(id, filter));
    });
    effect(() => {
      const schema = this.selected();
      untracked(() =>
        this.breadcrumbs.set(
          schema
            ? [
                { label: 'Data catalog', url: '/catalog' },
                { label: schema.name, url: null },
              ]
            : [{ label: 'Data catalog', url: null }],
        ),
      );
    });
    inject(DestroyRef).onDestroy(() => this.request?.unsubscribe());
  }

  protected chooseConnection(value: string): void {
    void this.router.navigate(['/catalog'], { queryParams: { connectionId: value || null } });
  }

  protected onScrolled(index: number, viewportRows = 30): void {
    if (index + viewportRows + 40 >= this.rows().length) {
      this.loadMore();
    }
  }

  protected retry(): void {
    this.loadError.set(null);
    this.loadMore();
  }

  protected trackById(_: number, row: TableSummary): number {
    return row.id;
  }

  private reset(id: number | undefined, filter: string): void {
    this.request?.unsubscribe();
    this.current = { id, filter };
    this.rows.set([]);
    this.total.set(null);
    this.loadError.set(null);
    this.loading.set(false);
    this.nextPage = 0;
    if (id !== undefined) {
      this.loadMore();
    }
  }

  private loadMore(): void {
    const { id, filter } = this.current;
    const total = this.total();
    if (id === undefined || this.loading() || this.loadError() || (total !== null && this.rows().length >= total)) {
      return;
    }
    this.loading.set(true);
    this.request = this.api.tables(id, filter, this.nextPage, PAGE_SIZE).subscribe({
      next: (page) => {
        this.rows.update((rows) => [...rows, ...page.items]);
        this.total.set(page.total);
        this.nextPage++;
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.loadError.set(error);
        this.loading.set(false);
      },
    });
  }
}
