import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { WorkspaceView } from '@core/api/models';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AuthService } from '@core/auth/auth.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { WorkspaceSwitcherComponent } from '@shared/workspace/workspace-switcher.component';
import { debounceTime, distinctUntilChanged } from 'rxjs';
import { DashboardBuildTracker } from './ai/build-tracker.service';
import { canEditDashboard, statusLabel } from './dashboard-common';
import { DashboardCreateData, DashboardCreateDialogComponent } from './dialogs/dashboard-create-dialog.component';

/** Dashboards of the chosen workspace (or all), with search; contributors create new ones. */
@Component({
  selector: 'eb-dashboard-list',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, WorkspaceSwitcherComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './dashboard-list.component.html',
  styleUrl: './dashboard-list.component.scss',
})
export class DashboardListComponent {
  private readonly api = inject(DashboardApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly router = inject(Router);
  /** "Create with AI" needs Ask. */
  protected readonly ai = inject(AiStatusService);
  protected readonly context = inject(WorkspaceContext);

  protected readonly search = signal('');
  private readonly q = toSignal(toObservable(this.search).pipe(debounceTime(250), distinctUntilChanged()), { initialValue: '' });
  protected readonly workspaces = signal<WorkspaceView[]>([]);
  protected readonly dashboards = rxResource({
    request: () => ({ workspaceId: this.context.current(), q: this.q().trim() || null }),
    loader: ({ request }) => this.api.list(request),
  });
  /** Workspaces where the user may create dashboards. */
  protected readonly creatable = computed(() => {
    const admin = this.auth.hasAnyRole(['PLATFORM_ADMIN']);
    return this.workspaces().filter((w) => canEditDashboard(w.myRole, admin));
  });
  protected readonly status = statusLabel;
  /** AI builds still running: shown above the list, with a link to follow them. */
  protected readonly builds = inject(DashboardBuildTracker);

  constructor() {
    this.builds.refresh();
    // A build that finishes adds its dashboard: show it.
    effect(() => {
      if (this.builds.finishedCount() > 0) untracked(() => this.dashboards.reload());
    });
  }

  progress(processed: number, total: number): number {
    return total ? Math.round((Math.min(processed, total) / total) * 100) : 0;
  }

  create(): void {
    const data: DashboardCreateData = { workspaces: this.creatable(), workspaceId: this.context.current() };
    this.dialogs.open<number>(DashboardCreateDialogComponent, data).closed.subscribe((id) => {
      if (typeof id === 'number') {
        void this.router.navigate(['/dashboards', id, 'edit']);
      }
    });
  }
}
