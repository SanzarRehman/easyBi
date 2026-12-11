import { Injectable, inject } from '@angular/core';
import { Router } from '@angular/router';
import { WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { hasAnyRole } from '@core/auth/roles';
import { CREATE_ROLES } from '@core/nav/nav-items';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { firstValueFrom } from 'rxjs';

export type CreateKind = 'report' | 'dashboard' | 'dataset' | 'space' | 'data';

/**
 * The rail's Create menu: opens the same dialogs as the list pages (loaded lazily, so the shell stays small)
 * in the spaces where the user may create.
 */
@Injectable({ providedIn: 'root' })
export class CreateService {
  private readonly auth = inject(AuthService);
  private readonly workspaceApi = inject(WorkspaceApi);
  private readonly dialogs = inject(DialogService);
  private readonly router = inject(Router);
  private readonly context = inject(WorkspaceContext);
  private readonly toast = inject(ToastService);

  /** What this user may be offered (per-space rights are checked when the menu item is chosen). */
  kinds(): CreateKind[] {
    const roles = this.auth.roles();
    const kinds: CreateKind[] = ['report', 'dashboard'];
    if (hasAnyRole(roles, CREATE_ROLES.dataset)) kinds.push('dataset');
    if (hasAnyRole(roles, CREATE_ROLES.space)) kinds.push('space');
    if (hasAnyRole(roles, CREATE_ROLES.data)) kinds.push('data');
    return kinds;
  }

  async create(kind: CreateKind): Promise<void> {
    if (kind === 'space') return this.space();
    if (kind === 'data') {
      void this.router.navigate(['/data/get']);
      return;
    }
    const workspaces = await firstValueFrom(this.workspaceApi.list()).catch(() => [] as WorkspaceView[]);
    const roles = this.auth.roles();
    if (kind === 'report') {
      const { canEditReport } = await import('@features/reports/report-draft');
      const ids = workspaces.filter((w) => canEditReport(w.myRole, roles)).map((w) => w.id);
      if (!ids.length) return this.noSpace('reports');
      const { DatasetPickerDialogComponent } = await import('@features/reports/dialogs/dataset-picker-dialog.component');
      this.dialogs.open<number>(DatasetPickerDialogComponent, { workspaceIds: ids }, { width: '560px' }).closed.subscribe((datasetId) => {
        if (typeof datasetId === 'number') void this.router.navigate(['/reports/new'], { queryParams: { datasetId } });
      });
    } else if (kind === 'dashboard') {
      const { canEditDashboard } = await import('@features/dashboards/dashboard-common');
      const admin = roles.includes('PLATFORM_ADMIN');
      const creatable = workspaces.filter((w) => canEditDashboard(w.myRole, admin));
      if (!creatable.length) return this.noSpace('dashboards');
      const { DashboardCreateDialogComponent } = await import('@features/dashboards/dialogs/dashboard-create-dialog.component');
      const current = this.context.current();
      const workspaceId = creatable.some((w) => w.id === current) ? current : null;
      this.dialogs.open<number>(DashboardCreateDialogComponent, { workspaces: creatable, workspaceId }).closed.subscribe((id) => {
        if (typeof id === 'number') void this.router.navigate(['/dashboards', id, 'edit']);
      });
    } else {
      const { canBuildDatasets } = await import('@features/datasets/dataset-permissions');
      const buildable = workspaces.filter((w) => canBuildDatasets(w.myRole, roles));
      if (!buildable.length) return this.noSpace('datasets');
      const current = this.context.current();
      const workspaceId = buildable.some((w) => w.id === current) ? current : buildable[0].id;
      void this.router.navigate(['/datasets/new'], { queryParams: { workspaceId } });
    }
  }

  private async space(): Promise<void> {
    const { WorkspaceCreateDialogComponent } = await import('@features/workspaces/workspace-create-dialog.component');
    this.dialogs.open<number>(WorkspaceCreateDialogComponent).closed.subscribe((id) => {
      if (typeof id === 'number') void this.router.navigate(['/workspaces', id]);
    });
  }

  private noSpace(what: string): void {
    this.toast.info(`You can't create ${what} in any of your spaces yet. Ask a space admin to make you a contributor.`);
  }
}
