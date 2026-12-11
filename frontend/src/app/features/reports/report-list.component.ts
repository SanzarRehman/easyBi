import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { WorkspaceView } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { VISUAL_LABELS } from '@shared/charts/visual-options';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { WorkspaceSwitcherComponent } from '@shared/workspace/workspace-switcher.component';
import { debounceTime } from 'rxjs';
import { DatasetPickerData, DatasetPickerDialogComponent } from './dialogs/dataset-picker-dialog.component';
import { VISUAL_ICONS } from './visual-icons';
import { canEditReport } from './report-draft';

/** Reports of the chosen workspace (or all), searchable; "New report" starts from a dataset. */
@Component({
  selector: 'eb-report-list',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, WorkspaceSwitcherComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './report-list.component.html',
  styles: `
    .toolbar {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-2);
      margin-bottom: var(--eb-space-3);
    }
    .search {
      flex: 1 1 240px;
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
      max-width: 360px;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    .badges {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-1);
    }
  `,
})
export class ReportListComponent {
  private readonly api = inject(ReportApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly router = inject(Router);
  protected readonly context = inject(WorkspaceContext);
  protected readonly visualLabels = VISUAL_LABELS;
  protected readonly visualIcons = VISUAL_ICONS;

  protected readonly query = signal('');
  private readonly debounced = toSignal(toObservable(this.query).pipe(debounceTime(250)), { initialValue: '' });
  protected readonly reports = rxResource({
    request: () => ({ workspaceId: this.context.current(), q: this.debounced().trim() || null }),
    loader: ({ request }) => this.api.list(request),
  });
  protected readonly workspaces = signal<WorkspaceView[]>([]);
  private readonly roleById = computed(() => new Map(this.workspaces().map((w) => [w.id, w.myRole])));
  protected readonly creatableIn = computed(() => this.workspaces().filter((w) => canEditReport(w.myRole, this.auth.roles())).map((w) => w.id));
  protected readonly canCreate = computed(() => {
    const current = this.context.current();
    return current === null ? this.creatableIn().length > 0 : this.creatableIn().includes(current);
  });

  protected canEdit(workspaceId: number): boolean {
    return canEditReport(this.roleById().get(workspaceId) ?? null, this.auth.roles());
  }

  create(): void {
    const current = this.context.current();
    const workspaceIds = current === null ? this.creatableIn() : [current];
    this.dialogs
      .open<number, DatasetPickerData>(DatasetPickerDialogComponent, { workspaceIds }, { width: '560px' })
      .closed.subscribe((datasetId) => {
        if (typeof datasetId === 'number') void this.router.navigate(['/reports/new'], { queryParams: { datasetId } });
      });
  }
}
