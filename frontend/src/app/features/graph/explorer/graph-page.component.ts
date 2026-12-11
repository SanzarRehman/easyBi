import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { GraphNode, LineageType } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { RELATIONSHIP_REVIEWERS } from '@core/graph/graph-roles';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { catchError, map, of } from 'rxjs';
import { GraphCanvasComponent } from '../graph-canvas.component';
import { nodeKind, nodeLink, nodeTitle } from '../graph-chart';
import { isGraphUnavailable } from '../graph-labels';
import { JoinPathComponent } from '../join-path/join-path.component';
import { GraphStatusCardComponent } from './graph-status-card.component';

export type GraphTab = 'explore' | 'join-path';
export const HOPS: readonly number[] = [1, 2, 3];

type Centre = { uid: string } | { type: LineageType; id: number };

function optionalNumber(value: unknown): number | null {
  const n = Number(value);
  return value === null || value === undefined || value === '' || !Number.isFinite(n) || n <= 0 ? null : n;
}

/**
 * Graph explorer (/catalog/graph): the neighbourhood of a table (click a node to re-centre), the graph status with
 * a rebuild for reviewers, and the join path finder (?tab=join-path). When Neo4j is down the explorer says so;
 * join paths and lineage keep working through the catalog.
 */
@Component({
  selector: 'eb-graph-page',
  imports: [
    RouterLink,
    TablePickerComponent,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    TabsComponent,
    GraphCanvasComponent,
    GraphStatusCardComponent,
    JoinPathComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './graph-page.component.html',
  styleUrl: './graph-page.component.scss',
})
export class GraphPageComponent {
  private readonly api = inject(GraphApi);
  private readonly catalog = inject(CatalogApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  /** Query parameters. */
  readonly tab = input<string | undefined>();
  readonly table = input<number | null, unknown>(null, { transform: optionalNumber });
  readonly from = input<number | null, unknown>(null, { transform: optionalNumber });
  readonly to = input<number | null, unknown>(null, { transform: optionalNumber });

  protected readonly tabs: TabItem[] = [
    { id: 'explore', label: 'Explore' },
    { id: 'join-path', label: 'Join paths' },
  ];
  protected readonly activeTab = computed<GraphTab>(() => (this.tab() === 'join-path' ? 'join-path' : 'explore'));
  protected readonly isReviewer = computed(() => this.auth.hasAnyRole(RELATIONSHIP_REVIEWERS));

  protected readonly status = rxResource({ loader: () => this.api.status() });
  protected readonly graphDown = computed(() => {
    const s = this.status.value();
    return !!s && (!s.enabled || !s.available);
  });

  protected readonly hopsOptions = HOPS;
  protected readonly hops = signal(1);
  /** The node in the middle: a table from the URL or picker, or any node the user clicked. */
  protected readonly centre = signal<Centre | null>(null);
  protected readonly picked = signal<PickedTable | null>(null);

  protected readonly hood = rxResource({
    request: () => {
      const centre = this.centre();
      return centre ? { centre, hops: this.hops() } : undefined;
    },
    loader: ({ request }) => this.api.neighbourhood(request!.centre, request!.hops),
  });
  protected readonly hoodUnavailable = computed(() => isGraphUnavailable(this.hood.error()));
  protected readonly neighbours = computed(() => {
    const h = this.hood.value();
    return h ? h.nodes.filter((n) => n.uid !== h.root.uid) : [];
  });

  protected readonly kind = nodeKind;
  protected readonly title = nodeTitle;
  protected readonly link = nodeLink;

  constructor() {
    effect(() => {
      const id = this.table();
      untracked(() => {
        if (!id) return;
        this.centre.set({ type: 'TABLE', id });
        this.catalog
          .table(id)
          .pipe(
            map((d) => ({ id: d.table.id, schema: d.table.schema, name: d.table.name }) as PickedTable),
            catchError(() => of(null)),
          )
          .subscribe((t) => this.picked.set(t));
      });
    });
  }

  selectTab(tab: string): void {
    void this.router.navigate([], { queryParams: { tab: tab === 'explore' ? null : tab }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  pickTable(table: PickedTable | null): void {
    this.picked.set(table);
    void this.router.navigate([], { queryParams: { table: table?.id ?? null }, queryParamsHandling: 'merge', replaceUrl: true });
    if (!table) this.centre.set(null);
  }

  /** Re-centre on a node (graph click or the list). */
  recentre(uid: string): void {
    if (uid === this.hood.value()?.root.uid) return;
    this.centre.set({ uid });
  }

  protected nodeLabel(node: GraphNode): string {
    return `${nodeKind(node)} ${nodeTitle(node)}`;
  }
}
