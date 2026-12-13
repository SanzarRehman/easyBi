import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView, ImportRun, ImportedTable, ScheduleView } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { firstValueFrom } from 'rxjs';
import { RunProgressComponent } from '../import/run-progress.component';
import { describeRefresh } from '../import/schedule-editor.component';
import { ScheduleDialogComponent, ScheduleDialogData } from './schedule-dialog.component';

/** Tables loaded from an uploaded file (refreshed by uploading again). */
const FILE_KINDS: ReadonlySet<string> = new Set(['CSV', 'EXCEL']);

/** Tables imported into an import connection: rows, last refresh, schedule; refresh, new version, delete. */
@Component({
  selector: 'eb-imported-tables',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, StatusPillComponent, AgoPipe, CountPipe, DateTimePipe, RunProgressComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './imported-tables.component.html',
  styleUrl: './imported-tables.component.scss',
})
export class ImportedTablesComponent {
  private readonly api = inject(ConnectionApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly schemaCache = inject(SchemaCache);

  readonly connection = input.required<ConnectionView>();

  protected readonly tables = rxResource({ request: () => this.connection().id, loader: ({ request }) => this.api.tables(request) });
  protected readonly refreshing = signal<{ table: string; run: ImportRun } | null>(null);
  protected readonly starting = signal<string | null>(null);
  protected readonly describe = describeRefresh;

  /**
   * Tables read from a source (an API, Google Sheets, BigQuery, Athena, or a copy of a live table) are loaded again
   * from it; files are uploaded again.
   */
  protected isApi(t: ImportedTable): boolean {
    return !FILE_KINDS.has(t.sourceKind);
  }

  protected sourceLabel(t: ImportedTable): string {
    if (t.sourceKind === 'DATABASE') return `Copied from ${t.sourceName || 'a live database'}`;
    if (t.sourceKind === 'API' || t.sourceKind === 'REST_API') return `From ${t.sourceName || 'the API'}`;
    if (FILE_KINDS.has(t.sourceKind)) return `From ${t.sourceName || 'an uploaded file'}`;
    return `From ${t.sourceName || 'the source'}`;
  }

  schedule(t: ImportedTable): void {
    this.dialogs
      .open<ScheduleView, ScheduleDialogData>(ScheduleDialogComponent, { connectionId: this.connection().id, table: t }, { width: '460px' })
      .closed.subscribe((saved) => {
        if (!saved) return;
        this.toast.success(`${describeRefresh(saved)}.`, t.tableName);
        this.tables.update((list) => (list ?? []).map((x) => (x.tableName === t.tableName ? { ...x, schedule: saved } : x)));
      });
  }

  refresh(t: ImportedTable): void {
    if (this.starting() || this.refreshing()?.run.status === 'RUNNING') return;
    this.starting.set(t.tableName);
    this.api.refreshTable(this.connection().id, t.tableName).subscribe({
      next: (run) => {
        this.starting.set(null);
        this.refreshing.set({ table: t.tableName, run });
      },
      error: () => this.starting.set(null), // the interceptor shows the server's message
    });
  }

  protected finished(): void {
    this.tables.reload();
  }

  async remove(t: ImportedTable): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${t.tableName}”?`,
      message: 'The table and its rows are deleted from the data store and removed from the catalog. Import it again to get it back.',
      confirmLabel: 'Delete table',
      danger: true,
    });
    if (!ok) return;
    try {
      await firstValueFrom(this.api.deleteTable(this.connection().id, t.tableName, false, { silent: true }));
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 409)) {
        this.toast.error(e instanceof Error ? e.message : 'The table could not be deleted.');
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
        await firstValueFrom(this.api.deleteTable(this.connection().id, t.tableName, true));
      } catch {
        return; // the interceptor shows the server's message
      }
    }
    this.toast.success(`“${t.tableName}” deleted.`);
    this.schemaCache.invalidate();
    this.tables.update((list) => (list ?? []).filter((x) => x.tableName !== t.tableName));
  }
}
