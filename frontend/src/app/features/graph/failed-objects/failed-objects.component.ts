import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { GraphApi } from '@core/api/graph-api.service';
import { FailedObject, FailedStatusFilter } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { SCAN_OPERATORS } from '@core/auth/roles';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { catchError, firstValueFrom, forkJoin, map, of } from 'rxjs';
import { STAGE_LABELS } from '../graph-labels';

/** Ids of the chosen objects, grouped by connection key (a retry is one scan job per connection). */
export function groupByConnection(objects: readonly FailedObject[]): Map<string, number[]> {
  const groups = new Map<string, number[]>();
  for (const o of objects) groups.set(o.connectionKey, [...(groups.get(o.connectionKey) ?? []), o.id]);
  return groups;
}

/**
 * Objects the last scans could not read (schema access, privileges, view definitions, columns, view lineage), with
 * the stage and reason. Scan operators retry a selection or everything; each retry is a scan job of type RETRY.
 */
@Component({
  selector: 'eb-failed-objects',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="eb-card eb-card--flush" aria-labelledby="failed-heading">
    <div class="eb-card__header">
      <eb-icon name="alert" />
      <h2 id="failed-heading">Objects the scans could not read</h2>
      @if (open().length) {
        <span class="eb-badge eb-badge--danger" data-test="failed-count">{{ open().length }}</span>
      }
      <span class="eb-spacer"></span>
      <label class="eb-subtle show-resolved">
        <input type="checkbox" class="eb-check" [checked]="status() === 'ALL'" (change)="status.set($any($event.target).checked ? 'ALL' : 'FAILED')" />
        Show resolved
      </label>
      @if (canRetry()) {
        <button type="button" class="eb-btn eb-btn--sm" (click)="retry(true)" [disabled]="!selected().size || retrying()" data-test="retry-selected">
          Retry selected @if (selected().size) { ({{ selected().size }}) }
        </button>
        <button type="button" class="eb-btn eb-btn--sm" (click)="retry(false)" [disabled]="!open().length || retrying()" data-test="retry-all">
          @if (retrying()) {
            <eb-spinner [size]="12" />
          } @else {
            <eb-icon name="refresh" [size]="14" />
          }
          Retry all
        </button>
      }
    </div>
    <div class="eb-card__body">
      @if (list.error()) {
        <div class="pad"><eb-error-state [error]="list.error()" title="Could not load the failed objects" (retry)="list.reload()" /></div>
      } @else if (!list.value()) {
        <div class="pad"><eb-skeleton [rows]="3" /></div>
      } @else if (!list.value()!.length) {
        <eb-empty-state icon="check-circle" [compact]="true" title="Every object was read" message="The last scans read every schema, table and view they could see." />
      } @else {
        <div class="eb-table-wrap">
          <table class="eb-table">
            <caption class="eb-visually-hidden">Objects the scans could not read</caption>
            <thead>
              <tr>
                @if (canRetry()) {
                  <th scope="col" class="sel">
                    <input type="checkbox" class="eb-check" aria-label="Select every open failure" [checked]="allSelected()" [disabled]="!open().length" (change)="toggleAll($any($event.target).checked)" />
                  </th>
                }
                <th scope="col">Object</th>
                @if (showConnection()) {
                  <th scope="col">Connection</th>
                }
                <th scope="col">Stage</th>
                <th scope="col">Reason</th>
                <th scope="col" class="is-num">Attempts</th>
                <th scope="col">Last failed</th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              @for (o of list.value(); track o.id) {
                <tr [attr.data-failed]="o.id">
                  @if (canRetry()) {
                    <td class="sel">
                      @if (o.status === 'FAILED') {
                        <input type="checkbox" class="eb-check" [attr.aria-label]="'Select ' + name(o)" [checked]="selected().has(o.id)" (change)="toggle(o.id, $any($event.target).checked)" />
                      }
                    </td>
                  }
                  <td>
                    <span class="eb-mono strong">{{ name(o) }}</span>
                    <span class="eb-subtle kind">{{ o.objectType.toLowerCase() }}</span>
                  </td>
                  @if (showConnection()) {
                    <td class="eb-mono">{{ o.connectionKey }}</td>
                  }
                  <td><span class="eb-badge eb-badge--outline">{{ stageLabels[o.stage] || o.stage }}</span></td>
                  <td class="is-wrap reason">{{ o.reason || '—' }}</td>
                  <td class="is-num">{{ o.attempts }}</td>
                  <td>
                    <span [title]="o.lastFailedAt | ebDateTime">{{ o.lastFailedAt | ebAgo }}</span>
                    @if (o.lastFailedScanId) {
                      <a [routerLink]="['/scans', o.lastFailedScanId]" class="scan">scan #{{ o.lastFailedScanId }}</a>
                    }
                  </td>
                  <td>
                    @if (o.status === 'RESOLVED') {
                      <span class="eb-badge eb-badge--success" [title]="(o.resolvedAt | ebDateTime) ?? ''">Resolved</span>
                    } @else {
                      <span class="eb-badge eb-badge--danger">Failed</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </div>
  </section>`,
  styles: `
    .pad {
      padding: var(--eb-space-4);
    }
    .show-resolved {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      font-size: var(--eb-fs-sm);
    }
    .sel {
      width: 32px;
    }
    .strong {
      font-weight: var(--eb-fw-semibold);
    }
    .kind {
      margin-left: var(--eb-space-1);
      font-size: var(--eb-fs-xs);
    }
    .reason {
      max-width: 380px;
      color: var(--eb-text-2);
    }
    .scan {
      margin-left: var(--eb-space-1);
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class FailedObjectsComponent {
  private readonly api = inject(GraphApi);
  private readonly connections = inject(ConnectionApi);
  private readonly auth = inject(AuthService);
  private readonly toast = inject(ToastService);

  /** Only this connection's failures (the scans page's ?connectionId=). */
  readonly connectionId = input<number | null>(null);
  /** A retry started: the id of its scan job (the scans page follows it). */
  readonly retried = output<number>();

  protected readonly status = signal<FailedStatusFilter>('FAILED');
  protected readonly list = rxResource({
    request: () => ({ connectionId: this.connectionId(), status: this.status() }),
    loader: ({ request }) => this.api.failedObjects(request.connectionId, request.status),
  });
  protected readonly canRetry = computed(() => this.auth.hasAnyRole(SCAN_OPERATORS));
  protected readonly open = computed(() => (this.list.value() ?? []).filter((o) => o.status === 'FAILED'));
  protected readonly showConnection = computed(() => new Set((this.list.value() ?? []).map((o) => o.connectionKey)).size > 1);
  protected readonly selected = signal<ReadonlySet<number>>(new Set());
  protected readonly allSelected = computed(() => this.open().length > 0 && this.open().every((o) => this.selected().has(o.id)));
  protected readonly retrying = signal(false);
  protected readonly stageLabels = STAGE_LABELS;

  constructor() {
    effect(() => {
      this.list.value();
      untracked(() => this.selected.set(new Set()));
    });
  }

  toggle(id: number, on: boolean): void {
    this.selected.update((s) => {
      const next = new Set(s);
      if (on) next.add(id);
      else next.delete(id);
      return next;
    });
  }

  toggleAll(on: boolean): void {
    this.selected.set(on ? new Set(this.open().map((o) => o.id)) : new Set());
  }

  reload(): void {
    this.list.reload();
  }

  async retry(onlySelected: boolean): Promise<void> {
    const chosen = onlySelected ? this.open().filter((o) => this.selected().has(o.id)) : this.open();
    if (!chosen.length) return;
    this.retrying.set(true);
    try {
      const ids = await this.connectionIds(chosen);
      const calls = [...groupByConnection(chosen)].map(([key, objectIds]) => {
        const connectionId = ids.get(key);
        if (connectionId === undefined) return of({ ok: false as const, key, message: `Connection “${key}” not found` });
        return this.api.retryFailed(connectionId, onlySelected ? objectIds : null, { silent: true }).pipe(
          map((r) => ({ ok: true as const, key, id: r.id, objects: r.objects })),
          catchError((e: unknown) => of({ ok: false as const, key, message: errorMessage(e) })),
        );
      });
      const results = await firstValueFrom(forkJoin(calls));
      const started = results.filter((r) => r.ok);
      const failed = results.filter((r) => !r.ok);
      if (started.length) {
        const objects = started.reduce((n, r) => n + (r.ok ? r.objects : 0), 0);
        this.toast.success(`Retrying ${objects} ${objects === 1 ? 'object' : 'objects'}. The scan history shows the progress.`, 'Retry started');
        for (const r of started) if (r.ok) this.retried.emit(r.id);
      }
      for (const r of failed) if (!r.ok) this.toast.error(r.message, `Could not retry on ${r.key}`);
      this.list.reload();
    } finally {
      this.retrying.set(false);
    }
  }

  /** Connection key → id: the scans page's connection, else the connection list. */
  private async connectionIds(objects: readonly FailedObject[]): Promise<Map<string, number>> {
    const own = this.connectionId();
    if (own !== null) return new Map(objects.map((o) => [o.connectionKey, own]));
    const list = await firstValueFrom(this.connections.list().pipe(catchError(() => of([]))));
    return new Map(list.map((c) => [c.key, c.id]));
  }

  protected name(o: FailedObject): string {
    if (o.schema && o.name) return `${o.schema}.${o.name}`;
    return o.name || o.schema || o.canonicalId;
  }
}
