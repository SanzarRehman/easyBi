import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { METADATA_ARTIFACTS, MetadataArtifact } from '@core/api/metadata-io-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, BytesPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { ARTIFACT_META, artifactParam, countsSentence } from '../metadata-meta';

export const HISTORY_PAGE_SIZE = 20;

function pageNumber(value: unknown): number {
  const n = Number(value);
  return Number.isInteger(n) && n > 0 ? n : 0;
}

/**
 * Import history (/metadata/history?artifact=&page=): newest first, platform administrators see everyone's jobs and
 * others their own. Each row opens the job with its stored plan.
 */
@Component({
  selector: 'eb-import-history',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, AgoPipe, BytesPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="toolbar">
      <div class="eb-field">
        <label for="history-artifact">Artifact</label>
        <select id="history-artifact" class="eb-select" (change)="filter($any($event.target).value)">
          <option value="">All artifacts</option>
          @for (a of artifacts; track a) {
            <option [value]="a" [selected]="a === artifact()">{{ meta[a].label }}</option>
          }
        </select>
      </div>
      <a class="eb-btn eb-btn--primary" routerLink="../import" [queryParams]="{ artifact: artifact() }"><eb-icon name="upload" [size]="14" /> New import</a>
    </div>

    @if (jobs.error()) {
      <eb-error-state [error]="jobs.error()" title="Could not load the import history" (retry)="jobs.reload()" />
    } @else if (!jobs.value()) {
      <eb-skeleton [rows]="6" />
    } @else if (!jobs.value()!.items.length) {
      <eb-empty-state icon="history" title="No imports yet" [message]="artifact() ? 'No ' + meta[artifact()!].label.toLowerCase() + ' imports so far.' : 'Dry runs and applied imports show up here.'" />
    } @else {
      @let p = jobs.value()!;
      <div class="eb-table-wrap">
        <table class="eb-table" data-test="history-table">
          <thead>
            <tr>
              <th scope="col">When</th>
              <th scope="col">What</th>
              <th scope="col">File</th>
              <th scope="col">Mode</th>
              <th scope="col">Status</th>
              <th scope="col">Rows</th>
              <th scope="col">By</th>
            </tr>
          </thead>
          <tbody>
            @for (j of p.items; track j.id) {
              <tr data-test="history-row">
                <td><a [routerLink]="[j.id]" [title]="j.startedAt | ebDateTime">{{ j.startedAt | ebAgo }}</a></td>
                <td>{{ meta[j.artifact].label }}</td>
                <td class="file">
                  {{ j.fileName ?? '—' }} <span class="eb-subtle">{{ j.fileSize | ebBytes }}</span>
                </td>
                <td>{{ j.mode === 'APPLY' ? 'Apply' : 'Dry run' }}</td>
                <td>
                  <eb-status-pill [status]="j.status" />
                  @if (j.applied) {
                    <span class="eb-badge eb-badge--accent">Applied</span>
                  }
                </td>
                <td class="rows">{{ j.error && !j.counts.total ? j.error : sentence(j.counts) }}</td>
                <td>{{ j.username }}</td>
              </tr>
            }
          </tbody>
        </table>
      </div>
      <nav class="pager" aria-label="History pages">
        <span class="eb-subtle eb-num" role="status">{{ p.page * p.size + 1 }}–{{ p.page * p.size + p.items.length }} of {{ p.total }} imports</span>
        <button type="button" class="eb-btn eb-btn--sm" [disabled]="p.page === 0" (click)="go(p.page - 1)" data-test="history-prev"><eb-icon name="chevron-left" [size]="14" /> Previous</button>
        <button type="button" class="eb-btn eb-btn--sm" [disabled]="(p.page + 1) * p.size >= p.total" (click)="go(p.page + 1)" data-test="history-next">Next <eb-icon name="chevron-right" [size]="14" /></button>
      </nav>
    }`,
  styles: `
    .toolbar {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      gap: var(--eb-space-3);
      margin-bottom: var(--eb-space-4);
    }
    .file {
      overflow-wrap: anywhere;
    }
    .rows {
      color: var(--eb-text-2);
    }
    td eb-status-pill + .eb-badge {
      margin-left: var(--eb-space-1);
    }
    .pager {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      gap: var(--eb-space-2);
      margin-top: var(--eb-space-3);
    }
  `,
})
export class ImportHistoryComponent {
  private readonly api = inject(MetadataIoApi);
  private readonly router = inject(Router);

  readonly artifact = input<MetadataArtifact | null, unknown>(null, { transform: artifactParam });
  readonly page = input<number, unknown>(0, { transform: pageNumber });

  protected readonly artifacts = METADATA_ARTIFACTS;
  protected readonly meta = ARTIFACT_META;
  protected readonly sentence = countsSentence;
  protected readonly jobs = rxResource({
    request: () => ({ artifact: this.artifact(), page: this.page() }),
    loader: ({ request }) => this.api.imports({ ...request, size: HISTORY_PAGE_SIZE }),
  });

  filter(value: string): void {
    this.navigate({ artifact: artifactParam(value), page: null });
  }

  go(page: number): void {
    this.navigate({ page: page > 0 ? page : null });
  }

  private navigate(queryParams: Record<string, unknown>): void {
    void this.router.navigate([], { queryParams, queryParamsHandling: 'merge' });
  }
}
