import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { WORKSPACE_CREATORS } from '@core/auth/roles';
import { FavoriteService } from '@features/library/favorite.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpaceCardComponent } from './space-card.component';
import { sortSpaces } from './space-format';
import { WorkspaceCreateDialogComponent } from './workspace-create-dialog.component';

/** Spaces as cover cards (favorites first), with stars and "New workspace". */
@Component({
  selector: 'eb-workspace-list',
  imports: [IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpaceCardComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header title="Spaces" subtitle="Spaces (workspaces) hold reports, dashboards and datasets, and decide who can see them.">
      @if (canCreate()) {
        <button actions type="button" class="eb-btn eb-btn--primary" (click)="create()"><eb-icon name="plus" [size]="14" /> New workspace</button>
      }
    </eb-page-header>
    @if (workspaces.error()) {
      <eb-error-state [error]="workspaces.error()" title="Could not load spaces" (retry)="workspaces.reload()" />
    } @else if (!workspaces.value()) {
      <div class="grid" aria-busy="true">
        @for (i of [1, 2, 3]; track i) {
          <div class="eb-card skeleton-card"><eb-skeleton [rows]="3" [rowHeight]="28" /></div>
        }
      </div>
    } @else if (!spaces().length) {
      <eb-empty-state icon="spaces" title="No spaces yet"
        [message]="canCreate() ? 'Create one to start sharing reports with your team.' : 'When someone adds you to a space it appears here.'">
        @if (canCreate()) {
          <button type="button" class="eb-btn eb-btn--primary" (click)="create()"><eb-icon name="plus" [size]="14" /> New workspace</button>
        }
      </eb-empty-state>
    } @else {
      <ul role="list" class="grid" aria-label="Spaces" data-test="space-grid">
        @for (space of spaces(); track space.id) {
          <li><eb-space-card [space]="space" (favoriteChange)="favorite(space, $event)" /></li>
        }
      </ul>
    }
  </div>`,
  styles: `
    .grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
      gap: var(--eb-space-4);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .skeleton-card {
      padding: var(--eb-space-4);
      min-height: 200px;
    }
  `,
})
export class WorkspaceListComponent {
  private readonly api = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly router = inject(Router);
  private readonly favorites = inject(FavoriteService);

  protected readonly workspaces = rxResource({ loader: () => this.api.list() });
  protected readonly canCreate = computed(() => this.auth.hasAnyRole(WORKSPACE_CREATORS));
  /** Stars changed on this page (optimistic; rolled back when the server refuses). */
  private readonly starred = signal<ReadonlyMap<number, boolean>>(new Map());
  // Sorted by the loaded stars only, so a card stays put (under pointer and focus) when it is starred here.
  private readonly sorted = computed(() => sortSpaces(this.workspaces.value() ?? []));
  protected readonly spaces = computed(() => {
    const changed = this.starred();
    return this.sorted().map((s) => (changed.has(s.id) ? { ...s, favorite: changed.get(s.id)! } : s));
  });

  create(): void {
    this.dialogs.open<number>(WorkspaceCreateDialogComponent).closed.subscribe((id) => {
      if (typeof id === 'number') {
        void this.router.navigate(['/workspaces', id]);
      }
    });
  }

  protected favorite(space: WorkspaceView, favorite: boolean): void {
    const change = (value: boolean) => this.starred.update((m) => new Map(m).set(space.id, value));
    change(favorite);
    this.favorites.set('SPACE', space.id, space.name, favorite).subscribe((ok) => {
      if (!ok) change(!favorite);
    });
  }
}
