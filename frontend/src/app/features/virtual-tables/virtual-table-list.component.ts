import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { AuthService } from '@core/auth/auth.service';
import { VIRTUAL_TABLE_AUTHORS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe } from '@shared/pipes/format.pipes';

/**
 * Custom SQL tables, of one connection or all: name and description, status, columns, datasets using it, policy
 * warnings and the last check. Authors get "New custom SQL table"; the name opens the editor (read-only for
 * readers).
 */
@Component({
  selector: 'eb-virtual-table-list',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, AgoPipe, CountPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (canAuthor() && connectionId() !== null) {
      <div class="head">
        <p class="eb-subtle">A custom SQL table is one read-only SELECT on this connection, used like a table in datasets.</p>
        <a class="eb-btn eb-btn--primary eb-btn--sm" routerLink="/catalog/custom-sql/new" [queryParams]="{ connectionId: connectionId() }" data-test="vt-new">
          <eb-icon name="plus" [size]="14" /> New custom SQL table
        </a>
      </div>
    }
    @if (tables.error()) {
      <eb-error-state [error]="tables.error()" title="Could not load the custom SQL tables" (retry)="tables.reload()" />
    } @else if (!tables.value()) {
      <eb-skeleton [rows]="3" [rowHeight]="40" />
    } @else if (!shown().length) {
      <eb-empty-state icon="code" title="No custom SQL tables yet" [message]="canAuthor() ? 'Write a SELECT to use its result like a table.' : 'Data administrators create them.'" [compact]="true" />
    } @else {
      <div class="eb-table-wrap">
        <table class="eb-table" data-test="vt-table">
          <caption class="eb-visually-hidden">Custom SQL tables</caption>
          <thead>
            <tr>
              <th scope="col">Name</th>
              @if (connectionId() === null) {
                <th scope="col">Connection</th>
              }
              <th scope="col">Status</th>
              <th scope="col" class="is-num">Columns</th>
              <th scope="col" class="is-num">Datasets</th>
              <th scope="col">Checked</th>
            </tr>
          </thead>
          <tbody>
            @for (t of shown(); track t.id) {
              <tr data-test="vt-row" [attr.data-name]="t.name">
                <td>
                  <a class="eb-mono name" [routerLink]="['/catalog/custom-sql', t.id]">{{ t.name }}</a>
                  @if (t.warnings.length) {
                    <span class="eb-badge eb-badge--warning" [title]="'Policies of ' + t.warnings.join(', ') + ' do not apply inside the SQL'" data-test="vt-warning-badge">
                      <eb-icon name="shield" [size]="11" /> {{ t.warnings.length }} policy {{ t.warnings.length === 1 ? 'warning' : 'warnings' }}
                    </span>
                  }
                  @if (t.description) {
                    <div class="eb-subtle desc eb-truncate">{{ t.description }}</div>
                  }
                </td>
                @if (connectionId() === null) {
                  <td>{{ t.connectionName }}</td>
                }
                <td><eb-status-pill [status]="t.status" /></td>
                <td class="is-num">{{ t.columns.length | ebCount }}</td>
                <td class="is-num">{{ t.datasetCount | ebCount }}</td>
                <td>
                  @if (t.checkedAt) {
                    <time [attr.datetime]="t.checkedAt" [title]="t.checkedAt | ebDateTime">{{ t.checkedAt | ebAgo }}</time>
                  } @else {
                    <span class="eb-subtle">—</span>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    }`,
  styles: `
    :host {
      display: block;
    }
    .head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--eb-space-3);
      margin-bottom: var(--eb-space-3);
      p {
        margin: 0;
      }
    }
    .name {
      font-weight: var(--eb-fw-semibold);
      margin-right: var(--eb-space-2);
    }
    .desc {
      max-width: 480px;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class VirtualTableListComponent {
  private readonly api = inject(VirtualTableApi);
  private readonly auth = inject(AuthService);

  /** Only this connection's tables (null: every connection, with a Connection column). */
  readonly connectionId = input<number | null>(null);
  /** Free-text filter on name and description. */
  readonly filter = input('');

  protected readonly canAuthor = computed(() => this.auth.hasAnyRole(VIRTUAL_TABLE_AUTHORS));
  protected readonly tables = rxResource({ request: () => ({ id: this.connectionId() }), loader: ({ request }) => this.api.list(request.id) });
  protected readonly shown = computed(() => {
    const q = this.filter().trim().toLowerCase();
    const list = [...(this.tables.value() ?? [])].sort((a, b) => a.name.localeCompare(b.name));
    return q ? list.filter((t) => [t.name, t.description ?? '', t.connectionName].some((s) => s.toLowerCase().includes(q))) : list;
  });

  reload(): void {
    this.tables.reload();
  }
}
