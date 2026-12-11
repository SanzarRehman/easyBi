import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ConnectionApi } from '@core/api/connection-api.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { RUN_TRIGGER_LABELS, formatMillis } from '../connector-meta';

/** Loads of an import connection, newest first: table, trigger, status, rows, duration and error. */
@Component({
  selector: 'eb-run-history',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, AgoPipe, CountPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="head">
      <span class="eb-subtle">Last 50 loads</span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="runs.reload()" [disabled]="runs.isLoading()"><eb-icon name="refresh" [size]="14" /> Refresh</button>
    </div>
    @if (runs.error()) {
      <eb-error-state [error]="runs.error()" title="Could not load the run history" (retry)="runs.reload()" />
    } @else if (!runs.value()) {
      <eb-skeleton [rows]="4" />
    } @else if (!runs.value()!.length) {
      <eb-empty-state icon="history" title="No loads yet" message="Uploads, refreshes and scheduled loads show up here." [compact]="true" />
    } @else {
      <div class="eb-table-wrap">
        <table class="eb-table">
          <caption class="eb-visually-hidden">Run history</caption>
          <thead>
            <tr>
              <th scope="col">Table</th>
              <th scope="col">Status</th>
              <th scope="col">Trigger</th>
              <th scope="col" class="is-num">Rows</th>
              <th scope="col" class="is-num">Duration</th>
              <th scope="col">Started</th>
            </tr>
          </thead>
          <tbody>
            @for (r of runs.value()!; track r.id) {
              <tr data-test="run-row">
                <td class="eb-mono">{{ r.tableName }}</td>
                <td><eb-status-pill [status]="r.status" /></td>
                <td>{{ trigger(r.trigger) }}</td>
                <td class="is-num">{{ r.rowsLoaded | ebCount }}</td>
                <td class="is-num">{{ r.status === 'RUNNING' ? '…' : millis(r.millis) }}</td>
                <td>
                  <time [attr.datetime]="r.startedAt" [title]="r.startedAt | ebDateTime">{{ r.startedAt | ebAgo }}</time>
                  @if (r.startedBy) {
                    <span class="eb-subtle"> by {{ r.startedBy }}</span>
                  }
                </td>
              </tr>
              @if (r.error) {
                <tr class="error-row">
                  <td colspan="6"><eb-icon name="alert" [size]="13" /> {{ r.error }}</td>
                </tr>
              }
            }
          </tbody>
        </table>
      </div>
    }`,
  styles: `
    .head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
    }
    .error-row td {
      padding-top: 0;
      color: var(--eb-danger);
      font-size: var(--eb-fs-sm);
      overflow-wrap: anywhere;
    }
  `,
})
export class RunHistoryComponent {
  private readonly api = inject(ConnectionApi);
  readonly connectionId = input.required<number>();
  protected readonly runs = rxResource({ request: () => this.connectionId(), loader: ({ request }) => this.api.runs(request, { limit: 50 }) });
  protected trigger(t: string): string {
    return RUN_TRIGGER_LABELS[t] ?? t;
  }
  protected readonly millis = formatMillis;
}
