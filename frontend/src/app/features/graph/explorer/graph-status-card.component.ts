import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, input, output, signal } from '@angular/core';
import { GraphApi } from '@core/api/graph-api.service';
import { GraphStatus, GraphSync } from '@core/api/graph-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, CountPipe, DateTimePipe, DurationPipe } from '@shared/pipes/format.pipes';
import { Subscription, switchMap, takeWhile, timer } from 'rxjs';

export const SYNC_POLL_MS = 2000;

/** Neo4j status: enabled, reachable, scope, last sync, counts and recent failures; reviewers can rebuild it. */
@Component({
  selector: 'eb-graph-status-card',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, StatusPillComponent, AgoPipe, CountPipe, DateTimePipe, DurationPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="eb-card" aria-labelledby="graph-status-heading">
    <div class="eb-card__header">
      <eb-icon name="graph" />
      <h2 id="graph-status-heading">Graph status</h2>
      <span class="eb-spacer"></span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="reload.emit()" aria-label="Refresh the graph status">
        <eb-icon name="refresh" [size]="14" />
      </button>
    </div>
    <div class="eb-card__body">
      @if (error()) {
        <eb-error-state [error]="error()" title="Could not read the graph status" (retry)="reload.emit()" />
      } @else if (!status()) {
        <eb-skeleton [rows]="4" [rowHeight]="22" />
      } @else {
        @let s = status()!;
        <div class="state" role="status" data-test="graph-state">
          @if (!s.enabled) {
            <eb-icon name="power" [size]="16" /> <strong>Not configured</strong>
          } @else if (s.available) {
            <span class="dot ok" aria-hidden="true"></span> <strong>Available</strong>
          } @else {
            <span class="dot bad" aria-hidden="true"></span> <strong>Unavailable</strong>
          }
        </div>
        @if (s.error) {
          <p class="eb-field__error">{{ s.error }}</p>
        }
        <dl class="eb-dl facts">
          <dt>Scope</dt>
          <dd data-test="graph-scope">{{ s.scopeSchemas.length ? s.scopeSchemas.join(', ') : 'Every schema' }}</dd>
          <dt>Last sync</dt>
          <dd>
            @if (s.lastSync; as sync) {
              <eb-status-pill [status]="sync.status" />
              <span [title]="sync.startedAt | ebDateTime">{{ sync.startedAt | ebAgo }}</span>
              <span class="eb-subtle">· {{ sync.mode === 'FULL' ? 'full' : 'partial' }}</span>
            } @else {
              <span class="eb-subtle">Never</span>
            }
          </dd>
          @if (s.lastSuccessfulSync && s.lastSuccessfulSync.id !== s.lastSync?.id) {
            <dt>Last success</dt>
            <dd [title]="s.lastSuccessfulSync.startedAt | ebDateTime">{{ s.lastSuccessfulSync.startedAt | ebAgo }}</dd>
          }
          @if (s.counts) {
            <dt>Objects</dt>
            <dd class="eb-num" data-test="graph-counts">{{ nodeTotal() | ebCount }} nodes · {{ edgeTotal() | ebCount }} links</dd>
            <dt>Tables</dt>
            <dd class="eb-num">{{ count(s.counts.nodes, 'Table') | ebCount }} tables · {{ count(s.counts.edges, 'REFERENCES') | ebCount }} relationships</dd>
          }
        </dl>
        @if (s.recentFailures.length) {
          <details class="failures" data-test="graph-failures">
            <summary>{{ s.recentFailures.length }} recent failed {{ s.recentFailures.length === 1 ? 'sync' : 'syncs' }}</summary>
            <ul role="list">
              @for (f of s.recentFailures; track f.id) {
                <li><span class="eb-subtle">{{ f.startedAt | ebAgo }}</span> {{ f.error || 'Failed' }}</li>
              }
            </ul>
          </details>
        }
        @if (canRebuild() && s.enabled) {
          <div class="rebuild">
            @if (running(); as job) {
              <p class="running" role="status" data-test="graph-rebuilding"><eb-spinner [size]="14" /> Rebuilding · {{ job.startedAt | ebDuration: null }} so far</p>
            } @else {
              <button type="button" class="eb-btn eb-btn--sm" (click)="rebuild()" [disabled]="starting()" data-test="graph-rebuild">
                @if (starting()) {
                  <eb-spinner [size]="12" />
                } @else {
                  <eb-icon name="refresh" [size]="14" />
                }
                Rebuild graph
              </button>
              <p class="eb-subtle hint">Rewrites the graph from the catalog, relationships and content. The catalog itself does not change.</p>
            }
            @if (rebuildError()) {
              <p class="eb-field__error" role="alert" data-test="graph-rebuild-error">{{ rebuildError() }}</p>
            }
          </div>
        }
      }
    </div>
  </section>`,
  styles: `
    .state {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin-bottom: var(--eb-space-2);
    }
    .dot {
      width: 10px;
      height: 10px;
      border-radius: 50%;
      &.ok {
        background: var(--eb-success);
      }
      &.bad {
        background: var(--eb-danger);
      }
    }
    .facts dd {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-1);
    }
    .failures {
      margin-top: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
      ul {
        margin: var(--eb-space-1) 0 0;
        padding-left: var(--eb-space-4);
      }
    }
    .rebuild {
      margin-top: var(--eb-space-3);
      padding-top: var(--eb-space-3);
      border-top: 1px solid var(--eb-border-subtle);
    }
    .running {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin: 0;
    }
    .hint {
      margin: var(--eb-space-1) 0 0;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class GraphStatusCardComponent {
  private readonly api = inject(GraphApi);
  private readonly toast = inject(ToastService);
  readonly status = input<GraphStatus | null | undefined>(null);
  readonly error = input<unknown>(null);
  readonly canRebuild = input(false);
  /** Asks the parent to load the status again (after a rebuild, or the refresh button). */
  readonly reload = output<void>();

  protected readonly starting = signal(false);
  protected readonly running = signal<GraphSync | null>(null);
  protected readonly rebuildError = signal<string | null>(null);
  protected readonly nodeTotal = computed(() => sum(this.status()?.counts?.nodes));
  protected readonly edgeTotal = computed(() => sum(this.status()?.counts?.edges));
  private poll: Subscription | null = null;

  protected count(record: Record<string, number>, key: string): number {
    return record[key] ?? 0;
  }

  constructor() {
    inject(DestroyRef).onDestroy(() => this.poll?.unsubscribe());
  }

  rebuild(): void {
    this.starting.set(true);
    this.rebuildError.set(null);
    this.api.rebuild({ silent: true }).subscribe({
      next: (id) => {
        this.starting.set(false);
        this.follow(id);
      },
      error: (e: unknown) => {
        this.starting.set(false);
        this.rebuildError.set(errorMessage(e));
      },
    });
  }

  private follow(id: number): void {
    this.poll?.unsubscribe();
    this.poll = timer(0, SYNC_POLL_MS)
      .pipe(
        switchMap(() => this.api.sync(id)),
        takeWhile((job) => job.status === 'RUNNING', true),
      )
      .subscribe({
        next: (job) => {
          this.running.set(job.status === 'RUNNING' ? job : null);
          if (job.status !== 'RUNNING') {
            if (job.status === 'FAILED') this.toast.error(job.error ?? 'The rebuild failed.', 'Graph rebuild failed');
            else this.toast.success(`${job.nodesWritten ?? 0} nodes and ${job.edgesWritten ?? 0} links written.`, 'Graph rebuilt');
            this.reload.emit();
          }
        },
        error: (e: unknown) => {
          this.running.set(null);
          this.rebuildError.set(errorMessage(e));
        },
      });
  }
}

function sum(record: Record<string, number> | null | undefined): number {
  return Object.values(record ?? {}).reduce((a, b) => a + b, 0);
}
