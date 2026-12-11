import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { WorkspaceView } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { CATALOG_READERS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { WorkspaceSwitcherComponent } from '@shared/workspace/workspace-switcher.component';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { canBuildDatasets, isContributor } from './dataset-permissions';
import { DatasetStatusComponent } from './dataset-status.component';

/** Datasets of the chosen workspace (or all), with search. VIEWERs only get published ones from the API. */
@Component({
  selector: 'eb-dataset-list',
  imports: [
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    WorkspaceSwitcherComponent,
    DatasetStatusComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dataset-list.component.html',
  styles: `
    .toolbar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-2);
      padding: var(--eb-space-3);
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    .search {
      flex: 1;
      min-width: 200px;
      max-width: 360px;
    }
    .pad {
      padding: var(--eb-space-4);
    }
    .name {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-2);
      font-weight: var(--eb-fw-medium);
    }
    .desc {
      display: block;
      max-width: 360px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .actions {
      text-align: right;
      white-space: nowrap;
    }
  `,
})
export class DatasetListComponent {
  private readonly api = inject(DatasetApi);
  private readonly auth = inject(AuthService);
  protected readonly context = inject(WorkspaceContext);

  protected readonly workspaces = signal<WorkspaceView[]>([]);
  protected readonly query = signal('');
  private readonly typed = new Subject<string>();

  protected readonly datasets = rxResource({
    request: () => ({ workspaceId: this.context.current(), q: this.query() }),
    loader: ({ request }) => this.api.list(request.workspaceId, request.q || null),
  });

  private readonly roleByWorkspace = computed(() => new Map(this.workspaces().map((w) => [w.id, w.myRole])));
  protected readonly currentWorkspace = computed(() => this.workspaces().find((w) => w.id === this.context.current()) ?? null);
  protected readonly canCreate = computed(() => {
    const ws = this.currentWorkspace();
    if (ws) return canBuildDatasets(ws.myRole, this.auth.roles());
    // "All workspaces": offer it when the user can build in at least one.
    return this.workspaces().some((w) => canBuildDatasets(w.myRole, this.auth.roles()));
  });
  protected readonly isCatalogReader = computed(() => this.auth.hasAnyRole(CATALOG_READERS));

  constructor() {
    this.typed.pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed(inject(DestroyRef))).subscribe((q) => this.query.set(q.trim()));
  }

  protected onSearch(text: string): void {
    this.typed.next(text);
  }

  protected canReport(workspaceId: number): boolean {
    return isContributor(this.roleByWorkspace().get(workspaceId), this.auth.roles());
  }
}
