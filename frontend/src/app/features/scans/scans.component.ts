import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked, viewChild } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { ScanJob, ScanType } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { Subscription } from 'rxjs';
import { SchemaCache } from '../catalog/schema-cache.service';
import { pollScan } from './scan-poller';
import { ConnectionChipComponent } from '@features/data-sources/connection-chip.component';
import { FailedObjectsComponent } from '@features/graph/failed-objects/failed-objects.component';

/** Source connection status, starting scans with live progress, and scan history. */
@Component({
  selector: 'eb-scans',
  imports: [
    RouterLink,
    ConnectionChipComponent,
    FailedObjectsComponent,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    StatusPillComponent,
    AgoPipe,
    CountPipe,
    DateTimePipe,
    DurationPipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './scans.component.html',
  styleUrl: './scans.component.scss',
})
export class ScansComponent {
  private readonly api = inject(CatalogApi);
  private readonly toast = inject(ToastService);
  private readonly schemaCache = inject(SchemaCache);
  private readonly destroyRef = inject(DestroyRef);

  /** Query parameter ?connectionId=: scans of that connection only (new scans start on it too). */
  readonly connectionId = input<number | null, unknown>(null, {
    transform: (v: unknown) => (v === undefined || v === null || v === '' || Number.isNaN(Number(v)) ? null : Number(v)),
  });

  protected readonly source = rxResource({ loader: () => this.api.source() });
  protected readonly history = rxResource({ request: () => this.connectionId(), loader: ({ request }) => this.api.scans(30, request) });
  /** Scans of several connections are listed: show which one each scan read. */
  protected readonly showConnection = computed(() => new Set((this.history.value() ?? []).map((j) => j.connectionKey ?? null)).size > 1);
  protected readonly running = signal<ScanJob | null>(null);
  protected readonly starting = signal<ScanType | null>(null);
  protected readonly startError = signal<string | null>(null);
  protected readonly busy = computed(() => this.starting() !== null || this.running() !== null);
  private poll: Subscription | null = null;
  private readonly failed = viewChild(FailedObjectsComponent);

  constructor() {
    // A scan started elsewhere (or before a reload) is picked up and followed.
    effect(() => {
      const latest = this.history.value()?.[0];
      if (latest?.status === 'RUNNING') {
        untracked(() => {
          if (this.running()?.id !== latest.id) this.follow(latest.id);
        });
      }
    });
    this.destroyRef.onDestroy(() => this.poll?.unsubscribe());
  }

  start(type: ScanType): void {
    this.starting.set(type);
    this.startError.set(null);
    this.api
      .startScan(type, { silent: true }, this.connectionId())
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (id) => {
          this.starting.set(null);
          this.follow(id);
        },
        error: (e: unknown) => {
          this.starting.set(null);
          this.startError.set(errorMessage(e));
          this.history.reload();
        },
      });
  }

  private follow(id: number): void {
    this.poll?.unsubscribe();
    this.poll = pollScan((jobId) => this.api.scan(jobId), id).subscribe({
      next: (job) => {
        this.running.set(job.status === 'RUNNING' ? job : null);
        if (job.status !== 'RUNNING') {
          this.finished(job);
        }
      },
      error: (e: unknown) => {
        this.running.set(null);
        this.toast.error(errorMessage(e), 'Lost track of the scan');
        this.history.reload();
      },
    });
  }

  /** A retry of failed objects started a scan job: follow it like any scan. */
  retried(id: number): void {
    this.follow(id);
  }

  private finished(job: ScanJob): void {
    this.failed()?.reload();
    this.schemaCache.invalidate();
    this.history.reload();
    if (job.status === 'SUCCEEDED') {
      this.toast.success(
        `${job.added ?? 0} added, ${job.changed ?? 0} changed, ${job.removed ?? 0} removed.`,
        `${job.type === 'FULL' ? 'Full' : 'Incremental'} scan finished`,
      );
    } else {
      this.toast.error(job.error ?? 'The scan failed.', 'Scan failed');
    }
  }
}
