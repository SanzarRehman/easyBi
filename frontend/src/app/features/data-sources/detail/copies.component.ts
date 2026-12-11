import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, CopiedTable, ImportRun, ScheduleView } from '@core/api/connection-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, BytesPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { firstValueFrom } from 'rxjs';
import { RunProgressComponent } from '../import/run-progress.component';
import { describeRefresh } from '../import/schedule-editor.component';
import { CopyTableDialogComponent, CopyTableDialogData } from './copy-table-dialog.component';
import { ScheduleDialogComponent, ScheduleDialogData } from './schedule-dialog.component';

/** Share of the copy space in use, 0–100 (null without a cap). */
export function usagePercent(usedMb: number, maxTotalMb: number): number | null {
  if (!maxTotalMb || maxTotalMb <= 0) return null;
  return Math.min(100, Math.max(0, Math.round((usedMb / maxTotalMb) * 100)));
}

/**
 * Import mode on a live connection (the Copies tab): its tables copied into the managed data store, with rows, size,
 * truncation, last refresh and schedule; copy a table, refresh, schedule and delete through the copy connection; the
 * space the copies use.
 */
@Component({
  selector: 'eb-copies',
  imports: [
    RouterLink,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    AgoPipe,
    BytesPipe,
    CountPipe,
    DateTimePipe,
    RunProgressComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './copies.component.html',
  styleUrls: ['./imported-tables.component.scss', './copies.component.scss'],
})
export class CopiesComponent {
  private readonly api = inject(ConnectionApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly schemaCache = inject(SchemaCache);

  /** The live connection. */
  readonly connection = input.required<ConnectionView>();

  protected readonly overview = rxResource({ request: () => this.connection().id, loader: ({ request }) => this.api.copies(request) });
  protected readonly running = signal<ImportRun | null>(null);
  protected readonly starting = signal<string | null>(null);
  protected readonly describe = describeRefresh;

  protected readonly copyId = computed(() => this.overview.value()?.copyConnectionId ?? null);
  protected readonly usage = computed(() => {
    const limits = this.overview.value()?.limits;
    return limits ? usagePercent(limits.usedMb, limits.maxTotalMb) : null;
  });
  protected readonly disabled = computed(() => this.connection().status === 'DISABLED');
  protected readonly busy = computed(() => !!this.starting() || this.running()?.status === 'RUNNING');

  copy(existing: CopiedTable | null = null): void {
    const o = this.overview.value();
    if (!o || this.busy()) return;
    const c = this.connection();
    this.dialogs
      .open<ImportRun, CopyTableDialogData>(CopyTableDialogComponent, { connectionId: c.id, connectionName: c.name, limits: o.limits, existing }, { width: '520px' })
      .closed.subscribe((run) => {
        if (!run) return;
        this.running.set(run);
        // The first copy creates the copy connection: read it now so the links appear.
        if (!o.copyConnectionId) this.overview.reload();
      });
  }

  refresh(t: CopiedTable): void {
    const copyId = this.copyId();
    if (!copyId || this.busy()) return;
    this.starting.set(t.tableName);
    this.api.refreshTable(copyId, t.tableName).subscribe({
      next: (run) => {
        this.starting.set(null);
        this.running.set(run);
      },
      error: () => this.starting.set(null), // the interceptor shows the server's message
    });
  }

  schedule(t: CopiedTable): void {
    const copyId = this.copyId();
    if (!copyId) return;
    this.dialogs
      .open<ScheduleView, ScheduleDialogData>(ScheduleDialogComponent, { connectionId: copyId, table: t }, { width: '460px' })
      .closed.subscribe((saved) => {
        if (!saved) return;
        this.toast.success(`${describeRefresh(saved)}.`, t.tableName);
        this.overview.update((o) => (o ? { ...o, tables: o.tables.map((x) => (x.tableName === t.tableName ? { ...x, schedule: saved } : x)) } : o));
      });
  }

  protected finished(): void {
    this.overview.reload();
    this.schemaCache.invalidate();
  }

  async remove(t: CopiedTable): Promise<void> {
    const copyId = this.copyId();
    if (!copyId) return;
    const ok = await this.dialogs.confirm({
      title: `Delete the copy “${t.tableName}”?`,
      message: `The copied rows are deleted from EasyBI's data store and the table leaves the catalog. ${t.sourceSchema}.${t.sourceTable} in the source is not touched.`,
      confirmLabel: 'Delete copy',
      danger: true,
    });
    if (!ok) return;
    try {
      await firstValueFrom(this.api.deleteTable(copyId, t.tableName, false, { silent: true }));
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 409)) {
        this.toast.error(errorMessage(e), 'Could not delete the copy');
        return;
      }
      const force = await this.dialogs.confirm({
        title: `Datasets use “${t.tableName}”`,
        message: `${e.message} Delete it anyway? Those datasets and the reports on them stop working.`,
        confirmLabel: 'Delete anyway',
        danger: true,
      });
      if (!force) return;
      try {
        await firstValueFrom(this.api.deleteTable(copyId, t.tableName, true));
      } catch {
        return; // the interceptor shows the server's message
      }
    }
    this.toast.success(`“${t.tableName}” deleted.`);
    this.schemaCache.invalidate();
    this.overview.update((o) => (o ? { ...o, tables: o.tables.filter((x) => x.tableName !== t.tableName) } : o));
  }
}
